package com.aetherexa.photoflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleDetectionGeometryTest {
    @Test
    fun detailWindowsOverlapAndCoverTheFullPhoto() {
        val windows = PeopleDetectionGeometry.detailWindows(2048, 1440)
        assertEquals(4, windows.size)
        assertTrue(windows[0].left + windows[0].width > windows[1].left)
        assertTrue(windows[0].top + windows[0].height > windows[2].top)
        assertEquals(2048, windows.last().left + windows.last().width)
        assertEquals(1440, windows.last().top + windows.last().height)
    }

    @Test
    fun panoramaScansThreeRegionsAndSmallPhotoUsesTheFullImageOnly() {
        val panorama = PeopleDetectionGeometry.detailWindows(2560, 750)
        assertEquals(3, panorama.size)
        assertTrue(panorama.all { it.top == 0 && it.height == 750 })
        assertTrue(PeopleDetectionGeometry.detailWindows(640, 480).isEmpty())
    }

    @Test
    fun combinesDuplicateDetectionsWithoutLosingNeighborsInACrowd() {
        val people = (0 until 16).map { index ->
            val left = 0.05f * index
            DetectedFace(FaceRegion(left, 0.45f, left + 0.03f, 0.50f), emptyList(), 35f, 22f, 0.89f)
        }
        val closeUp = people.first().copy(modelPixelSize = 47f, confidence = 0.88f)
        val result = PeopleDetectionGeometry.deduplicate(people + closeUp)

        assertEquals(16, result.size)
        assertTrue(closeUp in result)
        assertTrue(result.containsAll(people.drop(1)))
    }
}
