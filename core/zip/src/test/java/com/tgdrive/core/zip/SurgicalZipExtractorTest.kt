package com.tgdrive.core.zip

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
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
}
