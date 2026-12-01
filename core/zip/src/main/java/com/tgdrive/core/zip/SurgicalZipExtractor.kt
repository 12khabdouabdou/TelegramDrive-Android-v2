package com.tgdrive.core.zip

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * Metadata needed for surgical byte-range extraction of a single unencrypted entry inside a remote ZIP.
 */
data class SurgicalZipEntry(
    val name: String,
    val compressionMethod: Int,
    val crc32: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
    val isEncrypted: Boolean,
    val isDirectory: Boolean,
)

/**
 * Pure-Kotlin ZIP Central Directory & Local File Header range extractor supporting `STORED` (`0`)
 * and raw `DEFLATED` (`8`) entries with CRC32 verification.
 */
object SurgicalZipExtractor {
    const val METHOD_STORED = 0
    const val METHOD_DEFLATED = 8
    private const val CD_SIGNATURE = 0x02014B50
    private const val LFH_SIGNATURE = 0x04034B50
    private const val MIN_CD_RECORD = 46
    private const val MIN_LFH_RECORD = 30

    fun parseCentralDirectoryDetailed(cdBytes: ByteArray): List<SurgicalZipEntry> {
        val out = ArrayList<SurgicalZipEntry>()
        var pos = 0
        while (pos + MIN_CD_RECORD <= cdBytes.size) {
            if (u32LE(cdBytes, pos) != CD_SIGNATURE.toLong()) {
                pos++
                continue
            }
            val flags = u16LE(cdBytes, pos + 8)
            val method = u16LE(cdBytes, pos + 10)
            val crc = u32LE(cdBytes, pos + 16)
            val compSize = u32LE(cdBytes, pos + 20)
            val uncompSize = u32LE(cdBytes, pos + 24)
            val nameLen = u16LE(cdBytes, pos + 28)
            val extraLen = u16LE(cdBytes, pos + 30)
            val commentLen = u16LE(cdBytes, pos + 32)
            val localOffset = u32LE(cdBytes, pos + 42)
            val totalRecLen = MIN_CD_RECORD + nameLen + extraLen + commentLen
            if (pos + totalRecLen > cdBytes.size) break
            val name = String(cdBytes, pos + MIN_CD_RECORD, nameLen, Charsets.UTF_8)
            val isDir = name.endsWith("/")
            val isEncrypted = (flags and 0x0001) != 0
            out += SurgicalZipEntry(
                name = name,
                compressionMethod = method,
                crc32 = crc,
                compressedSize = compSize,
                uncompressedSize = uncompSize,
                localHeaderOffset = localOffset,
                isEncrypted = isEncrypted,
                isDirectory = isDir,
            )
            pos += totalRecLen
        }
        return out
    }

    fun inflateLocalFileHeaderAndPayload(
        localSlice: ByteArray,
        compressionMethod: Int,
        expectedCompressedSize: Long,
        expectedCrc32: Long? = null,
    ): ByteArray {
        require(localSlice.size >= MIN_LFH_RECORD) { "Local file header slice too short" }
        require(u32LE(localSlice, 0) == LFH_SIGNATURE.toLong()) { "Invalid ZIP local file header signature" }
        val nameLen = u16LE(localSlice, 26)
        val extraLen = u16LE(localSlice, 28)
        val dataStart = MIN_LFH_RECORD + nameLen + extraLen
        val compLen = expectedCompressedSize.toInt()
        require(compLen >= 0 && dataStart + compLen <= localSlice.size) {
            "Compressed slice out of bounds: start=$dataStart comp=$compLen total=${localSlice.size}"
        }
        val plain = when (compressionMethod) {
            METHOD_STORED -> localSlice.copyOfRange(dataStart, dataStart + compLen)
            METHOD_DEFLATED -> {
                val inflater = Inflater(true)
                try {
                    inflater.setInput(localSlice, dataStart, compLen)
                    val out = ByteArrayOutputStream(compLen * 2)
                    val buf = ByteArray(16 * 1024)
                    while (!inflater.finished()) {
                        val count = inflater.inflate(buf)
                        if (count > 0) {
                            out.write(buf, 0, count)
                        } else if (inflater.needsInput() || inflater.needsDictionary()) {
                            break
                        }
                    }
                    out.toByteArray()
                } finally {
                    inflater.end()
                }
            }
            else -> throw IllegalArgumentException("Unsupported ZIP compression method: $compressionMethod")
        }
        if (expectedCrc32 != null) {
            val crc = CRC32().apply { update(plain) }.value
            require(crc == expectedCrc32) { "CRC32 mismatch: expected=$expectedCrc32 actual=$crc" }
        }
        return plain
    }

    private fun u16LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)
}
