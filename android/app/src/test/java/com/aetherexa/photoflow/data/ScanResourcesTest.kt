package com.aetherexa.photoflow.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ScanResourcesTest {
    @Test fun cancellationDuringDecodeReleasesTheAllocatedResource() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        val closes = AtomicInteger()
        var consumed = false
        val job = launch {
            withIoResource(
                open = {
                    started.complete(Unit)
                    check(unblock.await(5, TimeUnit.SECONDS))
                    "resource"
                },
                release = { closes.incrementAndGet() }
            ) { consumed = true }
        }
        started.await()
        job.cancel()
        unblock.countDown()
        job.join()
        assertEquals(1, closes.get())
        assertFalse(consumed)
    }

    @Test fun nativeReadCompletesBeforeCancellationReleasesItsBuffer() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        var nativeFinished = false
        var released = false
        var returned = false
        val job = launch {
            try {
                finishNativeRead {
                    started.complete(Unit)
                    complete.await()
                    nativeFinished = true
                }
                returned = true
            } finally {
                assertTrue(nativeFinished)
                released = true
            }
        }
        started.await()
        job.cancel()
        delay(10)
        assertFalse(released)
        complete.complete(Unit)
        job.join()
        assertTrue(released)
        assertFalse(returned)
    }

    @Test fun failureInConsumerStillReleasesResourceOnce() = runBlocking {
        var released = 0
        val failure = runCatching {
            withIoResource(open = { "bitmap" }, release = { released++ }) {
                throw IllegalArgumentException("corrupt")
            }
        }
        assertTrue(failure.isFailure)
        assertEquals(1, released)
    }
}
