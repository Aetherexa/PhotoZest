package com.aetherexa.photoflow.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt

internal const val DIM_IMAGE_MEAN = 68f

internal fun openFaceSession(
    environment: OrtEnvironment, assets: AssetManager, assetName: String
): OrtSession = OrtSession.SessionOptions().use { options ->
    options.setIntraOpNumThreads(2)
    options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
    val model = assets.open(assetName).use { it.readBytes() }
    environment.createSession(model, options)
}

/** Reuse the pixel and tensor storage for the windows of one photo scan. */
internal class FaceModelInput(maximumSide: Int) {
    private val pixels = IntArray(maximumSide * maximumSide)
    private val buffer = ByteBuffer.allocateDirect(pixels.size * 3 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var width = 0
    private var height = 0

    fun read(bitmap: Bitmap, contentWidth: Int = bitmap.width, contentHeight: Int = bitmap.height): Float {
        width = bitmap.width
        height = bitmap.height
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val stepX = (contentWidth / 20).coerceAtLeast(1)
        val stepY = (contentHeight / 20).coerceAtLeast(1)
        var sum = 0
        var count = 0
        for (y in 0 until contentHeight step stepY) {
            for (x in 0 until contentWidth step stepX) {
                val pixel = pixels[y * width + x]
                sum += (pixel ushr 16 and 255) + (pixel ushr 8 and 255) + (pixel and 255)
                count++
            }
        }
        return sum.toFloat() / (3 * count)
    }

    fun tensor(
        environment: OrtEnvironment, rgb: Boolean, mirror: Boolean = false, brighten: Boolean = false
    ): OnnxTensor {
        val planeSize = width * height
        val colors = if (brighten) shadowLift else originalColor
        buffer.clear()
        buffer.limit(planeSize * 3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sourceX = if (mirror) width - 1 - x else x
                val pixel = pixels[y * width + sourceX]
                val destination = y * width + x
                val red = colors[pixel ushr 16 and 255]
                val green = colors[pixel ushr 8 and 255]
                val blue = colors[pixel and 255]
                buffer.put(destination, if (rgb) red else blue)
                buffer.put(destination + planeSize, green)
                buffer.put(destination + 2 * planeSize, if (rgb) blue else red)
            }
        }
        return OnnxTensor.createTensor(environment, buffer, longArrayOf(1, 3, height.toLong(), width.toLong()))
    }

    private companion object {
        val originalColor = FloatArray(256) { it.toFloat() }
        val shadowLift = FloatArray(256) { (255.0 * (it / 255.0).pow(0.72)).roundToInt().toFloat() }
    }
}
