package com.tgdrive.core.zip

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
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
}
