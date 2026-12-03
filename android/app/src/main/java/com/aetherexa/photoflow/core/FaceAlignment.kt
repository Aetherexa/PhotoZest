package com.aetherexa.photoflow.core

internal data class FacePoint(val x: Double, val y: Double)

/** Rotation, uniform scale and translation from image pixels to the SFace input. */
internal data class FaceTransform(
    val scaleCos: Float,
    val scaleSin: Float,
    val translateX: Float,
    val translateY: Float
)

internal object FaceAlignment {
    const val INPUT_SIDE = 112

    // Order in image coordinates: left eye, right eye, nose, left mouth, right mouth.
    private val template = listOf(
        FacePoint(38.2946, 51.6963), FacePoint(73.5318, 51.5014),
        FacePoint(56.0252, 71.7366), FacePoint(41.5493, 92.3655), FacePoint(70.7299, 92.2041)
    )
    private val targetX = template.map { it.x }.average()
    private val targetY = template.map { it.y }.average()

    fun fit(source: List<FacePoint>): FaceTransform? {
        if (source.size != template.size || source.any { !it.x.isFinite() || !it.y.isFinite() }) return null
        val sourceX = source.map { it.x }.average()
        val sourceY = source.map { it.y }.average()
        var spread = 0.0
        var dot = 0.0
        var cross = 0.0
        for (index in source.indices) {
            val x = source[index].x - sourceX
            val y = source[index].y - sourceY
            val dx = template[index].x - targetX
            val dy = template[index].y - targetY
            spread += x * x + y * y
            dot += x * dx + y * dy
            cross += x * dy - y * dx
        }
        if (spread < 1.0) return null
        val a = dot / spread
        val b = cross / spread
        if (a * a + b * b < 1e-6) return null
        return FaceTransform(
            a.toFloat(), b.toFloat(),
            (targetX - a * sourceX + b * sourceY).toFloat(),
            (targetY - b * sourceX - a * sourceY).toFloat()
        )
    }
}
