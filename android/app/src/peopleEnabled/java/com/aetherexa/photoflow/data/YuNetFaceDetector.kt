package com.aetherexa.photoflow.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.aetherexa.photoflow.core.DetectedFace
import com.aetherexa.photoflow.core.DetectionWindow
import com.aetherexa.photoflow.core.FacePoint
import com.aetherexa.photoflow.core.FaceRegion
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class YuNetFaceDetector(assets: AssetManager) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val input = FaceModelInput(MAX_SIDE)
    private val session = openFaceSession(environment, assets, "yunet.onnx")
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    // The model runs serially. Reconfigure the same allocation for rectangular windows.
    private val scratch = Bitmap.createBitmap(MAX_SIDE, MAX_SIDE, Bitmap.Config.ARGB_8888)

    fun detect(image: Bitmap, window: DetectionWindow): List<DetectedFace> {
        val scale = (MAX_SIDE.toFloat() / maxOf(window.width, window.height)).coerceAtMost(2f)
        val contentWidth = (window.width * scale).roundToInt().coerceAtLeast(1)
        val contentHeight = (window.height * scale).roundToInt().coerceAtLeast(1)
        val paddedWidth = (contentWidth + 31) / 32 * 32
        val paddedHeight = (contentHeight + 31) / 32 * 32
        scratch.reconfigure(paddedWidth, paddedHeight, Bitmap.Config.ARGB_8888)
        scratch.eraseColor(0)
        Canvas(scratch).drawBitmap(image,
            Rect(window.left, window.top, window.left + window.width, window.top + window.height),
            RectF(0f, 0f, contentWidth.toFloat(), contentHeight.toFloat()), paint)
        val dim = input.read(scratch, contentWidth, contentHeight) < DIM_IMAGE_MEAN
        val scaleX = contentWidth.toFloat() / window.width
        val scaleY = contentHeight.toFloat() / window.height
        // YuNet takes BGR values in [0, 255]. The 2026 model supports rectangular input.
        return input.tensor(environment, rgb = false, brighten = dim).use { tensor ->
            session.run(mapOf("input" to tensor)).use { outputs ->
                buildList {
                    for (stride in strides) {
                        val classes = (outputs.get("cls_$stride").get() as OnnxTensor).floatBuffer
                        val objects = (outputs.get("obj_$stride").get() as OnnxTensor).floatBuffer
                        val boxes = (outputs.get("bbox_$stride").get() as OnnxTensor).floatBuffer
                        val marks = (outputs.get("kps_$stride").get() as OnnxTensor).floatBuffer
                        val columns = paddedWidth / stride
                        val rows = paddedHeight / stride
                        for (index in 0 until rows * columns) {
                            val confidence = sqrt(classes.get(index).coerceIn(0f, 1f) *
                                objects.get(index).coerceIn(0f, 1f))
                            if (!(confidence >= MIN_CONFIDENCE)) continue
                            val col = index % columns
                            val row = index / columns
                            val boxOffset = index * 4
                            val centerX = (col + boxes.get(boxOffset)) * stride
                            val centerY = (row + boxes.get(boxOffset + 1)) * stride
                            if (!(centerX >= 0f && centerX < contentWidth &&
                                    centerY >= 0f && centerY < contentHeight)) continue
                            val boxWidth = exp(boxes.get(boxOffset + 2)) * stride
                            val boxHeight = exp(boxes.get(boxOffset + 3)) * stride
                            val left = (centerX - boxWidth / 2).coerceAtLeast(0f)
                            val top = (centerY - boxHeight / 2).coerceAtLeast(0f)
                            val right = (centerX + boxWidth / 2).coerceAtMost(contentWidth.toFloat())
                            val bottom = (centerY + boxHeight / 2).coerceAtMost(contentHeight.toFloat())
                            if (!((right - left) * (bottom - top) >= 0.68f * boxWidth * boxHeight)) continue
                            val size = minOf((right - left) / scaleX, (bottom - top) / scaleY)
                            if (size < MIN_FACE_PIXELS) continue
                            val landmarks = (0 until 5).map { point ->
                                val offset = index * 10 + 2 * point
                                val x = (col + marks.get(offset)) * stride
                                val y = (row + marks.get(offset + 1)) * stride
                                FacePoint((window.left + x / scaleX).toDouble(), (window.top + y / scaleY).toDouble())
                            }
                            if (landmarks.any { !it.x.isFinite() || !it.y.isFinite() ||
                                    it.x < window.left || it.x >= window.left + window.width ||
                                    it.y < window.top || it.y >= window.top + window.height }) continue
                            val firstEye = landmarks[0]
                            val secondEye = landmarks[1]
                            if (hypot(firstEye.x - secondEye.x, firstEye.y - secondEye.y) < 6.0) continue
                            add(DetectedFace(FaceRegion(
                                (window.left + left / scaleX) / image.width, (window.top + top / scaleY) / image.height,
                                (window.left + right / scaleX) / image.width, (window.top + bottom / scaleY) / image.height
                            ), landmarks, size, minOf(right - left, bottom - top), confidence))
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        try {
            session.close()
        } finally {
            scratch.recycle()
        }
    }

    private companion object {
        const val MAX_SIDE = 640
        const val MIN_CONFIDENCE = 0.74f
        const val MIN_FACE_PIXELS = 24f
        val strides = intArrayOf(8, 16, 32)
    }
}
