package com.tgdrive.core.zip

import net.lingala.zip4j.exception.ZipException as Zip4jException
import net.lingala.zip4j.io.inputstream.ZipInputStream as Zip4jInputStream
import net.lingala.zip4j.model.FileHeader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.util.zip.ZipException

/**
 * Metadata needed for surgical byte-range extraction of a single entry inside a remote ZIP,
 * covering both unencrypted entries and encrypted entries (WinZip AES `0x9901` / ZipCrypto).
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
    val generalPurposeFlags: Int = 0,
    val aesUnderlyingMethod: Int? = null,
    val aesStrength: Int? = null,
    val aesVendorVersion: Int? = null,
) {
    val effectiveCompressionMethod: Int
        get() = if (compressionMethod == SurgicalZipExtractor.METHOD_WINZIP_AES) {
            aesUnderlyingMethod ?: compressionMethod
        } else {
            compressionMethod
        }

    val isSurgicallySupportedMethod: Boolean
        get() = effectiveCompressionMethod == SurgicalZipExtractor.METHOD_STORED ||
            effectiveCompressionMethod == SurgicalZipExtractor.METHOD_DEFLATED
}

sealed class SurgicalDecryptException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    class PasswordRequired : SurgicalDecryptException("Password required for encrypted ZIP entry")
    class WrongPassword(cause: Throwable? = null) : SurgicalDecryptException("Incorrect password", cause)
}

/**
 * Pure-Kotlin ZIP Central Directory & Local File Header range extractor supporting ZIP64 (`0x0001`),
 * WinZip AES (`0x9901` / method `99`), PKWARE ZipCrypto, `STORED` (`0`), and raw `DEFLATED` (`8`) entries
 * with integrity verification and streaming output capped to guard against zip bombs.
 */
object SurgicalZipExtractor {
    const val METHOD_STORED = 0
    const val METHOD_DEFLATED = 8
    const val METHOD_WINZIP_AES = 99
    const val DEFAULT_MAX_OUTPUT_BYTES = 128L * 1024L * 1024L
    const val DEFAULT_MAX_COMPRESSION_RATIO = 100L
    private const val RATIO_CHECK_MIN_BYTES = 10L * 1024L * 1024L
    private const val CD_SIGNATURE = 0x02014B50
    private const val LFH_SIGNATURE = 0x04034B50
    private const val ZIP64_EXTRA_HEADER_ID = 0x0001
    private const val WINZIP_AES_EXTRA_HEADER_ID = 0x9901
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

            var aesVendorVersion: Int? = null
            var aesStrength: Int? = null
            var aesUnderlyingMethod: Int? = null
            var parsedZip64 = false

            if (extraLen >= 4) {
                var ePos = pos + MIN_CD_RECORD + nameLen
                val eEnd = ePos + extraLen
                while (ePos + 4 <= eEnd) {
                    val headerId = u16LE(cdBytes, ePos)
                    val dataSize = u16LE(cdBytes, ePos + 2)
                    if (ePos + 4 + dataSize > eEnd) break
                    if (!parsedZip64 &&
                        headerId == ZIP64_EXTRA_HEADER_ID &&
                        (uncompSize == MASK_32 || compSize == MASK_32 || localOffset == MASK_32)
                    ) {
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
                        parsedZip64 = true
                    } else if (headerId == WINZIP_AES_EXTRA_HEADER_ID && dataSize >= 7) {
                        aesVendorVersion = u16LE(cdBytes, ePos + 4)
                        aesStrength = cdBytes[ePos + 8].toInt() and 0xFF
                        aesUnderlyingMethod = u16LE(cdBytes, ePos + 9)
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
                generalPurposeFlags = flags,
                aesUnderlyingMethod = aesUnderlyingMethod,
                aesStrength = aesStrength,
                aesVendorVersion = aesVendorVersion,
            )
            pos += totalRecLen
        }
        return out
    }

    /**
     * Computes exact byte length of `[Local File Header + compressed/encrypted payload]`
     * using the first 30+ bytes of the Local File Header. Returns `null` when [lfhPrefix]
     * is truncated or lacks the local file header signature (`0x04034B50`).
     */
    fun computeExactLocalSliceLength(
        lfhPrefix: ByteArray,
        compressedSize: Long,
    ): Long? {
        if (lfhPrefix.size < MIN_LFH_RECORD) return null
        if (u32LE(lfhPrefix, 0) != LFH_SIGNATURE.toLong()) return null
        if (compressedSize < 0L) return null
        val nameLen = u16LE(lfhPrefix, 26)
        val extraLen = u16LE(lfhPrefix, 28)
        return MIN_LFH_RECORD.toLong() + nameLen.toLong() + extraLen.toLong() + compressedSize
    }

    /**
     * Streams, decrypts (if encrypted via WinZip AES or ZipCrypto), inflates, verifies
     * integrity (HMAC-SHA1 / CRC32), and writes a single ZIP entry slice to [output].
     *
     * Supplying [entry] metadata from the Central Directory avoids reading trailing data
     * descriptors when bit 3 (`0x0008`) is set.
     */
    fun extractLocalSliceToStream(
        sliceInput: InputStream,
        entry: SurgicalZipEntry,
        output: OutputStream,
        password: String? = null,
        maxOutputBytes: Long = DEFAULT_MAX_OUTPUT_BYTES,
        maxCompressionRatio: Long = DEFAULT_MAX_COMPRESSION_RATIO,
    ): Long {
        require(maxOutputBytes > 0L) { "maxOutputBytes must be positive" }
        require(entry.isSurgicallySupportedMethod) {
            "Unsupported ZIP compression method: ${entry.compressionMethod}"
        }
        if (entry.isEncrypted && password.isNullOrEmpty()) {
            throw SurgicalDecryptException.PasswordRequired()
        }

        val fileHeader = buildFileHeaderHint(entry)
        val effectivePassword = if (entry.isEncrypted) password else null
        val zis = if (!effectivePassword.isNullOrEmpty()) {
            Zip4jInputStream(sliceInput, effectivePassword.toCharArray())
        } else {
            Zip4jInputStream(sliceInput)
        }

        var written = 0L
        try {
            val lfh = zis.getNextEntry(fileHeader, false)
                ?: throw EOFException("Missing ZIP local file header for '${entry.name}'")
            if (lfh.isDirectory) return 0L
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = zis.read(buf)
                if (read <= 0) break
                written += read
                require(written <= maxOutputBytes) {
                    "Decompressed entry exceeds safety limit ($maxOutputBytes bytes)"
                }
                if (written > RATIO_CHECK_MIN_BYTES &&
                    entry.compressedSize > 0L &&
                    (written / entry.compressedSize) > maxCompressionRatio
                ) {
                    val ratio = written / entry.compressedSize
                    throw SecurityException("Suspicious compression ratio ($ratio:1) in '${entry.name}'")
                }
                output.write(buf, 0, read)
            }
            output.flush()
            return written
        } catch (e: SurgicalDecryptException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Zip4jException) {
            if (entry.isEncrypted && isWrongPasswordZip4j(e)) {
                throw SurgicalDecryptException.WrongPassword(e)
            }
            throw e
        } catch (e: IOException) {
            if (entry.isEncrypted && isWrongPasswordIo(e)) {
                throw SurgicalDecryptException.WrongPassword(e)
            }
            throw e
        } finally {
            runCatching { zis.close() }
        }
    }

    /**
     * Extracts up to [maxBytes] from the head of a possibly truncated local slice stream
     * (supporting `STORED`, `DEFLATED`, WinZip AES, and ZipCrypto) for media thumbnail generation.
     *
     * Truncated slices stop cleanly at EOF once plaintext prefix bytes have been written instead
     * of failing on trailing ZIP data/MAC checks, while wrong passwords on encrypted entries still
     * throw [SurgicalDecryptException.WrongPassword].
     */
    fun extractLocalSlicePrefixToStream(
        sliceInput: InputStream,
        entry: SurgicalZipEntry,
        output: OutputStream,
        password: String? = null,
        maxBytes: Long,
    ): Long {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        require(entry.isSurgicallySupportedMethod) {
            "Unsupported ZIP compression method: ${entry.compressionMethod}"
        }
        if (entry.isEncrypted && password.isNullOrEmpty()) {
            throw SurgicalDecryptException.PasswordRequired()
        }

        val fileHeader = buildFileHeaderHint(entry)
        val effectivePassword = if (entry.isEncrypted) password else null
        val zis = if (!effectivePassword.isNullOrEmpty()) {
            Zip4jInputStream(sliceInput, effectivePassword.toCharArray())
        } else {
            Zip4jInputStream(sliceInput)
        }

        var written = 0L
        try {
            val lfh = zis.getNextEntry(fileHeader, false)
                ?: throw EOFException("Missing ZIP local file header for '${entry.name}'")
            if (lfh.isDirectory) return 0L
            val buf = ByteArray(16 * 1024)
            while (written < maxBytes) {
                val toRead = minOf(buf.size.toLong(), maxBytes - written).toInt()
                val read = try {
                    zis.read(buf, 0, toRead)
                } catch (e: Zip4jException) {
                    if (written > 0L && !isWrongPasswordZip4j(e)) {
                        break
                    }
                    throw e
                } catch (e: IOException) {
                    if (written > 0L && !(entry.isEncrypted && isWrongPasswordIo(e))) {
                        break
                    }
                    throw e
                }
                if (read <= 0) break
                output.write(buf, 0, read)
                written += read
            }
            output.flush()
            return written
        } catch (e: SurgicalDecryptException) {
            throw e
        } catch (e: Zip4jException) {
            if (entry.isEncrypted && isWrongPasswordZip4j(e)) {
                throw SurgicalDecryptException.WrongPassword(e)
            }
            if (written > 0L) {
                output.flush()
                return written
            }
            throw e
        } catch (e: IOException) {
            if (entry.isEncrypted && isWrongPasswordIo(e)) {
                throw SurgicalDecryptException.WrongPassword(e)
            }
            if (written > 0L) {
                output.flush()
                return written
            }
            throw e
        } finally {
            runCatching { zis.close() }
        }
    }

    /**
     * Probes [password] against a small Local File Header + encryption verifier head slice
     * (`headSlice`) without downloading large entry payloads.
     */
    fun probeLocalHeaderPassword(
        headSlice: ByteArray,
        entry: SurgicalZipEntry,
        password: String,
    ): Boolean {
        if (password.isEmpty() || headSlice.size < MIN_LFH_RECORD) return false
        if (u32LE(headSlice, 0) != LFH_SIGNATURE.toLong()) return false
        val fileHeader = buildFileHeaderHint(entry)
        val zis = Zip4jInputStream(ByteArrayInputStream(headSlice), password.toCharArray())
        return try {
            zis.getNextEntry(fileHeader, false) != null
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { zis.close() }
        }
    }

    private fun buildFileHeaderHint(entry: SurgicalZipEntry): FileHeader =
        FileHeader().apply {
            fileName = entry.name
            isDirectory = entry.isDirectory
            crc = entry.crc32
            compressedSize = entry.compressedSize
            uncompressedSize = entry.uncompressedSize
            isEncrypted = entry.isEncrypted
        }

    private fun isWrongPasswordZip4j(e: Zip4jException): Boolean {
        if (e.type == Zip4jException.Type.WRONG_PASSWORD ||
            e.type == Zip4jException.Type.CHECKSUM_MISMATCH
        ) {
            return true
        }
        val msg = e.message.orEmpty()
        return msg.contains("wrong password", ignoreCase = true) ||
            msg.contains("password", ignoreCase = true) ||
            msg.contains("aes", ignoreCase = true) ||
            msg.contains("mac", ignoreCase = true) ||
            msg.contains("crc", ignoreCase = true) ||
            msg.contains("checksum", ignoreCase = true)
    }

    private fun isWrongPasswordIo(e: IOException): Boolean {
        if (e is ZipException || e.cause is DataFormatException) return true
        val msg = e.message.orEmpty()
        return msg.contains("wrong password", ignoreCase = true) ||
            msg.contains("aes", ignoreCase = true) ||
            msg.contains("mac", ignoreCase = true) ||
            msg.contains("crc", ignoreCase = true) ||
            msg.contains("checksum", ignoreCase = true)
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
