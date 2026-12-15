package com.tgdrive.core.zip

import com.google.common.truth.Truth.assertThat
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.io.outputstream.ZipOutputStream as Zip4jOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SurgicalZipExtractorTest {

    @Test
    fun `extracts single DEFLATED and STORED entry from surgical slice with CRC verification`() {
        val baos = ByteArrayOutputStream()
        val storedBytes = "UNCOMPRESSED_README_DATA".toByteArray()
        val deflatedText = "Repeatable contract clause line. ".repeat(120).toByteArray()

        ZipOutputStream(baos).use { zos ->
            val e1 = ZipEntry("docs/readme.txt").apply {
                method = ZipEntry.STORED
                size = storedBytes.size.toLong()
                compressedSize = storedBytes.size.toLong()
                crc = CRC32().apply { update(storedBytes) }.value
            }
            zos.putNextEntry(e1)
            zos.write(storedBytes)
            zos.closeEntry()

            val e2 = ZipEntry("legal/contract.txt")
            zos.putNextEntry(e2)
            zos.write(deflatedText)
            zos.closeEntry()
        }
        val zipBytes = baos.toByteArray()
        val cdRange = ZipUploader.findCentralDirectoryRange(zipBytes, 0L)
        assertThat(cdRange).isNotNull()
        val cdBytes = zipBytes.copyOfRange(cdRange!!.offset.toInt(), (cdRange.offset + cdRange.size).toInt())
        val detailed = SurgicalZipExtractor.parseCentralDirectoryDetailed(cdBytes)
        assertThat(detailed.map { it.name }).containsExactly("docs/readme.txt", "legal/contract.txt").inOrder()

        for (entry in detailed) {
            val end = minOf(
                zipBytes.size,
                entry.localHeaderOffset.toInt() + 30 + entry.name.toByteArray().size + 256 + entry.compressedSize.toInt(),
            )
            val slice = zipBytes.copyOfRange(entry.localHeaderOffset.toInt(), end)
            val inflated = SurgicalZipExtractor.inflateLocalFileHeaderAndPayload(
                localSlice = slice,
                compressionMethod = entry.compressionMethod,
                expectedCompressedSize = entry.compressedSize,
                expectedCrc32 = entry.crc32,
            )
            if (entry.name == "docs/readme.txt") {
                assertThat(inflated).isEqualTo(storedBytes)
            } else {
                assertThat(inflated).isEqualTo(deflatedText)
            }
        }

        // Corrupted CRC fails cleanly
        val first = detailed.first()
        val slice = zipBytes.copyOfRange(first.localHeaderOffset.toInt(), zipBytes.size)
        assertThrows<IllegalArgumentException> {
            SurgicalZipExtractor.inflateLocalFileHeaderAndPayload(
                localSlice = slice,
                compressionMethod = first.compressionMethod,
                expectedCompressedSize = first.compressedSize,
                expectedCrc32 = first.crc32 xor 1L,
            )
        }
    }

    @Test
    fun `parses ZIP64 0x0001 extra fields for 64-bit sizes and offset`() {
        val entryName = "huge/movie.mkv".toByteArray(Charsets.UTF_8)
        val extra = ByteBuffer.allocate(4 + 24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001.toShort())
            putShort(24.toShort())
            putLong(6_000_000_000L) // uncompressedSize
            putLong(5_000_000_000L) // compressedSize
            putLong(4_500_000_000L) // localHeaderOffset
        }.array()
        val cd = ByteBuffer.allocate(46 + entryName.size + extra.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x02014B50)
            putShort(45)
            putShort(45)
            putShort(0)
            putShort(SurgicalZipExtractor.METHOD_STORED.toShort())
            putShort(0)
            putShort(0)
            putInt(0x12345678)
            putInt(0xFFFFFFFF.toInt())
            putInt(0xFFFFFFFF.toInt())
            putShort(entryName.size.toShort())
            putShort(extra.size.toShort())
            putShort(0)
            putShort(0)
            putShort(0)
            putInt(0)
            putInt(0xFFFFFFFF.toInt())
            put(entryName)
            put(extra)
        }.array()

        val parsed = SurgicalZipExtractor.parseCentralDirectoryDetailed(cd)
        assertThat(parsed).hasSize(1)
        val item = parsed.single()
        assertThat(item.name).isEqualTo("huge/movie.mkv")
        assertThat(item.uncompressedSize).isEqualTo(6_000_000_000L)
        assertThat(item.compressedSize).isEqualTo(5_000_000_000L)
        assertThat(item.localHeaderOffset).isEqualTo(4_500_000_000L)
    }

    @Test
    fun `inflateLocalFileHeaderToStream enforces maxOutputBytes zip bomb limit`() {
        val raw = "A".repeat(4096).toByteArray()
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true).apply {
            setInput(raw)
            finish()
        }
        val compBuf = ByteArray(1024)
        val compLen = deflater.deflate(compBuf)
        deflater.end()

        val nameBytes = "bomb.txt".toByteArray()
        val slice = ByteBuffer.allocate(30 + nameBytes.size + compLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x04034B50)
            putShort(20)
            putShort(0)
            putShort(SurgicalZipExtractor.METHOD_DEFLATED.toShort())
            putShort(0)
            putShort(0)
            putInt(CRC32().apply { update(raw) }.value.toInt())
            putInt(compLen)
            putInt(raw.size)
            putShort(nameBytes.size.toShort())
            putShort(0)
            put(nameBytes)
            put(compBuf, 0, compLen)
        }.array()

        assertThrows<IllegalArgumentException> {
            SurgicalZipExtractor.inflateLocalFileHeaderToStream(
                localSlice = slice,
                compressionMethod = SurgicalZipExtractor.METHOD_DEFLATED,
                expectedCompressedSize = compLen.toLong(),
                output = ByteArrayOutputStream(),
                maxOutputBytes = 1024L,
            )
        }
    }

    @Test
    fun `extracts single AES-256 STORED and DEFLATED entry from streamed zip with data descriptors`(@TempDir tmp: File) {
        val storedSecret = ByteArray(1024) { (it * 31).toByte() }
        val deflatedSecret = "Confidential clause alpha beta gamma. ".repeat(90).toByteArray()
        val zipFile = File(tmp, "streamed_aes.zip")

        Zip4jOutputStream(zipFile.outputStream().buffered(), "aes-pass-42".toCharArray()).use { zos ->
            val p1 = ZipParameters().apply {
                fileNameInZip = "media/image.jpg"
                compressionMethod = CompressionMethod.STORE
                entrySize = storedSecret.size.toLong()
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
            zos.putNextEntry(p1)
            zos.write(storedSecret.copyOf())
            zos.closeEntry()

            val p2 = ZipParameters().apply {
                fileNameInZip = "docs/secret.txt"
                compressionMethod = CompressionMethod.DEFLATE
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
            zos.putNextEntry(p2)
            zos.write(deflatedSecret.copyOf())
            zos.closeEntry()
        }

        val zipBytes = zipFile.readBytes()
        val cdRange = ZipUploader.findCentralDirectoryRange(zipBytes, 0L)!!
        val cdBytes = zipBytes.copyOfRange(cdRange.offset.toInt(), (cdRange.offset + cdRange.size).toInt())
        val entries = SurgicalZipExtractor.parseCentralDirectoryDetailed(cdBytes)
        assertThat(entries).hasSize(2)
        entries.forEach { entry ->
            assertThat(entry.isEncrypted).isTrue()
            assertThat(entry.compressionMethod).isEqualTo(SurgicalZipExtractor.METHOD_WINZIP_AES)
            assertThat(entry.isSurgicallySupportedMethod).isTrue()
        }

        val target = entries.first { it.name == "docs/secret.txt" }
        val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(
            zipBytes.copyOfRange(target.localHeaderOffset.toInt(), target.localHeaderOffset.toInt() + 30),
            target.compressedSize,
        )!!
        val slice = zipBytes.copyOfRange(
            target.localHeaderOffset.toInt(),
            (target.localHeaderOffset + exactLen).toInt(),
        )

        val out = ByteArrayOutputStream()
        val written = SurgicalZipExtractor.extractLocalSliceToStream(
            sliceInput = ByteArrayInputStream(slice),
            entry = target,
            output = out,
            password = "aes-pass-42",
        )
        assertThat(written).isEqualTo(deflatedSecret.size.toLong())
        assertThat(out.toByteArray()).isEqualTo(deflatedSecret)

        assertThrows<SurgicalDecryptException.PasswordRequired> {
            SurgicalZipExtractor.extractLocalSliceToStream(
                sliceInput = ByteArrayInputStream(slice),
                entry = target,
                output = ByteArrayOutputStream(),
                password = null,
            )
        }
        assertThrows<SurgicalDecryptException.WrongPassword> {
            SurgicalZipExtractor.extractLocalSliceToStream(
                sliceInput = ByteArrayInputStream(slice),
                entry = target,
                output = ByteArrayOutputStream(),
                password = "wrong-password",
            )
        }
        assertThat(
            SurgicalZipExtractor.probeLocalHeaderPassword(
                headSlice = slice.copyOfRange(0, minOf(slice.size, 128)),
                entry = target,
                password = "aes-pass-42",
            ),
        ).isTrue()
        assertThat(
            SurgicalZipExtractor.probeLocalHeaderPassword(
                headSlice = slice.copyOfRange(0, minOf(slice.size, 128)),
                entry = target,
                password = "wrong-password",
            ),
        ).isFalse()

        val storedEntry = entries.first { it.name == "media/image.jpg" }
        val storedExactLen = SurgicalZipExtractor.computeExactLocalSliceLength(
            zipBytes.copyOfRange(storedEntry.localHeaderOffset.toInt(), storedEntry.localHeaderOffset.toInt() + 30),
            storedEntry.compressedSize,
        )!!
        val storedSlice = zipBytes.copyOfRange(
            storedEntry.localHeaderOffset.toInt(),
            (storedEntry.localHeaderOffset + storedExactLen).toInt(),
        )
        val storedOut = ByteArrayOutputStream()
        SurgicalZipExtractor.extractLocalSliceToStream(
            sliceInput = ByteArrayInputStream(storedSlice),
            entry = storedEntry,
            output = storedOut,
            password = "aes-pass-42",
        )
        assertThat(storedOut.toByteArray()).isEqualTo(storedSecret)
    }

    @Test
    fun `extracts single ZipCrypto encrypted entry and rejects wrong password`(@TempDir tmp: File) {
        val payload = "Legacy ZipCrypto entry contents ".repeat(60).toByteArray()
        val rawFile = File(tmp, "plain.txt").apply { writeBytes(payload) }
        val zipFile = File(tmp, "zipcrypto.zip")

        ZipFile(zipFile, "legacy-pw".toCharArray()).use { zip ->
            val params = ZipParameters().apply {
                fileNameInZip = "legacy/plain.txt"
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.ZIP_STANDARD
            }
            zip.addFile(rawFile, params)
        }

        val zipBytes = zipFile.readBytes()
        val cdRange = ZipUploader.findCentralDirectoryRange(zipBytes, 0L)!!
        val cdBytes = zipBytes.copyOfRange(cdRange.offset.toInt(), (cdRange.offset + cdRange.size).toInt())
        val entry = SurgicalZipExtractor.parseCentralDirectoryDetailed(cdBytes).single()
        assertThat(entry.isEncrypted).isTrue()
        assertThat(entry.isSurgicallySupportedMethod).isTrue()

        val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(
            zipBytes.copyOfRange(entry.localHeaderOffset.toInt(), entry.localHeaderOffset.toInt() + 30),
            entry.compressedSize,
        )!!
        val slice = zipBytes.copyOfRange(
            entry.localHeaderOffset.toInt(),
            (entry.localHeaderOffset + exactLen).toInt(),
        )
        val out = ByteArrayOutputStream()
        SurgicalZipExtractor.extractLocalSliceToStream(
            sliceInput = ByteArrayInputStream(slice),
            entry = entry,
            output = out,
            password = "legacy-pw",
        )
        assertThat(out.toByteArray()).isEqualTo(payload)

        assertThrows<SurgicalDecryptException.WrongPassword> {
            SurgicalZipExtractor.extractLocalSliceToStream(
                sliceInput = ByteArrayInputStream(slice),
                entry = entry,
                output = ByteArrayOutputStream(),
                password = "bad-password",
            )
        }
    }

    @Test
    fun `extractLocalSlicePrefixToStream reads truncated STORED DEFLATED AES and ZipCrypto slices`(@TempDir tmp: File) {
        val rawData = ByteArray(12_000) { (it * 13 + 7).toByte() }
        val textData = "Prefix-extractable repeatable block 0123456789! ".repeat(250).toByteArray()

        // 1. Plain STORED & DEFLATED truncated slice
        val plainBaos = ByteArrayOutputStream()
        ZipOutputStream(plainBaos).use { zos ->
            val eStored = ZipEntry("clip.mp4").apply {
                method = ZipEntry.STORED
                size = rawData.size.toLong()
                compressedSize = rawData.size.toLong()
                crc = CRC32().apply { update(rawData) }.value
            }
            zos.putNextEntry(eStored)
            zos.write(rawData)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("notes.txt"))
            zos.write(textData)
            zos.closeEntry()
        }
        val plainZip = plainBaos.toByteArray()
        val plainCdRange = ZipUploader.findCentralDirectoryRange(plainZip, 0L)!!
        val plainEntries = SurgicalZipExtractor.parseCentralDirectoryDetailed(
            plainZip.copyOfRange(plainCdRange.offset.toInt(), (plainCdRange.offset + plainCdRange.size).toInt()),
        )

        val storedEntry = plainEntries.first { it.name == "clip.mp4" }
        val truncatedStoredSlice = plainZip.copyOfRange(
            storedEntry.localHeaderOffset.toInt(),
            minOf(plainZip.size, storedEntry.localHeaderOffset.toInt() + 1800),
        )
        val outStored = ByteArrayOutputStream()
        val storedWritten = SurgicalZipExtractor.extractLocalSlicePrefixToStream(
            sliceInput = ByteArrayInputStream(truncatedStoredSlice),
            entry = storedEntry,
            output = outStored,
            maxBytes = 1024L,
        )
        assertThat(storedWritten).isEqualTo(1024L)
        assertThat(outStored.toByteArray()).isEqualTo(rawData.copyOfRange(0, 1024))

        val deflatedEntry = plainEntries.first { it.name == "notes.txt" }
        val truncatedDeflatedSlice = plainZip.copyOfRange(
            deflatedEntry.localHeaderOffset.toInt(),
            minOf(plainZip.size, deflatedEntry.localHeaderOffset.toInt() + 160),
        )
        val outDeflated = ByteArrayOutputStream()
        val deflatedWritten = SurgicalZipExtractor.extractLocalSlicePrefixToStream(
            sliceInput = ByteArrayInputStream(truncatedDeflatedSlice),
            entry = deflatedEntry,
            output = outDeflated,
            maxBytes = 1500L,
        )
        assertThat(deflatedWritten).isGreaterThan(0L)
        assertThat(deflatedWritten).isAtMost(1500L)
        assertThat(outDeflated.toByteArray()).isEqualTo(textData.copyOfRange(0, deflatedWritten.toInt()))

        // 2. AES-256 STORED truncated slice (no trailing MAC needed for prefix bytes)
        val aesZip = File(tmp, "aes_prefix.zip")
        Zip4jOutputStream(aesZip.outputStream().buffered(), "aes-prefix-pw".toCharArray()).use { zos ->
            val p1 = ZipParameters().apply {
                fileNameInZip = "video.mp4"
                compressionMethod = CompressionMethod.STORE
                entrySize = rawData.size.toLong()
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
            zos.putNextEntry(p1)
            zos.write(rawData.copyOf())
            zos.closeEntry()
        }
        val aesBytes = aesZip.readBytes()
        val aesCd = ZipUploader.findCentralDirectoryRange(aesBytes, 0L)!!
        val aesEntry = SurgicalZipExtractor.parseCentralDirectoryDetailed(
            aesBytes.copyOfRange(aesCd.offset.toInt(), (aesCd.offset + aesCd.size).toInt()),
        ).single()
        val truncatedAesSlice = aesBytes.copyOfRange(
            aesEntry.localHeaderOffset.toInt(),
            minOf(aesBytes.size, aesEntry.localHeaderOffset.toInt() + 2400),
        )
        val outAes = ByteArrayOutputStream()
        val aesWritten = SurgicalZipExtractor.extractLocalSlicePrefixToStream(
            sliceInput = ByteArrayInputStream(truncatedAesSlice),
            entry = aesEntry,
            output = outAes,
            password = "aes-prefix-pw",
            maxBytes = 1024L,
        )
        assertThat(aesWritten).isEqualTo(1024L)
        assertThat(outAes.toByteArray()).isEqualTo(rawData.copyOfRange(0, 1024))

        assertThrows<SurgicalDecryptException.WrongPassword> {
            SurgicalZipExtractor.extractLocalSlicePrefixToStream(
                sliceInput = ByteArrayInputStream(truncatedAesSlice),
                entry = aesEntry,
                output = ByteArrayOutputStream(),
                password = "wrong-password",
                maxBytes = 1024L,
            )
        }

        // 3. ZipCrypto truncated slice
        val zipCryptoFile = File(tmp, "zc_prefix.zip")
        val srcRaw = File(tmp, "clip.bin").apply { writeBytes(rawData) }
        ZipFile(zipCryptoFile, "zc-pw".toCharArray()).use { z ->
            z.addFile(
                srcRaw,
                ZipParameters().apply {
                    fileNameInZip = "zc/clip.bin"
                    compressionMethod = CompressionMethod.STORE
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.ZIP_STANDARD
                },
            )
        }
        val zcBytes = zipCryptoFile.readBytes()
        val zcCd = ZipUploader.findCentralDirectoryRange(zcBytes, 0L)!!
        val zcEntry = SurgicalZipExtractor.parseCentralDirectoryDetailed(
            zcBytes.copyOfRange(zcCd.offset.toInt(), (zcCd.offset + zcCd.size).toInt()),
        ).single()
        val truncatedZcSlice = zcBytes.copyOfRange(
            zcEntry.localHeaderOffset.toInt(),
            minOf(zcBytes.size, zcEntry.localHeaderOffset.toInt() + 2000),
        )
        val outZc = ByteArrayOutputStream()
        val zcWritten = SurgicalZipExtractor.extractLocalSlicePrefixToStream(
            sliceInput = ByteArrayInputStream(truncatedZcSlice),
            entry = zcEntry,
            output = outZc,
            password = "zc-pw",
            maxBytes = 1024L,
        )
        assertThat(zcWritten).isEqualTo(1024L)
        assertThat(outZc.toByteArray()).isEqualTo(rawData.copyOfRange(0, 1024))
    }
}
