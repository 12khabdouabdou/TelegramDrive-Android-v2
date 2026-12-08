package com.tgdrive.core.download.sync

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class VirtualPathOverlayStoreTest {

    @Test
    fun `persist and loadInto round-trips escaped paths atomically`(@TempDir tmp: File) {
        val overlayFile = File(tmp, "overlay.tsv")
        val store = VirtualPathOverlayStore(overlayFile)
        val records = listOf(
            CloudSyncCodec.CloudVirtualPathRecord(10L, 100L, "Work\\2026\tDocs", 1234L),
            CloudSyncCodec.CloudVirtualPathRecord(-100200L, 55L, "Line1\nLine2\rTrimmed", 5678L),
        )

        store.persist(records)
        assertThat(overlayFile.isFile).isTrue()

        val loaded = ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>()
        store.loadInto(loaded)

        assertThat(loaded).hasSize(2)
        assertThat(loaded[10L to 100L]?.virtualPath).isEqualTo("Work\\2026\tDocs")
        assertThat(loaded[-100200L to 55L]?.virtualPath).isEqualTo("Line1\nLine2\rTrimmed")

        store.clear()
        assertThat(overlayFile.exists()).isFalse()
    }
}
