package com.aetherexa.photoflow.core

/** Publish the first and last result promptly, with bounded batches in between. */
internal class ScanCadence(private val total: Int, private val intervalMs: Long = 400L) {
    private var lastCompleted = 0
    private var lastTimeMs = 0L

    fun shouldPublish(completed: Int, nowMs: Long): Boolean {
        if (completed <= lastCompleted) return false
        if (lastCompleted != 0 && completed != total &&
            completed - lastCompleted < 8 && nowMs - lastTimeMs < intervalMs) return false
        lastCompleted = completed
        lastTimeMs = nowMs
        return true
    }
}

internal object ScanMemoryPolicy {
    /** The parallel model lifetimes of inline recognition require a larger heap budget. */
    fun shareDecode(peopleEnabled: Boolean, lowRam: Boolean, heapMiB: Int): Boolean =
        peopleEnabled && !lowRam && heapMiB >= 192
}
