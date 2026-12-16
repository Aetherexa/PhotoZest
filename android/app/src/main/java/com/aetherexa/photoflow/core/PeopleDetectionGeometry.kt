package com.aetherexa.photoflow.core

import kotlin.math.roundToInt

internal data class DetectionWindow(val left: Int, val top: Int, val width: Int, val height: Int)

internal data class DetectedFace(
    val region: FaceRegion,
    val landmarks: List<FacePoint>,
    val pixelSize: Float,
    val modelPixelSize: Float,
    val confidence: Float
)

internal object PeopleDetectionGeometry {
    /** Overlapping windows keep faces near tile boundaries visible in another window. */
    fun detailWindows(width: Int, height: Int): List<DetectionWindow> {
        val columns = tileCount(width, height)
        val rows = tileCount(height, width)
        if (columns == 1 && rows == 1) return emptyList()
        val tileWidth = tileLength(width, columns)
        val tileHeight = tileLength(height, rows)
        return buildList {
            for (row in 0 until rows) {
                for (column in 0 until columns) {
                    add(DetectionWindow(
                        tileOffset(width, tileWidth, column, columns),
                        tileOffset(height, tileHeight, row, rows),
                        tileWidth,
                        tileHeight
                    ))
                }
            }
        }
    }

    fun deduplicate(faces: List<DetectedFace>): List<DetectedFace> {
        val kept = mutableListOf<DetectedFace>()
        for (face in faces.sortedByDescending {
            it.confidence + 0.08f * (it.modelPixelSize / 56f).coerceAtMost(1f)
        }) {
            if (kept.none { overlap(it.region, face.region) >= 0.37f }) kept.add(face)
        }
        return kept
    }

    private fun tileCount(length: Int, other: Int) = when {
        length < 960 -> 1
        length > 2 * other -> 3
        else -> 2
    }

    private fun tileLength(length: Int, count: Int) =
        if (count == 1) length else (length / (1f + 0.67f * (count - 1))).roundToInt()

    private fun tileOffset(length: Int, tile: Int, index: Int, count: Int) =
        if (count == 1) 0 else ((length - tile) * index.toFloat() / (count - 1)).roundToInt()

    private fun overlap(first: FaceRegion, second: FaceRegion): Float {
        val width = (minOf(first.right, second.right) - maxOf(first.left, second.left)).coerceAtLeast(0f)
        val height = (minOf(first.bottom, second.bottom) - maxOf(first.top, second.top)).coerceAtLeast(0f)
        val intersection = width * height
        val union = area(first) + area(second) - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private fun area(box: FaceRegion) = (box.right - box.left) * (box.bottom - box.top)
}
