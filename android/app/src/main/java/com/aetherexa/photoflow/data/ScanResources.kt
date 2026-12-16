package com.aetherexa.photoflow.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Retain ownership even if cancellation arrives while a blocking provider is opening a resource. */
internal suspend fun <R : Any, T> withIoResource(
    open: () -> R, release: (R) -> Unit, consume: suspend (R) -> T
): T {
    var owned: R? = null
    try {
        withContext(Dispatchers.IO) {
            coroutineContext.ensureActive()
            owned = open()
        }
        return consume(checkNotNull(owned))
    } finally {
        owned?.let(release)
    }
}

/** Do not release an input buffer while a native task still reads it. */
internal suspend fun <T> finishNativeRead(work: suspend () -> T): T {
    coroutineContext.ensureActive()
    val result = withContext(NonCancellable) { work() }
    coroutineContext.ensureActive()
    return result
}

/** Keep the manual import and library index from loading competing native model sessions. */
internal object VisionWorkGate {
    private val lock = kotlinx.coroutines.sync.Mutex()
    suspend fun <T> run(block: suspend () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }
}
