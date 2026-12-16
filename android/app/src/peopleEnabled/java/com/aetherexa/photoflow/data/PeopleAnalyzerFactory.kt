package com.aetherexa.photoflow.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import android.content.ContentResolver
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import com.aetherexa.photoflow.core.DetectionWindow
import com.aetherexa.photoflow.core.FaceAlignment
import com.aetherexa.photoflow.core.FaceAlignment.INPUT_SIDE
import com.aetherexa.photoflow.core.FaceCandidate
import com.aetherexa.photoflow.core.FaceTransform
import com.aetherexa.photoflow.core.PeopleDetectionGeometry
import com.aetherexa.photoflow.core.normalizeFaceEmbedding
import kotlinx.coroutines.ensureActive
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal fun openPeopleAnalyzer(resolver: ContentResolver, assets: AssetManager): PeopleAnalyzer =
    OnDevicePeopleAnalyzer(resolver, assets)

private class OnDevicePeopleAnalyzer(
    private val resolver: ContentResolver,
    private val assets: AssetManager
) : PeopleAnalyzer {
    private val detector = YuNetFaceDetector(assets)
    private var recognizer: SFaceModel? = null

    override suspend fun readFaces(uri: Uri): List<FaceCandidate>? {
        var opened = false
        return try {
            BitmapLoader.withDecoded(resolver, uri, PEOPLE_IMAGE_SIDE) { image, _, _ ->
                opened = true
                readFaces(image)
            }
        } catch (error: IOException) {
            if (opened) throw error else null
        } catch (error: SecurityException) {
            if (opened) throw error else null
        } catch (error: IllegalArgumentException) {
            if (opened) throw error else null
        }
    }

    override suspend fun readFaces(image: Bitmap): List<FaceCandidate> {
        coroutineContext.ensureActive()
        val detections = detector.detect(image, DetectionWindow(0, 0, image.width, image.height)).toMutableList()
        for (window in PeopleDetectionGeometry.detailWindows(image.width, image.height)) {
            coroutineContext.ensureActive()
            detections.addAll(detector.detect(image, window))
        }
        val results = mutableListOf<FaceCandidate>()
        for (face in PeopleDetectionGeometry.deduplicate(detections)) {
            coroutineContext.ensureActive()
            val fit = FaceAlignment.fit(face.landmarks) ?: continue
            val model = recognizer ?: SFaceModel(assets).also { recognizer = it }
            val feature = model.embed(image, fit) ?: continue
            val resolution = (face.pixelSize / 100f).coerceAtMost(1f)
            val light = (feature.brightness / 80f).coerceAtMost(1f)
            val quality = 0.62f * resolution + 0.23f * face.confidence + 0.15f * light
            results.add(FaceCandidate(face.region, feature.vector, quality))
            if (results.size == MAX_FACES_PER_PHOTO) break
        }
        return results
    }

    override fun close() {
        try {
            recognizer?.close()
        } finally {
            detector.close()
        }
    }

    private companion object {
        const val MAX_FACES_PER_PHOTO = 48
    }
}

private data class FaceEmbedding(val vector: FloatArray, val brightness: Float)

private class SFaceModel(assets: AssetManager) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val input = FaceModelInput(INPUT_SIDE)
    private val session = openFaceSession(environment, assets, "sface-block.onnx")
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val aligned = Bitmap.createBitmap(INPUT_SIDE, INPUT_SIDE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(aligned)
    private val matrix = Matrix()
    private val matrixValues = FloatArray(9)

    fun embed(image: Bitmap, fit: FaceTransform): FaceEmbedding? {
        aligned.eraseColor(0)
        matrixValues[0] = fit.scaleCos
        matrixValues[1] = -fit.scaleSin
        matrixValues[2] = fit.translateX
        matrixValues[3] = fit.scaleSin
        matrixValues[4] = fit.scaleCos
        matrixValues[5] = fit.translateY
        matrixValues[8] = 1f
        matrix.setValues(matrixValues)
        canvas.drawBitmap(image, matrix, paint)
        val brightness = input.read(aligned)
        // SFace expects RGB in [0, 255]. Reserve a second pass for dim faces.
        val normal = normalizeFaceEmbedding(infer(mirror = false, brighten = false)) ?: return null
        if (brightness < DIM_IMAGE_MEAN) {
            val mirrored = normalizeFaceEmbedding(infer(mirror = true, brighten = true))
            if (mirrored != null) {
                for (index in normal.indices) normal[index] += mirrored[index]
            }
        }
        return FaceEmbedding(normal, brightness)
    }

    private fun infer(mirror: Boolean, brighten: Boolean): FloatArray =
        input.tensor(environment, rgb = true, mirror = mirror, brighten = brighten).use { tensor ->
            session.run(mapOf("data" to tensor)).use { output ->
                val values = (output.get("fc1").get() as OnnxTensor).floatBuffer
                FloatArray(values.remaining()).also { values.get(it) }
            }
        }

    override fun close() {
        try {
            session.close()
        } finally {
            aligned.recycle()
        }
    }
}
