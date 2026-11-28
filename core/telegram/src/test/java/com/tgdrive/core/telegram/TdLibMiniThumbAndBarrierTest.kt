package com.tgdrive.core.telegram

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.security.KeystoreHelper
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class TdLibMiniThumbAndBarrierTest {

    private fun makeClient(): TdLibTelegramClient {
        val d = UnconfinedTestDispatcher()
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        return TdLibTelegramClient(
            dispatchers = dispatchers,
            appContext = mockk<Context>(relaxed = true),
            keystoreHelper = mockk<KeystoreHelper>(relaxed = true),
        )
    }

    @Test
    fun `shared flood wait barrier tracks latest expiry and returns 0 once elapsed`() {
        val client = makeClient()
        assertThat(client.pendingFloodWaitDelayMs(nowMs = 1_000L)).isEqualTo(0L)

        client.recordFloodWaitUntil(waitSec = 10, nowMs = 1_000L) // expires at 12_000L
        assertThat(client.pendingFloodWaitDelayMs(nowMs = 2_000L)).isEqualTo(10_000L)

        // Shorter flood wait must not shorten an active longer barrier
        client.recordFloodWaitUntil(waitSec = 3, nowMs = 2_000L) // would be 6_000L < 12_000L
        assertThat(client.pendingFloodWaitDelayMs(nowMs = 2_000L)).isEqualTo(10_000L)

        assertThat(client.pendingFloodWaitDelayMs(nowMs = 12_000L)).isEqualTo(0L)
        assertThat(client.pendingFloodWaitDelayMs(nowMs = 15_000L)).isEqualTo(0L)
    }

    @Test
    fun `trimMiniThumbsDir deletes oldest files first to satisfy count and byte caps`(@TempDir dir: File) {
        val f1 = File(dir, "1_1.jpg").apply {
            writeBytes(ByteArray(10))
            setLastModified(1_000L)
        }
        val f2 = File(dir, "1_2.jpg").apply {
            writeBytes(ByteArray(10))
            setLastModified(2_000L)
        }
        val f3 = File(dir, "1_3.jpg").apply {
            writeBytes(ByteArray(10))
            setLastModified(3_000L)
        }

        TdLibTelegramClient.trimMiniThumbsDir(dir = dir, maxFiles = 2, maxBytes = 15L)

        assertThat(f1.exists()).isFalse()
        assertThat(f2.exists()).isFalse()
        assertThat(f3.exists()).isTrue()
    }
}
