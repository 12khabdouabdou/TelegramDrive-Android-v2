package com.tgdrive.core.download.index

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.ZipSourceEntry
import com.tgdrive.core.zip.ZipUploader
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random

@OptIn(ExperimentalCoroutinesApi::class)
class ZipIndexServiceSurgicalTest {

    @Test
    fun `extracts only requested encrypted entry byte range and caches slice across wrong password retry`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }

        val hugeSiblingA = ByteArray(180 * 1024).also { Random(11L).nextBytes(it) }
        val targetBytes = "TARGET_ENCRYPTED_PAYLOAD_2026_OK!".repeat(120).toByteArray()
        val hugeSiblingB = ByteArray(180 * 1024).also { Random(22L).nextBytes(it) }

        val workDir = File(tmp, "work")
        val builtZip = File(tmp, "encrypted_bundle.zip")
        ZipUploader.zipSourcesInParts(
            entries = listOf(
                ZipSourceEntry("heavy/a.bin", hugeSiblingA.size.toLong()) { ByteArrayInputStream(hugeSiblingA) },
                ZipSourceEntry("docs/target.txt", targetBytes.size.toLong()) { ByteArrayInputStream(targetBytes) },
                ZipSourceEntry("heavy/b.bin", hugeSiblingB.size.toLong()) { ByteArrayInputStream(hugeSiblingB) },
            ),
            workDir = workDir,
            baseZipName = "bundle",
            maxPartBytes = 2L * 1024L * 1024L,
            password = "vault-secret-password",
            checkFreeSpace = false,
            enablePipeline = false,
        ) { part ->
            part.partFile.copyTo(builtZip, overwrite = true)
        }
        val zipBytes = builtZip.readBytes()
        assertThat(zipBytes.size).isGreaterThan(350 * 1024)

        val fetchedRanges = mutableListOf<Pair<Long, Long>>()
        val telegramClient = mockk<TelegramClient>(relaxed = true)
        coEvery { telegramClient.downloadFileRangeBytes("rem_enc_zip", any(), any()) } answers {
            val offset = secondArg<Long>().coerceAtLeast(0L)
            val length = thirdArg<Long>().coerceAtLeast(0L)
            fetchedRanges += offset to length
            if (offset >= zipBytes.size) return@answers ByteArray(0)
            val end = minOf(zipBytes.size.toLong(), offset + length).toInt()
            zipBytes.copyOfRange(offset.toInt(), end)
        }

        val service = ZipIndexService(
            telegramClient = telegramClient,
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            cloudSyncManager = mockk<CloudSyncManager>(relaxed = true),
            dispatchers = dispatchers,
        )

        val entity = FileCacheEntity(
            messageId = 901L,
            chatId = 42L,
            fileName = "encrypted_bundle.zip",
            fileSize = zipBytes.size.toLong(),
            mimeType = "application/zip",
            thumbnailPath = null,
            remoteId = "rem_enc_zip",
            date = 1_000L,
            isEncryptedVault = true,
        )

        val outFile = File(tmp, "zip_extracts/target.txt")

        // Blank password fails fast without fetching entry payload
        val noPassRes = service.extractSingleEntrySurgicalResult(entity, "docs/target.txt", outFile, password = null)
        assertThat(noPassRes).isEqualTo(SurgicalExtractResult.PASSWORD_REQUIRED)
        val rangesAfterNoPass = fetchedRanges.size

        // Wrong password fetches only CD + target entry slice (far less than full archive)
        val wrongRes = service.extractSingleEntrySurgicalResult(entity, "docs/target.txt", outFile, password = "wrong-pw")
        assertThat(wrongRes).isEqualTo(SurgicalExtractResult.WRONG_PASSWORD)
        assertThat(outFile.exists()).isFalse()
        val totalFetchedBytes = fetchedRanges.sumOf { it.second }
        assertThat(totalFetchedBytes).isLessThan(100_000L)
        val rangesAfterWrongPass = fetchedRanges.size
        assertThat(rangesAfterWrongPass).isGreaterThan(rangesAfterNoPass)

        // Immediate retry with correct password reuses cached slice with zero extra network reads
        val okRes = service.extractSingleEntrySurgicalResult(
            entity,
            "docs/target.txt",
            outFile,
            password = "vault-secret-password",
        )
        assertThat(okRes).isEqualTo(SurgicalExtractResult.SUCCESS)
        assertThat(outFile.readBytes()).isEqualTo(targetBytes)
        assertThat(fetchedRanges.size).isEqualTo(rangesAfterWrongPass)

        // Slice cache was cleaned up after successful extraction
        val slicesDir = File(tmp, "zip_extracts/.slices")
        assertThat(slicesDir.listFiles().orEmpty().filter { it.isFile }).isEmpty()

        // Remote password probe validates correct vs incorrect passwords surgically
        assertThat(service.probeRemoteZipPassword(entity, "vault-secret-password")).isTrue()
        assertThat(service.probeRemoteZipPassword(entity, "wrong-pw")).isFalse()
    }

    @Test
    fun `extractEntryForThumbnail coalesces CD fetches, enforces size caps, and head-peeks large videos`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }

        val smallImageA = ByteArray(18 * 1024) { (it * 3 + 1).toByte() }
        val smallImageB = ByteArray(16 * 1024) { (it * 5 + 2).toByte() }
        val bigVideo = ByteArray(320 * 1024) { (it * 7 + 3).toByte() }

        val workDir = File(tmp, "work_thumb")
        val builtZip = File(tmp, "media_bundle.zip")
        ZipUploader.zipSourcesInParts(
            entries = listOf(
                ZipSourceEntry("photos/a.jpg", smallImageA.size.toLong()) { ByteArrayInputStream(smallImageA) },
                ZipSourceEntry("photos/b.jpg", smallImageB.size.toLong()) { ByteArrayInputStream(smallImageB) },
                ZipSourceEntry("videos/clip.mp4", bigVideo.size.toLong()) { ByteArrayInputStream(bigVideo) },
            ),
            workDir = workDir,
            baseZipName = "media_bundle",
            maxPartBytes = 2L * 1024L * 1024L,
            password = "thumb-vault-password",
            checkFreeSpace = false,
            enablePipeline = false,
        ) { part ->
            part.partFile.copyTo(builtZip, overwrite = true)
        }
        val zipBytes = builtZip.readBytes()

        val fetchedRanges = mutableListOf<Pair<Long, Long>>()
        val telegramClient = mockk<TelegramClient>(relaxed = true)
        coEvery { telegramClient.downloadFileRangeBytes("rem_thumb_zip", any(), any()) } coAnswers {
            yield()
            val offset = secondArg<Long>().coerceAtLeast(0L)
            val length = thirdArg<Long>().coerceAtLeast(0L)
            fetchedRanges += offset to length
            if (offset >= zipBytes.size) return@coAnswers ByteArray(0)
            val end = minOf(zipBytes.size.toLong(), offset + length).toInt()
            zipBytes.copyOfRange(offset.toInt(), end)
        }

        val service = ZipIndexService(
            telegramClient = telegramClient,
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            cloudSyncManager = mockk<CloudSyncManager>(relaxed = true),
            dispatchers = dispatchers,
        )
        val entity = FileCacheEntity(
            messageId = 950L,
            chatId = 42L,
            fileName = "media_bundle.zip",
            fileSize = zipBytes.size.toLong(),
            mimeType = "application/zip",
            thumbnailPath = null,
            remoteId = "rem_thumb_zip",
            date = 2_000L,
            isEncryptedVault = true,
        )

        val outA = File(tmp, "thumbs/a.jpg")
        val outB = File(tmp, "thumbs/b.jpg")
        val jobA = async {
            service.extractEntryForThumbnail(
                zipFile = entity,
                entryPath = "photos/a.jpg",
                outputFile = outA,
                password = "thumb-vault-password",
                maxCompressedBytes = 64L * 1024L,
                maxUncompressedBytes = 64L * 1024L,
            )
        }
        val jobB = async {
            service.extractEntryForThumbnail(
                zipFile = entity,
                entryPath = "photos/b.jpg",
                outputFile = outB,
                password = "thumb-vault-password",
                maxCompressedBytes = 64L * 1024L,
                maxUncompressedBytes = 64L * 1024L,
            )
        }
        assertThat(jobA.await()).isEqualTo(SurgicalExtractResult.SUCCESS)
        assertThat(jobB.await()).isEqualTo(SurgicalExtractResult.SUCCESS)
        assertThat(outA.readBytes()).isEqualTo(smallImageA)
        assertThat(outB.readBytes()).isEqualTo(smallImageB)

        // Tail Central Directory fetch happened only once despite concurrent thumbnail calls
        val cdTailOffset = maxOf(0L, zipBytes.size.toLong() - 65_536L)
        assertThat(fetchedRanges.count { it.first == cdTailOffset }).isEqualTo(1)

        // Oversized entry without prefix limit is skipped with zero additional network reads
        val readsBeforeOversize = fetchedRanges.size
        val outVideoSkipped = File(tmp, "thumbs/skip.mp4")
        val oversizeRes = service.extractEntryForThumbnail(
            zipFile = entity,
            entryPath = "videos/clip.mp4",
            outputFile = outVideoSkipped,
            password = "thumb-vault-password",
            maxCompressedBytes = 64L * 1024L,
            maxUncompressedBytes = 64L * 1024L,
            prefixBytesWhenOversized = 0L,
        )
        assertThat(oversizeRes).isEqualTo(SurgicalExtractResult.UNSUPPORTED)
        assertThat(fetchedRanges.size).isEqualTo(readsBeforeOversize)

        // With prefixBytesWhenOversized set, only the head slice (~48KB + header pad) is downloaded
        val outVideoPrefix = File(tmp, "thumbs/head.mp4")
        val prefixRes = service.extractEntryForThumbnail(
            zipFile = entity,
            entryPath = "videos/clip.mp4",
            outputFile = outVideoPrefix,
            password = "thumb-vault-password",
            maxCompressedBytes = 64L * 1024L,
            maxUncompressedBytes = 64L * 1024L,
            prefixBytesWhenOversized = 32L * 1024L,
        )
        assertThat(prefixRes).isEqualTo(SurgicalExtractResult.SUCCESS)
        assertThat(outVideoPrefix.readBytes()).isEqualTo(bigVideo.copyOfRange(0, 32 * 1024))
        val videoFetchedBytes = fetchedRanges.drop(readsBeforeOversize).sumOf { it.second }
        assertThat(videoFetchedBytes).isLessThan(128L * 1024L)
    }
}
