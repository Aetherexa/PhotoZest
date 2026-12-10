package com.aetherexa.photoflow.core

import org.junit.Assert.*
import org.junit.Test

class FaceCacheCodecTest {
    private val region = FaceRegion(.2f, .1f, .6f, .7f)
    private val vector = FloatArray(128) { (it - 37) / 128f }

    @Test fun cachedFacesRoundTripWithoutChangingRegionsOrEmbeddings() {
        val original = FaceCandidate(region, vector, .81f)
        val restored = FaceCacheCodec.decode(FaceCacheCodec.encode(listOf(original)))!!.single()
        assertEquals(original.region, restored.region)
        assertEquals(original.quality, restored.quality, 0f)
        assertArrayEquals(original.embedding, restored.embedding, 0f)
    }

    @Test fun cachedNoFaceIsDifferentFromCorruptOrMissingCache() {
        assertEquals(emptyList<FaceCandidate>(), FaceCacheCodec.decode(FaceCacheCodec.encode(emptyList())))
        assertNull(FaceCacheCodec.decode(byteArrayOf(1, 2)))
        val invalid = FaceCacheCodec.encode(listOf(FaceCandidate(region, vector))).copyOf(8)
        assertNull(FaceCacheCodec.decode(invalid))
    }

    @Test fun invalidVectorsAndOversizedBatchesAreBounded() {
        val good = FaceCandidate(region, vector)
        val bad = FaceCandidate(region, FloatArray(128) { Float.NaN })
        val faces = FaceCacheCodec.decode(FaceCacheCodec.encode(listOf(bad) + List(100) { good }))
        assertEquals(48, faces?.size)
        val data = FaceCacheCodec.encode(listOf(good))
        data[0] = 99
        assertNull(FaceCacheCodec.decode(data))
    }
}
