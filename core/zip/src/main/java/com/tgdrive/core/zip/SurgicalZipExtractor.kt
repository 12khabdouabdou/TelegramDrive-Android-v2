package com.tgdrive.core.zip

import java.io.ByteArrayOutputStream
import java.io.OutputStream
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
 * Pure-Kotlin ZIP Central Directory & Local File Header range extractor supporting ZIP64 (`0x0001`),
 * `STORED` (`0`), and raw `DEFLATED` (`8`) entries with incremental CRC32 verification and
 * streaming output capped to guard against zip bombs.
 */
object SurgicalZipExtractor {
    const val METHOD_STORED = 0
    const val METHOD_DEFLATED = 8
    const val DEFAULT_MAX_OUTPUT_BYTES = 128L * 1024L * 1024L
    private const val CD_SIGNATURE = 0x02014B50
    private const val LFH_SIGNATURE = 0x04034B50
    private const val ZIP64_EXTRA_HEADER_ID = 0x0001
    private const val MASK_32 = 0xFFFFFFFFL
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
            var compSize = u32LE(cdBytes, pos + 20)
            var uncompSize = u32LE(cdBytes, pos + 24)
            val nameLen = u16LE(cdBytes, pos + 28)
            val extraLen = u16LE(cdBytes, pos + 30)
            val commentLen = u16LE(cdBytes, pos + 32)
            var localOffset = u32LE(cdBytes, pos + 42)
            val totalRecLen = MIN_CD_RECORD + nameLen + extraLen + commentLen
            if (pos + totalRecLen > cdBytes.size) break
            val name = String(cdBytes, pos + MIN_CD_RECORD, nameLen, Charsets.UTF_8)
            val isDir = name.endsWith("/")
            val isEncrypted = (flags and 0x0001) != 0

            if ((uncompSize == MASK_32 || compSize == MASK_32 || localOffset == MASK_32) && extraLen >= 4) {
                var ePos = pos + MIN_CD_RECORD + nameLen
                val eEnd = ePos + extraLen
                while (ePos + 4 <= eEnd) {
                    val headerId = u16LE(cdBytes, ePos)
                    val dataSize = u16LE(cdBytes, ePos + 2)
                    if (headerId == ZIP64_EXTRA_HEADER_ID && ePos + 4 + dataSize <= eEnd) {
                        var fPos = ePos + 4
                        val fEnd = fPos + dataSize
                        if (uncompSize == MASK_32 && fPos + 8 <= fEnd) {
                            uncompSize = u64LE(cdBytes, fPos)
                            fPos += 8
                        }
                        if (compSize == MASK_32 && fPos + 8 <= fEnd) {
                            compSize = u64LE(cdBytes, fPos)
                            fPos += 8
                        }
                        if (localOffset == MASK_32 && fPos + 8 <= fEnd) {
                            localOffset = u64LE(cdBytes, fPos)
                        }
                        break
                    }
                    ePos += 4 + dataSize
                }
            }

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

    fun inflateLocalFileHeaderToStream(
        localSlice: ByteArray,
        compressionMethod: Int,
        expectedCompressedSize: Long,
        output: OutputStream,
        expectedCrc32: Long? = null,
        maxOutputBytes: Long = DEFAULT_MAX_OUTPUT_BYTES,
    ): Long {
        require(localSlice.size >= MIN_LFH_RECORD) { "Local file header slice too short" }
        require(u32LE(localSlice, 0) == LFH_SIGNATURE.toLong()) { "Invalid ZIP local file header signature" }
        require(maxOutputBytes > 0L) { "maxOutputBytes must be positive" }
        val nameLen = u16LE(localSlice, 26)
        val extraLen = u16LE(localSlice, 28)
        val dataStart = MIN_LFH_RECORD + nameLen + extraLen
        require(expectedCompressedSize >= 0L && expectedCompressedSize <= Int.MAX_VALUE.toLong()) {
            "Compressed size out of range: $expectedCompressedSize"
        }
        val compLen = expectedCompressedSize.toInt()
        require(dataStart + compLen <= localSlice.size) {
            "Compressed slice out of bounds: start=$dataStart comp=$compLen total=${localSlice.size}"
        }
        val crc32 = CRC32()
        var written = 0L
        when (compressionMethod) {
            METHOD_STORED -> {
                require(compLen.toLong() <= maxOutputBytes) {
                    "Decompressed entry exceeds safety limit ($maxOutputBytes bytes)"
                }
                output.write(localSlice, dataStart, compLen)
                crc32.update(localSlice, dataStart, compLen)
                written = compLen.toLong()
            }
            METHOD_DEFLATED -> {
                val inflater = Inflater(true)
                try {
                    inflater.setInput(localSlice, dataStart, compLen)
                    val buf = ByteArray(16 * 1024)
                    while (!inflater.finished()) {
                        val count = inflater.inflate(buf)
                        if (count > 0) {
                            written += count
                            require(written <= maxOutputBytes) {
                                "Decompressed entry exceeds safety limit ($maxOutputBytes bytes)"
                            }
                            output.write(buf, 0, count)
                            crc32.update(buf, 0, count)
                        } else if (inflater.needsInput() || inflater.needsDictionary()) {
                            break
                        }
                    }
                } finally {
                    inflater.end()
                }
            }
            else -> throw IllegalArgumentException("Unsupported ZIP compression method: $compressionMethod")
        }
        if (expectedCrc32 != null) {
            val actualCrc = crc32.value
            require(actualCrc == expectedCrc32) { "CRC32 mismatch: expected=$expectedCrc32 actual=$actualCrc" }
        }
        return written
    }

    fun inflateLocalFileHeaderAndPayload(
        localSlice: ByteArray,
        compressionMethod: Int,
        expectedCompressedSize: Long,
        expectedCrc32: Long? = null,
        maxOutputBytes: Long = DEFAULT_MAX_OUTPUT_BYTES,
    ): ByteArray {
        val out = ByteArrayOutputStream(minOf(expectedCompressedSize.coerceAtLeast(64L), 1024L * 1024L).toInt())
        inflateLocalFileHeaderToStream(
            localSlice = localSlice,
            compressionMethod = compressionMethod,
            expectedCompressedSize = expectedCompressedSize,
            output = out,
            expectedCrc32 = expectedCrc32,
            maxOutputBytes = maxOutputBytes,
        )
        return out.toByteArray()
    }

    private fun u16LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    private fun u64LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24) or
            ((b[off + 4].toLong() and 0xFFL) shl 32) or
            ((b[off + 5].toLong() and 0xFFL) shl 40) or
            ((b[off + 6].toLong() and 0xFFL) shl 48) or
            ((b[off + 7].toLong() and 0xFFL) shl 56)
}
