package com.tgdrive.core.download.sync

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentHashMap

class CloudSyncLwwTrimTest {

    @Test
    fun `trimMapByTimestamp evicts oldest entries first and retains newest mutations`() {
        val map = ConcurrentHashMap<Long, CloudSyncCodec.CloudStarRecord>()
        map[1L] = CloudSyncCodec.CloudStarRecord(1L, 1L, true, updatedAtMs = 100L)
        map[2L] = CloudSyncCodec.CloudStarRecord(1L, 2L, true, updatedAtMs = 500L)
        map[3L] = CloudSyncCodec.CloudStarRecord(1L, 3L, true, updatedAtMs = 200L)
        map[4L] = CloudSyncCodec.CloudStarRecord(1L, 4L, true, updatedAtMs = 400L)
        map[5L] = CloudSyncCodec.CloudStarRecord(1L, 5L, true, updatedAtMs = 300L)

        CloudSyncManager.trimMapByTimestamp(map, maxSize = 3) { it.updatedAtMs }

        assertThat(map.keys).containsExactly(2L, 4L, 5L)
    }
}
