package com.aetherexa.photoflow.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Coalesce identical thumbnail requests without spawning unbounded work for offscreen tiles. */
internal class DecodeGate(parallelism: Int = 2) {
    private val permits = Semaphore(parallelism)
    private val keys = Array(64) { Mutex() }

    suspend fun <T> load(key: String, block: suspend () -> T): T =
        keys[(key.hashCode() and Int.MAX_VALUE) % keys.size].withLock {
            permits.withPermit { block() }
        }
}
