package com.aetherexa.photoflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanCadenceTest {
    @Test
    fun firstAndFinalPhotoArePublishedEvenInFastImports() {
        val cadence = ScanCadence(10)
        assertTrue(cadence.shouldPublish(1, 0))
        assertFalse(cadence.shouldPublish(2, 1))
        assertTrue(cadence.shouldPublish(9, 8))
        assertFalse(cadence.shouldPublish(9, 9))
        assertTrue(cadence.shouldPublish(10, 10))
    }

    @Test
    fun slowImportsReportProgressWithoutWaitingForEightPhotos() {
        val cadence = ScanCadence(99, intervalMs = 400)
        assertTrue(cadence.shouldPublish(1, 100))
        assertFalse(cadence.shouldPublish(2, 499))
        assertTrue(cadence.shouldPublish(2, 500))
    }

    @Test
    fun fastNineHundredPhotoImportPublishesBoundedBatches() {
        val cadence = ScanCadence(900)
        val updates = (1..900).filter { cadence.shouldPublish(it, it.toLong()) }
        assertEquals(1, updates.first())
        assertEquals(900, updates.last())
        assertEquals(114, updates.size)
        assertTrue(updates.zipWithNext().all { (a, b) -> b - a <= 8 })
    }

    @Test
    fun constrainedHeapsRetainTheSeparateFacePass() {
        assertFalse(ScanMemoryPolicy.shareDecode(false, false, 512))
        assertFalse(ScanMemoryPolicy.shareDecode(true, true, 256))
        assertFalse(ScanMemoryPolicy.shareDecode(true, false, 128))
        assertTrue(ScanMemoryPolicy.shareDecode(true, false, 192))
    }
}
