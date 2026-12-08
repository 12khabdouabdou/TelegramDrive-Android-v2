package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class UploadRetrySpecCodecTest {

    @Test
    fun `encodeKvMap and decodeKvMap round-trip special characters`() {
        val original = linkedMapOf(
            "name" to "report=final\\v2\nline2\rcrlf",
            "empty" to "",
            "vpath" to "Photos/2026\\Summer=Trip",
            "unicode" to "café_日本語_📄",
        )
        val encoded = UploadRetrySpecCodec.encodeKvMap(original)
        val decoded = UploadRetrySpecCodec.decodeKvMap(encoded)
        assertThat(decoded).isEqualTo(original)
    }

    @Test
    fun `decodeKvMap returns empty map for blank input`() {
        assertThat(UploadRetrySpecCodec.decodeKvMap("")).isEmpty()
        assertThat(UploadRetrySpecCodec.decodeKvMap("   \n  ")).isEmpty()
    }
}
