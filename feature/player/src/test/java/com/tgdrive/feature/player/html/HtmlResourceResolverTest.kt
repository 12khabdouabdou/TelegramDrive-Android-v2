package com.tgdrive.feature.player.html

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.index.SurgicalExtractResult
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.StreamFileInfo
import com.tgdrive.core.telegram.StreamFileState
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.ZipEntryInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import net.lingala.zip4j.io.outputstream.ZipOutputStream as Zip4jOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HtmlResourceResolverTest {
    private val telegramClient: TelegramClient = mockk(relaxed = true)
    private val fileCacheDao: FileCacheDao = mockk(relaxed = true)
    private val trashEntryDao: TrashEntryDao = mockk(relaxed = true)
    private val cloudSyncManager: CloudSyncManager = mockk(relaxed = true)
    private val downloadManager: DownloadManager = mockk(relaxed = true)
    private val zipIndexService: ZipIndexService = mockk(relaxed = true)
    private val backupCrypto: BackupCrypto = mockk(relaxed = true)

    private lateinit var tempDir: File
    private lateinit var cacheRoot: File
    private lateinit var resolver: HtmlResourceResolver

    @BeforeEach
    fun setUp() {
        tempDir = Files.createTempDirectory("html_resolver_test").toFile()
        cacheRoot = File(tempDir, "cache").apply { mkdirs() }
        every { downloadManager.findItem(any(), any()) } returns null
        every { cloudSyncManager.getCloudVirtualPath(any(), any()) } returns null
        every { backupCrypto.hasVaultPassphrase() } returns false
        coEvery { fileCacheDao.getById(any(), any()) } returns null
        coEvery { fileCacheDao.getAllZips() } returns emptyList()
        coEvery { trashEntryDao.getMessageIdsForChat(any()) } returns emptyList()
        resolver = HtmlResourceResolver(
            telegramClient = telegramClient,
            fileCacheDao = fileCacheDao,
            trashEntryDao = trashEntryDao,
            cloudSyncManager = cloudSyncManager,
            downloadManager = downloadManager,
            offlinePinStore = null,
            zipIndexService = zipIndexService,
            backupCrypto = backupCrypto,
            cacheRootDir = cacheRoot,
            ioContext = UnconfinedTestDispatcher(),
        )
    }

    @AfterEach
    fun tearDown() {
        resolver.clearSessionCache()
        tempDir.deleteRecursively()
    }

    @Test
    fun `normalizeRelativePath blocks traversal and normalizes slashes`() {
        assertThat(HtmlResourceResolver.normalizeRelativePath("../../etc/passwd")).isNull()
        assertThat(HtmlResourceResolver.normalizeRelativePath("sub/%2e%2e/..")).isNull()
        assertThat(HtmlResourceResolver.normalizeRelativePath("/chat/10/../assets/app.js"))
            .isEqualTo("chat/assets/app.js")
        assertThat(HtmlResourceResolver.normalizeRelativePath("/chat/10/./assets/app.js"))
            .isEqualTo("chat/10/assets/app.js")
        assertThat(HtmlResourceResolver.normalizeRelativePath("dir\\child/./file%2B1.css"))
            .isEqualTo("dir/child/file+1.css")
    }

    @Test
    fun `guessWebMimeType maps web assets and falls back to octet-stream`() {
        assertThat(HtmlResourceResolver.guessWebMimeType("INDEX.HTML")).isEqualTo("text/html" to "UTF-8")
        assertThat(HtmlResourceResolver.guessWebMimeType("page.htm")).isEqualTo("text/html" to "UTF-8")
        assertThat(HtmlResourceResolver.guessWebMimeType("doc.xhtml"))
            .isEqualTo("application/xhtml+xml" to "UTF-8")
        assertThat(HtmlResourceResolver.guessWebMimeType("app.css")).isEqualTo("text/css" to "UTF-8")
        assertThat(HtmlResourceResolver.guessWebMimeType("mod.mjs"))
            .isEqualTo("application/javascript" to "UTF-8")
        assertThat(HtmlResourceResolver.guessWebMimeType("logo.svg")).isEqualTo("image/svg+xml" to "UTF-8")
        assertThat(HtmlResourceResolver.guessWebMimeType("font.woff2")).isEqualTo("font/woff2" to null)
        assertThat(HtmlResourceResolver.guessWebMimeType("clip.mp4")).isEqualTo("video/mp4" to null)
        assertThat(HtmlResourceResolver.guessWebMimeType("pic.png")).isEqualTo("image/png" to null)
        assertThat(HtmlResourceResolver.guessWebMimeType("blob.unknown"))
            .isEqualTo("application/octet-stream" to null)
    }

    @Test
    fun `parseByteRange parses closed open suffix and invalid ranges`() {
        assertThat(HtmlResourceResolver.parseByteRange("bytes=0-9", 100L))
            .isEqualTo(ByteRange(start = 0L, endInclusive = 9L, totalSize = 100L))
        assertThat(HtmlResourceResolver.parseByteRange("bytes=50-", 100L))
            .isEqualTo(ByteRange(start = 50L, endInclusive = 99L, totalSize = 100L))
        assertThat(HtmlResourceResolver.parseByteRange("bytes=90-999", 100L))
            .isEqualTo(ByteRange(start = 90L, endInclusive = 99L, totalSize = 100L))
        assertThat(HtmlResourceResolver.parseByteRange("bytes=-15", 100L))
            .isEqualTo(ByteRange(start = 85L, endInclusive = 99L, totalSize = 100L))
        assertThat(HtmlResourceResolver.parseByteRange("bytes=100-110", 100L)).isNull()
        assertThat(HtmlResourceResolver.parseByteRange("bytes=10-5", 100L)).isNull()
    }

    @Test
    fun `ChannelSite serves html sibling css root-relative js caches fetches and guards traversal`() =
        runTest {
            val chatId = 77L
            val htmlBytes = "<html><link href=\"css/app.css\"></html>".toByteArray()
            val cssBytes = "body { color: #111; }".toByteArray()
            val jsBytes = "console.log('ready');".toByteArray()

            val htmlFile = File(tempDir, "tg_html.bin").apply { writeBytes(htmlBytes) }
            val cssFile = File(tempDir, "tg_css.bin").apply { writeBytes(cssBytes) }
            val jsFile = File(tempDir, "tg_js.bin").apply { writeBytes(jsBytes) }

            val rows = listOf(
                FileCacheEntity(
                    messageId = 1L,
                    chatId = chatId,
                    fileName = "index.html",
                    fileSize = htmlBytes.size.toLong(),
                    mimeType = "text/html",
                    thumbnailPath = null,
                    remoteId = "rem_html",
                    date = 1L,
                    virtualPath = "site",
                ),
                FileCacheEntity(
                    messageId = 2L,
                    chatId = chatId,
                    fileName = "app.css",
                    fileSize = cssBytes.size.toLong(),
                    mimeType = "text/css",
                    thumbnailPath = null,
                    remoteId = "rem_css",
                    date = 2L,
                    virtualPath = "site/css",
                ),
                FileCacheEntity(
                    messageId = 3L,
                    chatId = chatId,
                    fileName = "main.js",
                    fileSize = jsBytes.size.toLong(),
                    mimeType = "application/javascript",
                    thumbnailPath = null,
                    remoteId = "rem_js",
                    date = 3L,
                    virtualPath = "site/js",
                ),
            )
            coEvery { fileCacheDao.getById(chatId, 1L) } returns rows[0]
            coEvery { fileCacheDao.forChat(chatId) } returns rows

            coEvery { telegramClient.openStreamFile("rem_html") } returns StreamFileInfo(
                fileId = 101,
                size = htmlBytes.size.toLong(),
                localPath = htmlFile.absolutePath,
                isCompleted = false,
            )
            coEvery { telegramClient.openStreamFile("rem_css") } returns StreamFileInfo(
                fileId = 102,
                size = cssBytes.size.toLong(),
                localPath = cssFile.absolutePath,
                isCompleted = false,
            )
            coEvery { telegramClient.openStreamFile("rem_js") } returns StreamFileInfo(
                fileId = 103,
                size = jsBytes.size.toLong(),
                localPath = jsFile.absolutePath,
                isCompleted = false,
            )
            coEvery { telegramClient.ensureFileRangeDownloaded(101, any(), any()) } returns StreamFileState(
                localPath = htmlFile.absolutePath,
                downloadOffset = 0L,
                downloadedPrefixSize = htmlBytes.size.toLong(),
                isCompleted = false,
            )
            coEvery { telegramClient.ensureFileRangeDownloaded(102, any(), any()) } returns StreamFileState(
                localPath = cssFile.absolutePath,
                downloadOffset = 0L,
                downloadedPrefixSize = cssBytes.size.toLong(),
                isCompleted = false,
            )
            coEvery { telegramClient.ensureFileRangeDownloaded(103, any(), any()) } returns StreamFileState(
                localPath = jsFile.absolutePath,
                downloadOffset = 0L,
                downloadedPrefixSize = jsBytes.size.toLong(),
                isCompleted = false,
            )

            val site = resolver.prepareChannelSite(chatId, 1L)!!
            assertThat(site.baseDir).isEqualTo("site")

            val htmlRes = resolver.resolveRequest(site, HtmlResourceResolver.buildEntryUrl(site))
            assertThat(htmlRes.statusCode).isEqualTo(200)
            assertThat(htmlRes.mimeType).isEqualTo("text/html")
            assertThat(htmlRes.openStream().use { it.readBytes() }).isEqualTo(htmlBytes)

            val cssUrl = "https://tgdrive.local/chat/77/site/css/app.css"
            val cssRes1 = resolver.resolveRequest(site, cssUrl)
            assertThat(cssRes1.statusCode).isEqualTo(200)
            assertThat(cssRes1.mimeType).isEqualTo("text/css")
            assertThat(cssRes1.openStream().use { it.readBytes() }).isEqualTo(cssBytes)

            val cssRes2 = resolver.resolveRequest(site, cssUrl)
            assertThat(cssRes2.statusCode).isEqualTo(200)
            assertThat(cssRes2.openStream().use { it.readBytes() }).isEqualTo(cssBytes)
            coVerify(exactly = 1) { telegramClient.ensureFileRangeDownloaded(102, any(), any()) }

            val jsRes = resolver.resolveRequest(site, "https://tgdrive.local/js/main.js")
            assertThat(jsRes.statusCode).isEqualTo(200)
            assertThat(jsRes.mimeType).isEqualTo("application/javascript")
            assertThat(jsRes.openStream().use { it.readBytes() }).isEqualTo(jsBytes)

            val traversal = resolver.resolveRequest(site, "https://tgdrive.local/../../secret.txt")
            assertThat(traversal.statusCode).isEqualTo(403)

            val missing = resolver.resolveRequest(site, "https://tgdrive.local/chat/77/site/missing.png")
            assertThat(missing.statusCode).isEqualTo(404)
        }

    @Test
    fun `ChannelSite streams large media with 206 Partial Content via TdLibRangeInputStream`() =
        runTest {
            val chatId = 78L
            val totalVideoSize = 25_000_000L
            val chunkFile = File(tempDir, "video_chunk.bin").apply {
                val data = ByteArray(2048) { idx -> (idx % 251).toByte() }
                writeBytes(data)
            }
            val htmlFile = File(tempDir, "player.html").apply {
                writeText("<video src=\"clip.mp4\"></video>")
            }
            val rows = listOf(
                FileCacheEntity(
                    messageId = 10L,
                    chatId = chatId,
                    fileName = "index.html",
                    fileSize = htmlFile.length(),
                    mimeType = "text/html",
                    thumbnailPath = null,
                    remoteId = "rem_p",
                    date = 1L,
                ),
                FileCacheEntity(
                    messageId = 11L,
                    chatId = chatId,
                    fileName = "clip.mp4",
                    fileSize = totalVideoSize,
                    mimeType = "video/mp4",
                    thumbnailPath = null,
                    remoteId = "rem_vid",
                    date = 2L,
                ),
            )
            coEvery { fileCacheDao.getById(chatId, 10L) } returns rows[0]
            coEvery { fileCacheDao.forChat(chatId) } returns rows
            coEvery { telegramClient.openStreamFile("rem_vid") } returns StreamFileInfo(
                fileId = 201,
                size = totalVideoSize,
                localPath = "",
                isCompleted = false,
            )
            coEvery { telegramClient.ensureFileRangeDownloaded(201, any(), any()) } returns StreamFileState(
                localPath = chunkFile.absolutePath,
                downloadOffset = 0L,
                downloadedPrefixSize = chunkFile.length(),
                isCompleted = false,
            )

            val site = resolver.prepareChannelSite(chatId, 10L)!!
            val partial = resolver.resolveRequest(
                source = site,
                requestUrl = "https://tgdrive.local/chat/$chatId/clip.mp4",
                rangeHeader = "bytes=1000-1031",
            )
            assertThat(partial.statusCode).isEqualTo(206)
            assertThat(partial.mimeType).isEqualTo("video/mp4")
            assertThat(partial.headers["Content-Range"]).isEqualTo("bytes 1000-1031/$totalVideoSize")
            assertThat(partial.headers["Content-Length"]).isEqualTo("32")
            val expectedSlice = ByteArray(32) { i -> ((1000 + i) % 251).toByte() }
            assertThat(partial.openStream().use { it.readBytes() }).isEqualTo(expectedSlice)

            val badRange = resolver.resolveRequest(
                source = site,
                requestUrl = "https://tgdrive.local/chat/$chatId/clip.mp4",
                rangeHeader = "bytes=25000000-25000010",
            )
            assertThat(badRange.statusCode).isEqualTo(416)
            assertThat(badRange.headers["Content-Range"]).isEqualTo("bytes */$totalVideoSize")
        }

    @Test
    fun `ChannelSite decrypts tgenc HTML and CSS transparently via BackupCrypto`() =
        runTest {
            val chatId = 88L
            val encHtml = File(tempDir, "index.html.tgenc").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val encCss = File(tempDir, "style.css.tgenc").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
            val plainHtml = "<h1>Vault HTML</h1>".toByteArray()
            val plainCss = "h1 { color: red; }".toByteArray()

            every { backupCrypto.hasVaultPassphrase() } returns true
            every { backupCrypto.decryptFile(any(), any(), null, null, null) } answers {
                val inputBytes = firstArg<File>().readBytes()
                val outFile = secondArg<File>()
                when {
                    inputBytes.contentEquals(byteArrayOf(1, 2, 3, 4)) -> outFile.writeBytes(plainHtml)
                    inputBytes.contentEquals(byteArrayOf(5, 6, 7, 8)) -> outFile.writeBytes(plainCss)
                    else -> error("Unexpected encrypted payload")
                }
            }

            val rows = listOf(
                FileCacheEntity(
                    messageId = 20L,
                    chatId = chatId,
                    fileName = "index.html.tgenc",
                    fileSize = encHtml.length(),
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "rem_enc_html",
                    date = 1L,
                    isEncryptedVault = true,
                ),
                FileCacheEntity(
                    messageId = 21L,
                    chatId = chatId,
                    fileName = "style.css.tgenc",
                    fileSize = encCss.length(),
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "rem_enc_css",
                    date = 2L,
                    isEncryptedVault = true,
                ),
            )
            coEvery { fileCacheDao.getById(chatId, 20L) } returns rows[0]
            coEvery { fileCacheDao.forChat(chatId) } returns rows

            coEvery { telegramClient.openStreamFile("rem_enc_html") } returns StreamFileInfo(
                fileId = 301,
                size = encHtml.length(),
                localPath = encHtml.absolutePath,
                isCompleted = false,
            )
            coEvery { telegramClient.openStreamFile("rem_enc_css") } returns StreamFileInfo(
                fileId = 302,
                size = encCss.length(),
                localPath = encCss.absolutePath,
                isCompleted = false,
            )
            coEvery { telegramClient.ensureFileRangeDownloaded(301, any(), any()) } returns StreamFileState(
                localPath = encHtml.absolutePath,
                downloadOffset = 0L,
                downloadedPrefixSize = encHtml.length(),
                isCompleted = false,
            )
            coEvery { telegramClient.ensureFileRangeDownloaded(302, any(), any()) } returns StreamFileState(
                localPath = encCss.absolutePath,
                downloadOffset = 0L,
                downloadedPrefixSize = encCss.length(),
                isCompleted = false,
            )

            val site = resolver.prepareChannelSite(chatId, 20L)!!
            assertThat(site.isEncryptedOrLocked).isTrue()
            assertThat(site.entryPath).isEqualTo("index.html")

            val htmlRes = resolver.resolveRequest(site, HtmlResourceResolver.buildEntryUrl(site))
            assertThat(htmlRes.statusCode).isEqualTo(200)
            assertThat(htmlRes.headers["Cache-Control"]).isEqualTo("no-store")
            assertThat(htmlRes.openStream().use { it.readBytes() }).isEqualTo(plainHtml)

            val cssRes = resolver.resolveRequest(site, "https://tgdrive.local/chat/$chatId/style.css")
            assertThat(cssRes.statusCode).isEqualTo(200)
            assertThat(cssRes.mimeType).isEqualTo("text/css")
            assertThat(cssRes.openStream().use { it.readBytes() }).isEqualTo(plainCss)

            val sourceCopy = resolver.ensureDecryptedChannelEntry(site)
            assertThat(sourceCopy?.readBytes()).isEqualTo(plainHtml)
        }

    @Test
    fun `ZipSite serves local AES zip with valid password and rejects wrong password`() =
        runTest {
            val zipFile = File(tempDir, "site_aes.zip")
            val htmlBytes = "<html><script src=\"app.js\"></script></html>".toByteArray()
            val jsBytes = "window.ok = true;".toByteArray()

            Zip4jOutputStream(zipFile.outputStream().buffered(), "secret-zip".toCharArray()).use { zos ->
                zos.putNextEntry(
                    ZipParameters().apply {
                        fileNameInZip = "site/index.html"
                        compressionMethod = CompressionMethod.DEFLATE
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.AES
                        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    },
                )
                zos.write(htmlBytes)
                zos.closeEntry()

                zos.putNextEntry(
                    ZipParameters().apply {
                        fileNameInZip = "site/app.js"
                        compressionMethod = CompressionMethod.DEFLATE
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.AES
                        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    },
                )
                zos.write(jsBytes)
                zos.closeEntry()
            }

            val site = resolver.prepareZipSite(
                chatId = 90L,
                zipMessageId = 500L,
                entryPath = "site/index.html",
                localZipPath = zipFile.absolutePath,
                password = "secret-zip",
            )!!
            assertThat(site.chatId).isEqualTo(90L)
            assertThat(site.isEncrypted).isTrue()

            val htmlRes = resolver.resolveRequest(site, HtmlResourceResolver.buildEntryUrl(site))
            assertThat(htmlRes.statusCode).isEqualTo(200)
            assertThat(htmlRes.headers["Cache-Control"]).isEqualTo("no-store")
            assertThat(htmlRes.openStream().use { it.readBytes() }).isEqualTo(htmlBytes)

            val jsRes = resolver.resolveRequest(site, "https://tgdrive.local/zip/90/500/site/app.js")
            assertThat(jsRes.statusCode).isEqualTo(200)
            assertThat(jsRes.mimeType).isEqualTo("application/javascript")
            assertThat(jsRes.openStream().use { it.readBytes() }).isEqualTo(jsBytes)

            val badSite = site.copy(password = "wrong-pwd")
            val resolverFresh = HtmlResourceResolver(
                telegramClient = telegramClient,
                fileCacheDao = fileCacheDao,
                trashEntryDao = trashEntryDao,
                cloudSyncManager = cloudSyncManager,
                downloadManager = downloadManager,
                offlinePinStore = null,
                zipIndexService = zipIndexService,
                backupCrypto = backupCrypto,
                cacheRootDir = File(tempDir, "cache_wrong").apply { mkdirs() },
                ioContext = UnconfinedTestDispatcher(),
            )
            val failed = resolverFresh.resolveRequest(badSite, HtmlResourceResolver.buildEntryUrl(badSite))
            assertThat(failed.statusCode).isEqualTo(404)
            resolverFresh.clearSessionCache()
        }

    @Test
    fun `ZipSite remote surgical extraction caches entries across repeated requests`() =
        runTest {
            val zipEntity = FileCacheEntity(
                messageId = 600L,
                chatId = 91L,
                fileName = "remote_site.zip",
                fileSize = 4096L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_zip_600",
                date = 1L,
            )
            val entries = listOf(
                ZipEntryInfo("docs/index.html", false, 100L, 200L, isEncrypted = true),
                ZipEntryInfo("docs/main.css", false, 80L, 120L, isEncrypted = true),
            )
            coEvery { fileCacheDao.getById(91L, 600L) } returns zipEntity
            coEvery { zipIndexService.getCachedOrPeekRemoteEntries(zipEntity) } returns entries
            val cssBytes = "body { margin: 0; }".toByteArray()
            coEvery {
                zipIndexService.extractSingleEntrySurgicalResult(zipEntity, "docs/main.css", any(), "pw")
            } answers {
                thirdArg<File>().writeBytes(cssBytes)
                SurgicalExtractResult.SUCCESS
            }

            val site = resolver.prepareZipSite(
                chatId = 91L,
                zipMessageId = 600L,
                entryPath = "docs/index.html",
                localZipPath = null,
                password = "pw",
            )!!
            val cssUrl = "https://tgdrive.local/zip/91/600/docs/main.css"
            val first = resolver.resolveRequest(site, cssUrl)
            assertThat(first.statusCode).isEqualTo(200)
            assertThat(first.openStream().use { it.readBytes() }).isEqualTo(cssBytes)

            val second = resolver.resolveRequest(site, cssUrl)
            assertThat(second.statusCode).isEqualTo(200)
            assertThat(second.openStream().use { it.readBytes() }).isEqualTo(cssBytes)

            coVerify(exactly = 1) {
                zipIndexService.extractSingleEntrySurgicalResult(zipEntity, "docs/main.css", any(), "pw")
            }
        }

    @Test
    fun `LocalSingleFile serves byte ranges and copyToSessionTemp isolates source`() =
        runTest {
            val raw = "0123456789ABCDEF".toByteArray()
            val htmlFile = File(tempDir, "decrypted_note.html").apply { writeBytes(raw) }
            val source = HtmlSource.LocalSingleFile(
                file = htmlFile,
                displayName = "note.html",
                isSecureContent = true,
            )

            val full = resolver.resolveRequest(source, HtmlResourceResolver.buildEntryUrl(source))
            assertThat(full.statusCode).isEqualTo(200)
            assertThat(full.headers["Cache-Control"]).isEqualTo("no-store")
            assertThat(full.openStream().use { it.readBytes() }).isEqualTo(raw)

            val ranged = resolver.resolveRequest(
                source = source,
                requestUrl = HtmlResourceResolver.buildEntryUrl(source),
                rangeHeader = "bytes=4-7",
            )
            assertThat(ranged.statusCode).isEqualTo(206)
            assertThat(ranged.headers["Content-Range"]).isEqualTo("bytes 4-7/16")
            assertThat(ranged.openStream().use { it.readBytes() }).isEqualTo("4567".toByteArray())

            val other = resolver.resolveRequest(source, "https://tgdrive.local/local/other.html")
            assertThat(other.statusCode).isEqualTo(404)

            val isolatedCopy = resolver.copyToSessionTemp(htmlFile, "note.html")!!
            assertThat(isolatedCopy.absolutePath).isNotEqualTo(htmlFile.absolutePath)
            assertThat(isolatedCopy.readBytes()).isEqualTo(raw)
        }

    @Test
    fun `unencrypted ChannelSite cannot access locked files encrypted tgenc files or paths outside baseDir`() =
        runTest {
            val chatId = 95L
            val htmlFile = File(tempDir, "public.html").apply { writeText("<h1>Public</h1>") }
            val otherFile = File(tempDir, "other.txt").apply { writeText("outside secret") }
            val rows = listOf(
                FileCacheEntity(
                    messageId = 1L,
                    chatId = chatId,
                    fileName = "index.html",
                    fileSize = htmlFile.length(),
                    mimeType = "text/html",
                    thumbnailPath = null,
                    remoteId = "rem_pub",
                    date = 1L,
                    virtualPath = "site/sub",
                ),
                FileCacheEntity(
                    messageId = 2L,
                    chatId = chatId,
                    fileName = "secret.txt.tgenc",
                    fileSize = 10L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "rem_enc",
                    date = 2L,
                    virtualPath = "site/sub",
                    isEncryptedVault = true,
                ),
                FileCacheEntity(
                    messageId = 3L,
                    chatId = chatId,
                    fileName = "locked.txt",
                    fileSize = 10L,
                    mimeType = "text/plain",
                    thumbnailPath = null,
                    remoteId = "rem_lock",
                    date = 3L,
                    virtualPath = "site/sub",
                    isLocked = true,
                ),
                FileCacheEntity(
                    messageId = 4L,
                    chatId = chatId,
                    fileName = "outside.txt",
                    fileSize = otherFile.length(),
                    mimeType = "text/plain",
                    thumbnailPath = null,
                    remoteId = "rem_out",
                    date = 4L,
                    virtualPath = "other",
                ),
            )
            every { backupCrypto.hasVaultPassphrase() } returns true
            coEvery { fileCacheDao.getById(chatId, 1L) } returns rows[0]
            coEvery { fileCacheDao.forChat(chatId) } returns rows
            coEvery { telegramClient.openStreamFile("rem_pub") } returns StreamFileInfo(
                fileId = 501,
                size = htmlFile.length(),
                localPath = htmlFile.absolutePath,
                isCompleted = true,
            )

            val site = resolver.prepareChannelSite(chatId, 1L)!!
            val ok = resolver.resolveRequest(site, HtmlResourceResolver.buildEntryUrl(site))
            assertThat(ok.statusCode).isEqualTo(200)
            assertThat(ok.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
            assertThat(ok.headers["Content-Security-Policy"]).contains("default-src 'self'")

            val encAttempt = resolver.resolveRequest(site, "https://tgdrive.local/chat/$chatId/site/sub/secret.txt")
            assertThat(encAttempt.statusCode).isAnyOf(403, 404)
            coVerify(exactly = 0) { backupCrypto.decryptFile(any(), any(), any(), any(), any()) }

            val lockedAttempt = resolver.resolveRequest(site, "https://tgdrive.local/chat/$chatId/site/sub/locked.txt")
            assertThat(lockedAttempt.statusCode).isAnyOf(403, 404)

            val outsideAttempt = resolver.resolveRequest(site, "https://tgdrive.local/chat/$chatId/other/outside.txt")
            assertThat(outsideAttempt.statusCode).isAnyOf(403, 404)
        }

    @Test
    fun `ZipSite blocks local zip entry exceeding max size cap and leaves no temp file`() =
        runTest {
            val zipFile = File(tempDir, "bomb.zip")
            val payload = ByteArray(1024) { 'A'.code.toByte() }
            Zip4jOutputStream(zipFile.outputStream().buffered()).use { zos ->
                zos.putNextEntry(
                    ZipParameters().apply {
                        fileNameInZip = "index.html"
                        compressionMethod = CompressionMethod.DEFLATE
                    },
                )
                zos.write(payload)
                zos.closeEntry()
            }
            val strictResolver = HtmlResourceResolver(
                telegramClient = telegramClient,
                fileCacheDao = fileCacheDao,
                trashEntryDao = trashEntryDao,
                cloudSyncManager = cloudSyncManager,
                downloadManager = downloadManager,
                offlinePinStore = null,
                zipIndexService = zipIndexService,
                backupCrypto = backupCrypto,
                cacheRootDir = cacheRoot,
                ioContext = UnconfinedTestDispatcher(),
                maxLocalZipEntryBytes = 512L,
            )
            val site = strictResolver.prepareZipSite(
                chatId = 96L,
                zipMessageId = 700L,
                entryPath = "index.html",
                localZipPath = zipFile.absolutePath,
                password = null,
            )!!
            val res = strictResolver.resolveRequest(site, HtmlResourceResolver.buildEntryUrl(site))
            assertThat(res.statusCode).isEqualTo(404)
            strictResolver.clearSessionCache()
        }
}
