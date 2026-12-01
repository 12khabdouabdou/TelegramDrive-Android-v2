package com.tgdrive.core.security

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CancellationException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * PassVault 2.0 2-tier envelope cryptography (`TGE3`):
 * - Each encrypted file uses an ephemeral 256-bit File Data Encryption Key (DEK).
 * - The DEK is wrapped with the 256-bit Vault Master Key (VMK) via AES-256-GCM.
 * - The VMK itself is wrapped by a PBKDF2-SHA256 passphrase KEK, enabling instant passphrase
 *   rotation without re-encrypting stored files.
 */
object Tge3EnvelopeCrypto {
    val MAGIC_V3: ByteArray = byteArrayOf('T'.code.toByte(), 'G'.code.toByte(), 'E'.code.toByte(), '3'.code.toByte())
    private const val STREAM_VERSION = 1
    private const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val SALT_BYTES = 16
    private const val TAG_BITS = 128
    private const val CHUNK_SIZE = 64 * 1024
    private const val PBKDF2_ITERATIONS = 100_000
    private const val VMK_PREFIX = "TGE3VMK1:"
    private const val AAD_FLAG_DATA: Byte = 0x01
    private const val AAD_FLAG_EOF: Byte = 0x02

    fun generateVmk(): ByteArray = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }

    fun wrapVmkWithPassphrase(vmk: ByteArray, passphrase: String): String {
        require(vmk.size == KEY_BYTES) { "VMK must be 32 bytes" }
        val clean = passphrase.trim()
        require(clean.isNotEmpty()) { "Passphrase must not be blank" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
        val kek = deriveKek(clean.toCharArray(), salt)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            val wrapped = cipher.doFinal(vmk)
            val blob = ByteArray(salt.size + nonce.size + wrapped.size)
            System.arraycopy(salt, 0, blob, 0, salt.size)
            System.arraycopy(nonce, 0, blob, salt.size, nonce.size)
            System.arraycopy(wrapped, 0, blob, salt.size + nonce.size, wrapped.size)
            return VMK_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(blob)
        } finally {
            kek.fill(0)
        }
    }

    fun unwrapVmkWithPassphrase(wrappedVmk: String, passphrase: String): ByteArray {
        val clean = passphrase.trim()
        if (clean.isEmpty() || !wrappedVmk.startsWith(VMK_PREFIX)) {
            throw WrongPassphraseException("Invalid wrapped VMK format")
        }
        val blob = runCatching {
            Base64.getUrlDecoder().decode(wrappedVmk.removePrefix(VMK_PREFIX))
        }.getOrElse {
            throw WrongPassphraseException("Corrupted wrapped VMK", it)
        }
        if (blob.size <= SALT_BYTES + NONCE_BYTES + 16) {
            throw WrongPassphraseException("Truncated wrapped VMK")
        }
        val salt = blob.copyOfRange(0, SALT_BYTES)
        val nonce = blob.copyOfRange(SALT_BYTES, SALT_BYTES + NONCE_BYTES)
        val ciphertext = blob.copyOfRange(SALT_BYTES + NONCE_BYTES, blob.size)
        val kek = deriveKek(clean.toCharArray(), salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw WrongPassphraseException("Incorrect passphrase for Vault Master Key", e)
        } finally {
            kek.fill(0)
        }
    }

    fun rewrapVmk(wrappedVmk: String, oldPassphrase: String, newPassphrase: String): String {
        val vmk = unwrapVmkWithPassphrase(wrappedVmk, oldPassphrase)
        return try {
            wrapVmkWithPassphrase(vmk, newPassphrase)
        } finally {
            vmk.fill(0)
        }
    }

    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        vmk: ByteArray,
        onProgress: ((bytesRead: Long) -> Unit)? = null,
    ) {
        require(vmk.size == KEY_BYTES) { "VMK must be 32 bytes" }
        val rng = SecureRandom()
        val dek = ByteArray(KEY_BYTES).also { rng.nextBytes(it) }
        val wrapNonce = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
        val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
        wrapCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(vmk, "AES"), GCMParameterSpec(TAG_BITS, wrapNonce))
        val wrappedDek = wrapCipher.doFinal(dek)

        val bufIn = BufferedInputStream(input, CHUNK_SIZE)
        val dos = DataOutputStream(BufferedOutputStream(output, CHUNK_SIZE))
        val dekSpec = SecretKeySpec(dek, "AES")
        try {
            dos.write(MAGIC_V3)
            dos.writeByte(STREAM_VERSION)
            dos.write(wrapNonce)
            dos.writeShort(wrappedDek.size)
            dos.write(wrappedDek)

            val plainBuf = ByteArray(CHUNK_SIZE)
            var totalRead = 0L
            var seq = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) throw CancellationException("Encryption cancelled")
                val n = readFullyChunk(bufIn, plainBuf)
                if (n == 0) break
                val nonce = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, dekSpec, GCMParameterSpec(TAG_BITS, nonce))
                cipher.updateAAD(buildChunkAad(seq, AAD_FLAG_DATA))
                val enc = cipher.doFinal(plainBuf, 0, n)
                dos.write(nonce)
                dos.writeInt(enc.size)
                dos.write(enc)
                seq++
                totalRead += n
                onProgress?.invoke(totalRead)
            }
            val eofNonce = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
            val eofCipher = Cipher.getInstance("AES/GCM/NoPadding")
            eofCipher.init(Cipher.ENCRYPT_MODE, dekSpec, GCMParameterSpec(TAG_BITS, eofNonce))
            eofCipher.updateAAD(buildChunkAad(seq, AAD_FLAG_EOF))
            val eofEnc = eofCipher.doFinal(ByteArray(0))
            dos.write(eofNonce)
            dos.writeInt(eofEnc.size)
            dos.write(eofEnc)
            dos.flush()
        } finally {
            dek.fill(0)
        }
    }

    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        vmk: ByteArray,
        onProgress: ((bytesWritten: Long) -> Unit)? = null,
    ) {
        require(vmk.size == KEY_BYTES) { "VMK must be 32 bytes" }
        val dis = DataInputStream(BufferedInputStream(input, CHUNK_SIZE))
        val bos = BufferedOutputStream(output, CHUNK_SIZE)

        val magic = ByteArray(MAGIC_V3.size)
        dis.readFully(magic)
        if (!magic.contentEquals(MAGIC_V3)) throw IllegalArgumentException("Not a TGE3 stream")
        val ver = dis.readUnsignedByte()
        if (ver != STREAM_VERSION) throw IllegalArgumentException("Unsupported TGE3 version $ver")
        val wrapNonce = ByteArray(NONCE_BYTES).also { dis.readFully(it) }
        val wrappedLen = dis.readUnsignedShort()
        val wrappedDek = ByteArray(wrappedLen).also { dis.readFully(it) }

        val unwrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
        unwrapCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(vmk, "AES"), GCMParameterSpec(TAG_BITS, wrapNonce))
        val dek = try {
            unwrapCipher.doFinal(wrappedDek)
        } catch (e: AEADBadTagException) {
            throw WrongPassphraseException("Unable to unwrap TGE3 DEK", e)
        }

        val dekSpec = SecretKeySpec(dek, "AES")
        try {
            var totalWritten = 0L
            var seq = 0L
            var sawEof = false
            while (true) {
                if (Thread.currentThread().isInterrupted) throw CancellationException("Decryption cancelled")
                val nonce = ByteArray(NONCE_BYTES)
                val first = dis.read()
                if (first == -1) break
                nonce[0] = first.toByte()
                dis.readFully(nonce, 1, NONCE_BYTES - 1)
                val encLen = dis.readInt()
                val encBuf = ByteArray(encLen).also { dis.readFully(it) }
                val nextPeek = dis.read()
                val isLast = nextPeek == -1
                if (!isLast) {
                    val pushBack = java.io.PushbackInputStream(dis, 1)
                    pushBack.unread(nextPeek)
                    // Normal data chunk
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, dekSpec, GCMParameterSpec(TAG_BITS, nonce))
                    cipher.updateAAD(buildChunkAad(seq, AAD_FLAG_DATA))
                    val plain = cipher.doFinal(encBuf)
                    bos.write(plain)
                    totalWritten += plain.size
                    onProgress?.invoke(totalWritten)
                    seq++
                    // Continue reading from pushBack by copying into local helper
                    return decryptRemainingChunks(pushBack, bos, dekSpec, seq, totalWritten, onProgress)
                } else {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, dekSpec, GCMParameterSpec(TAG_BITS, nonce))
                    cipher.updateAAD(buildChunkAad(seq, AAD_FLAG_EOF))
                    val plain = cipher.doFinal(encBuf)
                    if (plain.isNotEmpty()) throw AEADBadTagException("Non-empty TGE3 EOF sentinel")
                    sawEof = true
                    break
                }
            }
            if (!sawEof) throw AEADBadTagException("Truncated TGE3 stream")
            bos.flush()
        } finally {
            dek.fill(0)
        }
    }

    private fun decryptRemainingChunks(
        pb: java.io.PushbackInputStream,
        bos: BufferedOutputStream,
        dekSpec: SecretKeySpec,
        startSeq: Long,
        startWritten: Long,
        onProgress: ((bytesWritten: Long) -> Unit)?,
    ) {
        val dis = DataInputStream(pb)
        var seq = startSeq
        var totalWritten = startWritten
        var sawEof = false
        while (true) {
            if (Thread.currentThread().isInterrupted) throw CancellationException("Decryption cancelled")
            val first = pb.read()
            if (first == -1) break
            val nonce = ByteArray(NONCE_BYTES)
            nonce[0] = first.toByte()
            dis.readFully(nonce, 1, NONCE_BYTES - 1)
            val encLen = dis.readInt()
            val encBuf = ByteArray(encLen).also { dis.readFully(it) }
            val peek = pb.read()
            val isLast = peek == -1
            if (!isLast) pb.unread(peek)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, dekSpec, GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(buildChunkAad(seq, if (isLast) AAD_FLAG_EOF else AAD_FLAG_DATA))
            val plain = cipher.doFinal(encBuf)
            if (isLast) {
                if (plain.isNotEmpty()) throw AEADBadTagException("Non-empty TGE3 EOF sentinel")
                sawEof = true
                break
            }
            bos.write(plain)
            totalWritten += plain.size
            onProgress?.invoke(totalWritten)
            seq++
        }
        if (!sawEof) throw AEADBadTagException("Truncated TGE3 stream")
        bos.flush()
    }

    private fun deriveKek(passChars: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passChars, salt, PBKDF2_ITERATIONS, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun buildChunkAad(seq: Long, flag: Byte): ByteArray =
        ByteBuffer.allocate(9).putLong(seq).put(flag).array()

    private fun readFullyChunk(stream: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = stream.read(buf, total, buf.size - total)
            if (n == -1) break
            total += n
        }
        return total
    }
}
