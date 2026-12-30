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

    @Test
    fun `concurrent persist and loadInto leaves valid file without leftover temp files`(@TempDir tmp: File) {
        val overlayFile = File(tmp, "overlay_concurrent.tsv")
        val store = VirtualPathOverlayStore(overlayFile)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        try {
            val futures = (1..4).map { worker ->
                pool.submit {
                    try {
                        for (i in 1..25) {
                            val records = listOf(
                                CloudSyncCodec.CloudVirtualPathRecord(
                                    worker.toLong(),
                                    i.toLong(),
                                    "Folder/$worker/$i",
                                    (worker * 1000 + i).toLong(),
                                ),
                            )
                            store.persist(records)
                            val loaded = ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>()
                            store.loadInto(loaded)
                            assertThat(loaded).hasSize(1)
                        }
                    } catch (t: Throwable) {
                        errors.add(t)
                    }
                }
            }
            futures.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        assertThat(errors).isEmpty()
        assertThat(overlayFile.isFile).isTrue()
        val leftoverTmps = tmp.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertThat(leftoverTmps).isEmpty()
    }
}
