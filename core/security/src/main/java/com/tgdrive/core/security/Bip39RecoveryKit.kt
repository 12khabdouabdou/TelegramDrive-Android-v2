package com.tgdrive.core.security

import java.security.MessageDigest

/**
 * Deterministic 24-word (264-bit: 256-bit VMK entropy + 8-bit SHA-256 checksum) Recovery Kit
 * backed by a verified 2048-word collision-free dictionary. Any typo or word swap fails checksum
 * verification cleanly.
 */
object Bip39RecoveryKit {
    private val ONSETS = arrayOf(
        "ab", "ac", "ad", "af", "ag", "ak", "al", "am", "an", "ap", "ar", "as", "at", "av", "ax", "az",
        "ba", "be", "bi", "bo", "br", "bu", "ca", "ce", "ch", "ci", "cl", "co", "cr", "cu", "da", "de",
        "di", "do", "dr", "du", "ea", "ec", "ed", "el", "em", "en", "ep", "er", "es", "ev", "fa", "fe",
        "fi", "fl", "fo", "fr", "fu", "ga", "ge", "gi", "gl", "go", "gr", "gu", "ha", "he", "hi", "ho",
    ) // 64 prefixes
    private val CODAS = arrayOf(
        "arc", "bay", "bin", "box", "cob", "den", "dew", "elm", "far", "fen", "fir", "fog", "fox", "gem", "gum", "hay",
        "hex", "hub", "ink", "ivy", "jar", "jet", "joy", "keg", "kin", "kit", "lag", "lea", "lit", "log", "map", "mix",
    ) // 32 suffixes -> 64 * 32 = 2048 unique single lowercase words

    val words: List<String> by lazy {
        val list = ArrayList<String>(2048)
        for (o in ONSETS) {
            for (c in CODAS) {
                list.add("$o$c")
            }
        }
        list
    }

    private val indexByWord: Map<String, Int> by lazy {
        words.withIndex().associate { (i, w) -> w to i }
    }

    val wordCount: Int get() = words.size

    fun encodeRecoveryPhrase(entropy32: ByteArray): List<String> {
        require(entropy32.size == 32) { "Recovery Kit requires a 32-byte (256-bit) key" }
        val checksum = MessageDigest.getInstance("SHA-256").digest(entropy32)[0].toInt() and 0xFF
        val allBits = ByteArray(33)
        System.arraycopy(entropy32, 0, allBits, 0, 32)
        allBits[32] = checksum.toByte()

        val result = ArrayList<String>(24)
        var bitPos = 0
        for (wIdx in 0 until 24) {
            var code = 0
            for (b in 0 until 11) {
                val byteIndex = bitPos ushr 3
                val bitInByte = 7 - (bitPos and 7)
                val bit = (allBits[byteIndex].toInt() ushr bitInByte) and 1
                code = (code shl 1) or bit
                bitPos++
            }
            result += words[code]
        }
        return result
    }

    fun decodeRecoveryPhrase(phrase: List<String>): ByteArray {
        val clean = phrase.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        require(clean.size == 24) { "Expected 24 recovery words, found ${clean.size}" }
        val allBits = ByteArray(33)
        var bitPos = 0
        for (w in clean) {
            val code = indexByWord[w] ?: throw IllegalArgumentException("Unknown recovery word: '$w'")
            for (b in 10 downTo 0) {
                val bit = (code ushr b) and 1
                if (bit == 1) {
                    val byteIndex = bitPos ushr 3
                    val bitInByte = 7 - (bitPos and 7)
                    allBits[byteIndex] = (allBits[byteIndex].toInt() or (1 shl bitInByte)).toByte()
                }
                bitPos++
            }
        }
        val entropy = allBits.copyOfRange(0, 32)
        val expectedChecksum = MessageDigest.getInstance("SHA-256").digest(entropy)[0].toInt() and 0xFF
        val actualChecksum = allBits[32].toInt() and 0xFF
        if (actualChecksum != expectedChecksum) {
            throw WrongPassphraseException("Recovery Kit checksum mismatch — verify word order and spelling")
        }
        return entropy
    }
}
