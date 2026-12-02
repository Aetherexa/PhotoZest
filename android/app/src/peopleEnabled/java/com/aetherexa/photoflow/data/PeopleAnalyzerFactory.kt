package com.aetherexa.photoflow.data

import android.content.ContentResolver
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import com.aetherexa.photoflow.core.FaceAlignment
import com.aetherexa.photoflow.core.FaceAlignment.INPUT_SIDE
import com.aetherexa.photoflow.core.FaceCandidate
import com.aetherexa.photoflow.core.FacePoint
import com.aetherexa.photoflow.core.FaceRegion
import com.aetherexa.photoflow.core.FaceTransform
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

internal fun openPeopleAnalyzer(resolver: ContentResolver, assets: AssetManager): PeopleAnalyzer =
    MlKitPeopleAnalyzer(resolver, assets)

private class MlKitPeopleAnalyzer(
    private val resolver: ContentResolver,
    private val assets: AssetManager
) : PeopleAnalyzer {
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setMinFaceSize(0.05f)
            .build()
    )
    private var model: SFaceModel? = null

    override suspend fun readFaces(uri: Uri): List<FaceCandidate>? {
        // Keep ownership of the bitmap across IO dispatch and cancellation.
        var decoded: Bitmap? = null
        try {
            try {
                withContext(Dispatchers.IO) {
                    decoded = BitmapLoader.decode(resolver, uri, maxSide = 1600).first
                }
            } catch (_: IOException) {
                return null
            } catch (_: SecurityException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            val image = checkNotNull(decoded)
            val faces = withContext(NonCancellable) {
                // ML Kit can still read the bitmap after the caller cancels its await.
                detector.process(InputImage.fromBitmap(image, 0)).await()
            }
            coroutineContext.ensureActive()
            val results = mutableListOf<FaceCandidate>()
            for (face in faces.sortedByDescending { it.boundingBox.width() * it.boundingBox.height() }) {
                coroutineContext.ensureActive()
                val transform = alignment(image, face) ?: continue
                val bounds = face.boundingBox
                val region = FaceRegion(
                    (bounds.left.toFloat() / image.width).coerceIn(0f, 1f),
                    (bounds.top.toFloat() / image.height).coerceIn(0f, 1f),
                    (bounds.right.toFloat() / image.width).coerceIn(0f, 1f),
                    (bounds.bottom.toFloat() / image.height).coerceIn(0f, 1f)
                )
                val sface = model ?: SFaceModel(assets).also { model = it }
                results.add(FaceCandidate(region, sface.embed(image, transform)))
                if (results.size == 12) break
            }
            return results
        } finally {
            decoded?.recycle()
        }
    }

    private fun alignment(image: Bitmap, face: Face): FaceTransform? {
        val bounds = face.boundingBox
        if (bounds.width() < 90 || bounds.height() < 90 ||
            abs(face.headEulerAngleY) > 26f || abs(face.headEulerAngleX) > 26f) return null
        val points = landmarks.map { type ->
            val point = face.getLandmark(type)?.position ?: return null
            if (point.x < 0 || point.x >= image.width || point.y < 0 || point.y >= image.height) return null
            FacePoint(point.x.toDouble(), point.y.toDouble())
        }
        return FaceAlignment.fit(points)
    }

    override fun close() {
        try {
            model?.close()
        } finally {
            detector.close()
        }
    }

    private companion object {
        // ML Kit names landmarks from the photographed person's perspective.
        val landmarks = listOf(
            FaceLandmark.RIGHT_EYE, FaceLandmark.LEFT_EYE, FaceLandmark.NOSE_BASE,
            FaceLandmark.MOUTH_RIGHT, FaceLandmark.MOUTH_LEFT
        )
    }
}

private class SFaceModel(assets: AssetManager) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
        val model = assets.open("sface-int8.onnx").use { it.readBytes() }
        environment.createSession(model, options)
    }
    private val shape = longArrayOf(1, 3, INPUT_SIDE.toLong(), INPUT_SIDE.toLong())
    private val pixels = IntArray(INPUT_SIDE * INPUT_SIDE)
    private val tensor = ByteBuffer.allocateDirect(pixels.size * 3 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    fun embed(image: Bitmap, fit: FaceTransform): FloatArray {
        val aligned = Bitmap.createBitmap(INPUT_SIDE, INPUT_SIDE, Bitmap.Config.ARGB_8888)
        try {
            val matrix = Matrix().apply {
                setValues(floatArrayOf(
                    fit.scaleCos, -fit.scaleSin, fit.translateX,
                    fit.scaleSin, fit.scaleCos, fit.translateY,
                    0f, 0f, 1f
                ))
            }
            Canvas(aligned).drawBitmap(image, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
            aligned.getPixels(pixels, 0, INPUT_SIDE, 0, 0, INPUT_SIDE, INPUT_SIDE)
        } finally {
            aligned.recycle()
        }
        // SFace takes planar RGB values in [0, 255] and normalizes them inside its graph.
        for (index in pixels.indices) {
            val pixel = pixels[index]
            tensor.put(index, ((pixel ushr 16) and 255).toFloat())
            tensor.put(index + pixels.size, ((pixel ushr 8) and 255).toFloat())
            tensor.put(index + 2 * pixels.size, (pixel and 255).toFloat())
        }
        return OnnxTensor.createTensor(environment, tensor, shape).use { input ->
            session.run(mapOf("data" to input)).use { output ->
                (output[0].value as Array<*>).single() as FloatArray
            }
        }
    }

    override fun close() = session.close()
}
