package com.tgdrive.core.telegram

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ChunkedFileManifestTest {

    @Test
    fun `json round-trip preserves metadata quotes and parts`() {
        val manifest = ChunkedFileManifest(
            version = 1,
            fileName = "Director's \"Cut\" 4K.mkv",
            mimeType = "video/x-matroska",
            totalSize = 5_000_000_000L,
            sha256 = "deadbeef",
            isEncrypted = false,
            parts = listOf(
                ChunkPart(0, 101L, "r0", 0L, 2_000_000_000L, "part001"),
                ChunkPart(1, 102L, "r1", 2_000_000_000L, 2_000_000_000L, "part002"),
                ChunkPart(2, 103L, "r2", 4_000_000_000L, 1_000_000_000L, "part003"),
            ),
        )
        val parsed = ChunkedFileManifest.fromJson(manifest.toJson())
        assertThat(parsed).isEqualTo(manifest)
    }

    @Test
    fun `locateOffset resolves exact chunk and relative offset across 3 chunks`() {
        val manifest = ChunkedFileManifest(
            fileName = "movie.mp4",
            mimeType = "video/mp4",
            totalSize = 300L,
            parts = listOf(
                ChunkPart(0, 1L, "r0", 0L, 100L, "p0"),
                ChunkPart(1, 2L, "r1", 100L, 120L, "p1"),
                ChunkPart(2, 3L, "r2", 220L, 80L, "p2"),
            ),
        )
        val a = ChunkedFileManifest.locateOffset(manifest, 0L)
        assertThat(a?.first?.index).isEqualTo(0)
        assertThat(a?.second).isEqualTo(0L)

        val b = ChunkedFileManifest.locateOffset(manifest, 150L)
        assertThat(b?.first?.index).isEqualTo(1)
        assertThat(b?.second).isEqualTo(50L)

        val c = ChunkedFileManifest.locateOffset(manifest, 299L)
        assertThat(c?.first?.index).isEqualTo(2)
        assertThat(c?.second).isEqualTo(79L)

        assertThat(ChunkedFileManifest.locateOffset(manifest, -1L)).isNull()
        assertThat(ChunkedFileManifest.locateOffset(manifest, 300L)).isNull()
    }
}
