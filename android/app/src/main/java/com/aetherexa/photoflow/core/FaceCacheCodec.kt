package com.aetherexa.photoflow.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A small, versioned local-only binary embedding cache. Reject malformed/stale data. */
internal object FaceCacheCodec {
    private const val SCHEMA = 1
    private const val FLOATS = 5 + 128
    private const val MAX_FACES = 48

    fun encode(faces: List<FaceCandidate>): ByteArray {
        val valid = faces.filter(::valid).take(MAX_FACES)
        val buffer = ByteBuffer.allocate(8 + valid.size * FLOATS * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(SCHEMA).putInt(valid.size)
        valid.forEach { face ->
            buffer.putFloat(face.region.left).putFloat(face.region.top)
                .putFloat(face.region.right).putFloat(face.region.bottom).putFloat(face.quality)
            face.embedding.forEach { buffer.putFloat(it) }
        }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): List<FaceCandidate>? {
        if (bytes.size < 8) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.int != SCHEMA) return null
        val size = buffer.int
        if (size !in 0..MAX_FACES || bytes.size != 8 + size * FLOATS * 4) return null
        val faces = List(size) {
            val region = FaceRegion(buffer.float, buffer.float, buffer.float, buffer.float)
            val quality = buffer.float
            FaceCandidate(region, FloatArray(128) { buffer.float }, quality)
        }
        return faces.takeIf { it.all(::valid) }
    }

    private fun valid(face: FaceCandidate): Boolean {
        val r = face.region
        return r.left in 0f..1f && r.top in 0f..1f && r.right in 0f..1f && r.bottom in 0f..1f &&
            r.right > r.left && r.bottom > r.top && face.quality.isFinite() &&
            face.embedding.size == 128 && face.embedding.all { it.isFinite() } &&
            face.embedding.any { it != 0f }
    }
}
