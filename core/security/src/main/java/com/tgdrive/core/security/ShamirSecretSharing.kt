package com.tgdrive.core.security

import java.security.SecureRandom
import java.util.Base64

/**
 * Pure-Kotlin Shamir's Secret Sharing over GF(256) (AES irreducible polynomial 0x11B).
 * Splits any Vault Master Key into [shareCount] compact shares requiring [threshold] shares
 * (e.g. 2-of-3 trusted family contacts) to reconstruct.
 */
object ShamirSecretSharing {
    private const val SHARE_PREFIX = "tgss1:"

    data class Share(val x: Int, val y: ByteArray) {
        fun encode(): String =
            "$SHARE_PREFIX$x:${Base64.getUrlEncoder().withoutPadding().encodeToString(y)}"
    }

    fun split(secret: ByteArray, threshold: Int = 2, shareCount: Int = 3): List<String> {
        require(secret.isNotEmpty()) { "Secret must not be empty" }
        require(threshold in 2..shareCount && shareCount <= 255) {
            "Invalid threshold=$threshold / shareCount=$shareCount"
        }
        val rng = SecureRandom()
        val ys = Array(shareCount) { ByteArray(secret.size) }
        val coeffs = ByteArray(threshold)
        for (byteIdx in secret.indices) {
            coeffs[0] = secret[byteIdx]
            for (k in 1 until threshold) {
                coeffs[k] = rng.nextInt(256).toByte()
            }
            for (s in 0 until shareCount) {
                val x = s + 1
                ys[s][byteIdx] = evalPoly(coeffs, x).toByte()
            }
        }
        return (0 until shareCount).map { s -> Share(s + 1, ys[s]).encode() }
    }

    fun combine(encodedShares: List<String>): ByteArray {
        require(encodedShares.size >= 2) { "At least 2 shares required" }
        val parsed = encodedShares.map { parseShare(it) }.distinctBy { it.x }
        require(parsed.size >= 2) { "Distinct shares required" }
        val len = parsed.first().y.size
        require(parsed.all { it.y.size == len }) { "All shares must have equal length" }

        val out = ByteArray(len)
        for (byteIdx in 0 until len) {
            var acc = 0
            for (i in parsed.indices) {
                val xi = parsed[i].x
                val yi = parsed[i].y[byteIdx].toInt() and 0xFF
                var num = 1
                var den = 1
                for (j in parsed.indices) {
                    if (i == j) continue
                    val xj = parsed[j].x
                    num = gfMul(num, xj) // 0 xor xj == xj at x = 0
                    den = gfMul(den, xi xor xj)
                }
                val lagrange = gfMul(yi, gfDiv(num, den))
                acc = acc xor lagrange
            }
            out[byteIdx] = acc.toByte()
        }
        return out
    }

    fun parseShare(raw: String): Share {
        val clean = raw.trim()
        require(clean.startsWith(SHARE_PREFIX)) { "Invalid share prefix" }
        val rest = clean.removePrefix(SHARE_PREFIX)
        val sep = rest.indexOf(':')
        require(sep > 0) { "Malformed Shamir share" }
        val x = rest.substring(0, sep).toIntOrNull()?.takeIf { it in 1..255 }
            ?: throw IllegalArgumentException("Invalid share index")
        val y = Base64.getUrlDecoder().decode(rest.substring(sep + 1))
        return Share(x, y)
    }

    private fun evalPoly(coeffs: ByteArray, x: Int): Int {
        var res = 0
        for (k in coeffs.indices.reversed()) {
            res = gfMul(res, x) xor (coeffs[k].toInt() and 0xFF)
        }
        return res
    }

    private fun gfMul(aIn: Int, bIn: Int): Int {
        var a = aIn and 0xFF
        var b = bIn and 0xFF
        var p = 0
        for (i in 0 until 8) {
            if ((b and 1) != 0) p = p xor a
            val hi = a and 0x80
            a = (a shl 1) and 0xFF
            if (hi != 0) a = a xor 0x1B
            b = b ushr 1
        }
        return p
    }

    private fun gfDiv(a: Int, b: Int): Int {
        require(b != 0) { "GF(256) division by zero" }
        return gfMul(a, gfPow(b, 254))
    }

    private fun gfPow(base: Int, exp: Int): Int {
        var res = 1
        var b = base and 0xFF
        var e = exp
        while (e > 0) {
            if ((e and 1) != 0) res = gfMul(res, b)
            b = gfMul(b, b)
            e = e ushr 1
        }
        return res
    }
}
