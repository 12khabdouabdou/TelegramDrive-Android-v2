package com.tgdrive.core.common

import java.util.concurrent.atomic.AtomicLong

/**
 * One-shot snackbar payload with a monotonic [id] so identical consecutive
 * messages still trigger Compose `LaunchedEffect(event?.id)`.
 */
data class SnackbarEvent(
    val message: String,
    val id: Long = nextId.incrementAndGet(),
) {
    companion object {
        private val nextId = AtomicLong(0L)
    }
}
