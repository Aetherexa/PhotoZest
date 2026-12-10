package com.aetherexa.photoflow.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DecodeGateTest {
    @Test
    fun sameUriSharesOneCachedDecode() = runBlocking {
        val gate = DecodeGate()
        val cache = HashMap<String, Int>()
        var loads = 0
        val results = (1..32).map {
            async {
                gate.load("same-uri") {
                    cache["same-uri"] ?: run {
                        delay(5)
                        (++loads).also { cache["same-uri"] = it }
                    }
                }
            }
        }.awaitAll()
        assertEquals(1, loads)
        assertEquals(List(32) { 1 }, results)
    }

    @Test
    fun independentUrisNeverExceedDecodeBudget() = runBlocking {
        val gate = DecodeGate(2)
        var active = 0
        var peak = 0
        (1..24).map { i ->
            async {
                gate.load("uri-$i") {
                    active++
                    peak = maxOf(active, peak)
                    try { delay(5) } finally { active-- }
                }
            }
        }.awaitAll()
        assertEquals(2, peak)
        assertEquals(0, active)
    }

    @Test
    fun canceledOffscreenWaiterDoesNotDecode() = runBlocking {
        val gate = DecodeGate(1)
        val running = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = launch {
            gate.load("first") {
                running.complete(Unit)
                release.await()
            }
        }
        running.await()
        var loaded = false
        val offscreen = launch { gate.load("second") { loaded = true } }
        offscreen.cancelAndJoin()
        release.complete(Unit)
        first.join()
        assertFalse(loaded)
        assertEquals("ok", gate.load("third") { "ok" })
    }
}
