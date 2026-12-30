package com.tgdrive.core.telegram

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.security.KeystoreHelper
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.drinkless.tdlib.TdApi
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TdLibSendTest {

    private fun makeClient(dispatcher: CoroutineDispatcher): TdLibTelegramClient {
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = dispatcher
            override val default: CoroutineDispatcher = dispatcher
            override val main: CoroutineDispatcher = dispatcher
            override val unconfined: CoroutineDispatcher = dispatcher
        }
        return TdLibTelegramClient(
            dispatchers = dispatchers,
            appContext = mockk<Context>(relaxed = true),
            keystoreHelper = mockk<KeystoreHelper>(relaxed = true),
        )
    }

    @Test
    fun `send resumes with IllegalStateException when TDLib returns null object`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        client.rawSendOverride = { _, onResult, _ ->
            onResult(null)
        }

        val thrown = try {
            client.send<TdApi.User>(TdApi.GetMe())
            null
        } catch (t: Throwable) {
            t
        }

        assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
        assertThat(thrown!!.message).contains("GetMe")
    }

    @Test
    fun `send preserves exception class when TDLib raises null-message Throwable`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        client.rawSendOverride = { _, _, onException ->
            onException(IllegalArgumentException())
        }

        val thrown = try {
            client.send<TdApi.User>(TdApi.GetMe())
            null
        } catch (t: Throwable) {
            t
        }

        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `send retries automatically after transient FLOOD_WAIT`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        var calls = 0
        client.rawSendOverride = { _, onResult, _ ->
            calls++
            if (calls == 1) {
                onResult(TdApi.Error().apply {
                    code = 420
                    message = "FLOOD_WAIT_1"
                })
            } else {
                onResult(TdApi.User().apply { id = 99L })
            }
        }

        val user = client.send<TdApi.User>(TdApi.GetMe())

        assertThat(calls).isEqualTo(2)
        assertThat(user.id).isEqualTo(99L)
    }

    @Test
    fun `send propagates CancellationException without masking`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        client.rawSendOverride = { _, _, onException ->
            onException(CancellationException("cancelled"))
        }

        val thrown = try {
            client.send<TdApi.User>(TdApi.GetMe())
            null
        } catch (t: Throwable) {
            t
        }

        assertThat(thrown).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `listFolders retries once when GetChats initially returns empty chatIds`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        var getChatsCalls = 0
        client.rawSendOverride = { fn, onResult, _ ->
            when (fn) {
                is TdApi.GetMe -> onResult(TdApi.User().apply { id = 42L })
                is TdApi.LoadChats -> onResult(TdApi.Ok())
                is TdApi.GetChats -> {
                    getChatsCalls++
                    val ids = if (getChatsCalls == 1) longArrayOf() else longArrayOf(1001L)
                    onResult(TdApi.Chats().apply { chatIds = ids })
                }
                is TdApi.GetChat -> onResult(TdApi.Chat().apply {
                    id = 1001L
                    title = "Photos"
                    type = TdApi.ChatTypeSupergroup(77L, true)
                })
                is TdApi.GetSupergroup -> onResult(TdApi.Supergroup().apply {
                    id = 77L
                    status = TdApi.ChatMemberStatusCreator()
                })
                else -> onResult(TdApi.Ok())
            }
        }

        val folders = client.listFolders()

        assertThat(getChatsCalls).isEqualTo(2)
        assertThat(folders.map { it.chatId to it.title }).containsExactly(
            42L to "Saved Messages",
            1001L to "Photos",
        ).inOrder()
    }

    @Test
    fun `findAllSystemChannelIds retries empty main chats and merges server search sorted`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        var getChatsCalls = 0
        client.rawSendOverride = { fn, onResult, _ ->
            when (fn) {
                is TdApi.LoadChats -> onResult(TdApi.Ok())
                is TdApi.GetChats -> {
                    getChatsCalls++
                    val ids = if (getChatsCalls == 1) longArrayOf() else longArrayOf(300L, 200L)
                    onResult(TdApi.Chats().apply { chatIds = ids })
                }
                is TdApi.SearchChatsOnServer -> {
                    onResult(TdApi.Chats().apply { chatIds = longArrayOf(100L, 300L) })
                }
                is TdApi.GetChat -> onResult(TdApi.Chat().apply {
                    id = fn.chatId
                    title = if (fn.chatId == 200L) "Other" else TelegramClient.SYSTEM_CHANNEL_TITLE
                    type = TdApi.ChatTypeSupergroup(fn.chatId + 10L, true)
                })
                is TdApi.GetSupergroup -> onResult(TdApi.Supergroup().apply {
                    id = fn.supergroupId
                    status = TdApi.ChatMemberStatusCreator()
                })
                else -> onResult(TdApi.Ok())
            }
        }

        val channels = client.findAllSystemChannelIds()

        assertThat(getChatsCalls).isEqualTo(2)
        assertThat(channels).containsExactly(100L, 300L).inOrder()
    }

    @Test
    fun `TelegramPathTag round-trips subfolder paths and toDomainFile parses caption`() {
        val caption = TelegramPathTag.formatCaption(" /Work/2026/../Taxes/ ")
        assertThat(caption).isEqualTo("tgdrive:path=Work/2026/Taxes")

        val tdMsg = TdApi.Message().apply {
            id = 55L
            chatId = 100L
            date = 1_700_000_000
            content = TdApi.MessageDocument().apply {
                this.caption = TdApi.FormattedText("Some note\n$caption", emptyArray())
                document = TdApi.Document().apply {
                    fileName = "receipt.pdf"
                    mimeType = "application/pdf"
                    document = TdApi.File().apply {
                        id = 9
                        size = 4096L
                        remote = TdApi.RemoteFile().apply { id = "rem_55" }
                    }
                }
            }
        }

        val domain = tdMsg.toDomainFile()
        assertThat(domain).isNotNull()
        assertThat(domain!!.virtualPathFromCaption).isEqualTo("Work/2026/Taxes")
    }

    @Test
    fun `TelegramPathTag formatMetadataCaption separates plaintext vs encrypted blinded metadata`() {
        val sha = "a".repeat(64)
        val plainCaption = TelegramPathTag.formatMetadataCaption(
            virtualPath = "/Photos/Trips/",
            plaintextSha256 = sha,
            isEncrypted = false,
        )
        assertThat(plainCaption).isEqualTo("tgdrive:path=Photos/Trips\ntgdrive:sha=$sha")
        assertThat(TelegramPathTag.parseVirtualPath(plainCaption)).isEqualTo("Photos/Trips")
        assertThat(TelegramPathTag.parseContentHash(plainCaption)).isEqualTo(sha)
        assertThat(TelegramPathTag.parseBlindedPathHash(plainCaption)).isEmpty()

        val encCaption = TelegramPathTag.formatMetadataCaption(
            virtualPath = "Photos/Secret",
            plaintextSha256 = sha,
            isEncrypted = true,
            blindedPathTag = "00112233445566778899aabbccddeeff",
            blindedShaTag = "ffeeddccbbaa99887766554433221100",
        )
        assertThat(encCaption).doesNotContain("Photos/Secret")
        assertThat(encCaption).doesNotContain(sha)
        assertThat(TelegramPathTag.parseVirtualPath(encCaption)).isEmpty()
        assertThat(TelegramPathTag.parseBlindedPathHash(encCaption)).isEqualTo("00112233445566778899aabbccddeeff")
        assertThat(TelegramPathTag.parseContentHash(encCaption)).isEqualTo("hmac:ffeeddccbbaa99887766554433221100")

        val tdEncMsg = TdApi.Message().apply {
            id = 88L
            chatId = 100L
            date = 1_700_000_000
            content = TdApi.MessageDocument().apply {
                this.caption = TdApi.FormattedText(encCaption, emptyArray())
                document = TdApi.Document().apply {
                    fileName = "secret.pdf.tgenc"
                    mimeType = "application/octet-stream"
                    document = TdApi.File().apply {
                        id = 12
                        size = 128L
                        remote = TdApi.RemoteFile().apply { id = "rem_88" }
                    }
                }
            }
        }
        val parsed = tdEncMsg.toDomainFile()!!
        assertThat(parsed.virtualPathFromCaption).isEmpty()
        assertThat(parsed.blindedPathHashFromCaption).isEqualTo("00112233445566778899aabbccddeeff")
        assertThat(parsed.contentHashFromCaption).isEqualTo("hmac:ffeeddccbbaa99887766554433221100")
    }

    @Test
    fun `findAllSystemChannelIds propagates CancellationException instead of swallowing`() = runTest {
        val client = makeClient(StandardTestDispatcher(testScheduler))
        client.rawSendOverride = { fn, onResult, onException ->
            when (fn) {
                is TdApi.LoadChats -> onResult(TdApi.Ok())
                is TdApi.GetChats -> onResult(TdApi.Chats().apply { chatIds = longArrayOf(1001L) })
                is TdApi.SearchChatsOnServer -> onResult(TdApi.Chats().apply { chatIds = longArrayOf() })
                is TdApi.GetChat -> onException(CancellationException("cancelled"))
                else -> onResult(TdApi.Ok())
            }
        }

        val thrown = try {
            client.findAllSystemChannelIds()
            null
        } catch (t: Throwable) {
            t
        }

        assertThat(thrown).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `registerUploadMetadata bounds cache at 256 and retains entry when upload fails before confirmation`() = runTest {
        val tmpCache = java.io.File.createTempFile("tdlib_cache", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = StandardTestDispatcher(testScheduler)
            override val default: CoroutineDispatcher = io
            override val main: CoroutineDispatcher = io
            override val unconfined: CoroutineDispatcher = io
        }
        val ctx = mockk<Context>(relaxed = true)
        io.mockk.every { ctx.cacheDir } returns tmpCache
        val client = TdLibTelegramClient(
            dispatchers = dispatchers,
            appContext = ctx,
            keystoreHelper = mockk<KeystoreHelper>(relaxed = true),
        )
        for (i in 1..270) {
            client.registerUploadMetadata("/tmp/file_$i.bin", caption = "cap_$i")
        }
        assertThat(client.pendingUploadMetaSize()).isAtMost(256)
        assertThat(client.peekUploadMetadataCaption("/tmp/file_270.bin")).isEqualTo("cap_270")

        val tmpFile = java.io.File.createTempFile("tdlib_meta_retry", ".bin").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }
        client.registerUploadMetadata(tmpFile.absolutePath, caption = "keep_me")
        client.rawSendOverride = { fn, onResult, onException ->
            when (fn) {
                is TdApi.GetChat -> onResult(TdApi.Chat().apply { id = 10L })
                is TdApi.SendMessage -> onException(IllegalStateException("network down"))
                else -> onResult(TdApi.Ok())
            }
        }

        val thrown = try {
            client.uploadFile(10L, tmpFile.absolutePath, tmpFile.name, "application/octet-stream") { _, _ -> }
            null
        } catch (t: Throwable) {
            t
        }

        assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
        assertThat(client.peekUploadMetadataCaption(tmpFile.absolutePath)).isEqualTo("keep_me")
        tmpFile.delete()
        tmpCache.deleteRecursively()
    }
}
