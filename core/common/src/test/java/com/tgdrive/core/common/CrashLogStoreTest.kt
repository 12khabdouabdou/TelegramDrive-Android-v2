package com.tgdrive.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CrashLogStoreTest {

    @Test
    fun `non fatal errors do not overwrite fatal crash trace`(@TempDir dir: File) {
        CrashLogStore.saveToDir(dir, "main", IllegalStateException("fatal oom"))
        CrashLogStore.recordNonFatalToDir(dir, "tdlib_timeout", RuntimeException("transient timeout"))

        val fatal = CrashLogStore.readFatalFromDir(dir)
        val nonFatal = CrashLogStore.readNonFatalFromDir(dir)
        val combined = CrashLogStore.readFromDir(dir)

        assertThat(fatal).contains("fatal oom")
        assertThat(fatal).doesNotContain("transient timeout")
        assertThat(nonFatal).contains("transient timeout")
        assertThat(combined).contains("=== FATAL CRASH ===")
        assertThat(combined).contains("fatal oom")
        assertThat(combined).contains("=== LAST NON-FATAL ===")
        assertThat(combined).contains("transient timeout")
    }

    @Test
    fun `clearDir removes both fatal and non fatal logs`(@TempDir dir: File) {
        CrashLogStore.saveToDir(dir, "worker", IllegalArgumentException("crash"))
        CrashLogStore.recordNonFatalToDir(dir, "sync", IllegalStateException("warn"))

        CrashLogStore.clearDir(dir)

        assertThat(CrashLogStore.readFatalFromDir(dir)).isNull()
        assertThat(CrashLogStore.readNonFatalFromDir(dir)).isNull()
        assertThat(CrashLogStore.readFromDir(dir)).isNull()
    }
}
