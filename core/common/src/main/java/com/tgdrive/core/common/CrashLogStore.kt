package com.tgdrive.core.common

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant

/**
 * Lightweight store for fatal uncaught crash stacktraces and the most recent
 * non-fatal error diagnostic so transient non-fatal warnings never overwrite
 * a real crash log before users inspect or copy details from Settings -> About.
 */
object CrashLogStore {
    private const val FATAL_FILE_NAME = "last_crash.txt"
    private const val NON_FATAL_FILE_NAME = "last_non_fatal.txt"
    private const val MAX_CHARS = 16 * 1024

    fun save(context: Context, thread: Thread, throwable: Throwable) {
        saveToDir(context.filesDir, thread.name, throwable)
    }

    fun recordNonFatal(context: Context, tag: String, throwable: Throwable) {
        recordNonFatalToDir(context.filesDir, tag, throwable)
    }

    fun readFatal(context: Context): String? = readFatalFromDir(context.filesDir)

    fun readNonFatal(context: Context): String? = readNonFatalFromDir(context.filesDir)

    fun read(context: Context): String? = readFromDir(context.filesDir)

    fun clearFatal(context: Context) {
        runCatching { File(context.filesDir, FATAL_FILE_NAME).delete() }
    }

    fun clearNonFatal(context: Context) {
        runCatching { File(context.filesDir, NON_FATAL_FILE_NAME).delete() }
    }

    fun clear(context: Context) {
        clearDir(context.filesDir)
    }

    internal fun saveToDir(dir: File, threadName: String, throwable: Throwable) {
        try {
            val sw = StringWriter()
            PrintWriter(sw).use { pw ->
                pw.println("Timestamp: ${Instant.now()}")
                pw.println("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
                pw.println("Thread: $threadName")
                pw.println()
                throwable.printStackTrace(pw)
            }
            dir.mkdirs()
            File(dir, FATAL_FILE_NAME).writeText(sw.toString().take(MAX_CHARS))
        } catch (_: Throwable) {
            // Best-effort diagnostic logging only; never mask the original exception.
        }
    }

    internal fun recordNonFatalToDir(dir: File, tag: String, throwable: Throwable) {
        try {
            val sw = StringWriter()
            PrintWriter(sw).use { pw ->
                pw.println("Timestamp: ${Instant.now()}")
                pw.println("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
                pw.println("NonFatal: $tag")
                pw.println()
                throwable.printStackTrace(pw)
            }
            dir.mkdirs()
            File(dir, NON_FATAL_FILE_NAME).writeText(sw.toString().take(MAX_CHARS))
        } catch (_: Throwable) {
            // Best-effort diagnostic logging only; never mask the original exception.
        }
    }

    internal fun readFatalFromDir(dir: File): String? = readNonEmpty(File(dir, FATAL_FILE_NAME))

    internal fun readNonFatalFromDir(dir: File): String? = readNonEmpty(File(dir, NON_FATAL_FILE_NAME))

    internal fun readFromDir(dir: File): String? {
        val fatal = readFatalFromDir(dir)
        val nonFatal = readNonFatalFromDir(dir)
        return when {
            fatal != null && nonFatal != null ->
                "=== FATAL CRASH ===\n$fatal\n\n=== LAST NON-FATAL ===\n$nonFatal"
            fatal != null -> fatal
            else -> nonFatal
        }
    }

    internal fun clearDir(dir: File) {
        runCatching { File(dir, FATAL_FILE_NAME).delete() }
        runCatching { File(dir, NON_FATAL_FILE_NAME).delete() }
    }

    private fun readNonEmpty(file: File): String? =
        try {
            if (file.isFile && file.length() > 0L) file.readText() else null
        } catch (_: Throwable) {
            null
        }
}
