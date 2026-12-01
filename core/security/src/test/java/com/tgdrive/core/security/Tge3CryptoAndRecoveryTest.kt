package com.tgdrive.core.security

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

class Tge3CryptoAndRecoveryTest {

    @Test
    fun `TGE3 encrypts decrypts and rotates passphrase instantly via VMK rewrap`() {
        val vmk = Tge3EnvelopeCrypto.generateVmk()
        val wrappedV1 = Tge3EnvelopeCrypto.wrapVmkWithPassphrase(vmk, "first-strong-pass")
        val samplePlain = ByteArray(200_000) { (it * 31).toByte() }
        val encOut = ByteArrayOutputStream()
        Tge3EnvelopeCrypto.encryptStream(ByteArrayInputStream(samplePlain), encOut, vmk)
        val encrypted = encOut.toByteArray()
        assertThat(BackupCrypto.detectMagicFormat(encrypted)).isEqualTo(EncryptedFileFormat.ENVELOPE_TGE3)

        // Instant passphrase rotation re-wraps only the VMK without re-encrypting the file
        val wrappedV2 = Tge3EnvelopeCrypto.rewrapVmk(wrappedV1, "first-strong-pass", "second-rotated-pass")
        assertThrows<WrongPassphraseException> {
            Tge3EnvelopeCrypto.unwrapVmkWithPassphrase(wrappedV2, "first-strong-pass")
        }

        val unwrapped = Tge3EnvelopeCrypto.unwrapVmkWithPassphrase(wrappedV2, "second-rotated-pass")
        val decOut = ByteArrayOutputStream()
        Tge3EnvelopeCrypto.decryptStream(ByteArrayInputStream(encrypted), decOut, unwrapped)
        assertThat(decOut.toByteArray()).isEqualTo(samplePlain)
    }

    @Test
    fun `BIP39 recovery kit has 2048 unique words round-trips 256 bits and rejects bad checksum`() {
        assertThat(Bip39RecoveryKit.wordCount).isEqualTo(2048)
        assertThat(Bip39RecoveryKit.words.distinct().size).isEqualTo(2048)

        val entropy = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val phrase = Bip39RecoveryKit.encodeRecoveryPhrase(entropy)
        assertThat(phrase).hasSize(24)
        assertThat(Bip39RecoveryKit.decodeRecoveryPhrase(phrase)).isEqualTo(entropy)

        // Swapping the first word with another valid dictionary word breaks SHA-256 checksum
        val tampered = phrase.toMutableList()
        tampered[0] = Bip39RecoveryKit.words.first { it != phrase[0] }
        assertThrows<WrongPassphraseException> {
            Bip39RecoveryKit.decodeRecoveryPhrase(tampered)
        }
    }

    @Test
    fun `Shamir 2-of-3 secret sharing reconstructs exact secret from any 2 shares`() {
        val secret = ByteArray(32) { (it * 17 + 5).toByte() }
        val shares = ShamirSecretSharing.split(secret, threshold = 2, shareCount = 3)
        assertThat(shares).hasSize(3)

        assertThat(ShamirSecretSharing.combine(listOf(shares[0], shares[1]))).isEqualTo(secret)
        assertThat(ShamirSecretSharing.combine(listOf(shares[0], shares[2]))).isEqualTo(secret)
        assertThat(ShamirSecretSharing.combine(listOf(shares[1], shares[2]))).isEqualTo(secret)
    }

    @Test
    fun `zero-knowledge share link extracts #k fragment and decrypts blob`() {
        val key = ZeroKnowledgeShareLink.generateEphemeralKey()
        val url = ZeroKnowledgeShareLink.buildShareUrl("https://t.me/c/1234/56", key)
        assertThat(url).startsWith("https://t.me/c/1234/56#k=")

        val extracted = ZeroKnowledgeShareLink.extractKeyFromUrl(url)
        assertThat(extracted).isEqualTo(key)

        val payload = "Zero-knowledge secret document bytes".toByteArray()
        val blob = ZeroKnowledgeShareLink.encryptBlob(payload, key)
        assertThat(ZeroKnowledgeShareLink.decryptBlob(blob, extracted!!)).isEqualTo(payload)
    }
}
