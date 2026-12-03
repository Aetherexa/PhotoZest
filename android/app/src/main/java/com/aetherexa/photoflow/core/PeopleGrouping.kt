package com.aetherexa.photoflow.core

import kotlin.math.sqrt

/** Face rectangle relative to the orientation-corrected photo. */
internal data class FaceRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)

internal data class FaceCandidate(val region: FaceRegion, val embedding: FloatArray)

internal data class PersonGroup(
    val id: Int,
    val photos: Map<String, FaceRegion>,
    val name: String = ""
) {
    val label get() = name.ifBlank { "Person $id" }
}

internal enum class PeopleMatchMode { ALL, ANY }

internal fun matchingPeoplePhotoIds(
    groups: List<PersonGroup>,
    selectedIds: Set<Int>,
    mode: PeopleMatchMode
): Set<String> {
    if (selectedIds.isEmpty()) return emptySet()
    val memberships = groups.filter { it.id in selectedIds }.map { it.photos.keys }
    // A removed group must never silently broaden a selection.
    if (memberships.size != selectedIds.size) return emptySet()
    return when (mode) {
        PeopleMatchMode.ALL -> memberships.reduce { common, photos -> common intersect photos }
        PeopleMatchMode.ANY -> buildSet { memberships.forEach { addAll(it) } }
    }
}

/** Accumulates face embeddings during a single scan and emits only group membership. */
internal class PeopleGrouper {
    private class Cluster {
        val photos = linkedMapOf<String, FaceRegion>()
        val embeddings = mutableListOf<FloatArray>()
    }

    private val clusters = mutableListOf<Cluster>()

    fun addPhoto(photoId: String, faces: List<FaceCandidate>) {
        for (face in faces) {
            val vector = normalize(face.embedding) ?: continue
            var best: Cluster? = null
            var bestScore = MIN_SIMILARITY - MIN_LEAD
            var runnerUp = bestScore
            for (cluster in clusters) {
                val score = similarityToGroup(vector, cluster)
                if (score > bestScore) {
                    runnerUp = bestScore
                    bestScore = score
                    best = cluster
                } else if (score > runnerUp) {
                    runnerUp = score
                }
            }
            val match = best?.takeIf {
                bestScore >= MIN_SIMILARITY && bestScore - runnerUp >= MIN_LEAD &&
                    photoId !in it.photos
            }
            val cluster = match ?: Cluster().also(clusters::add)
            cluster.photos[photoId] = face.region
            cluster.embeddings.add(vector)
        }
    }

    fun groups(): List<PersonGroup> = clusters
        .sortedByDescending { it.photos.size }
        .mapIndexed { index, cluster -> PersonGroup(index + 1, cluster.photos.toMap()) }

    // Require a match against every member to prevent an intermediate face from bridging identities.
    private fun similarityToGroup(vector: FloatArray, cluster: Cluster): Float {
        var lowest = 1f
        for (member in cluster.embeddings) {
            var score = 0f
            for (index in vector.indices) score += vector[index] * member[index]
            lowest = minOf(lowest, score)
            if (lowest < MIN_SIMILARITY - MIN_LEAD) break
        }
        return lowest
    }

    private fun normalize(embedding: FloatArray): FloatArray? {
        if (embedding.size != EMBEDDING_SIZE) return null
        val length = sqrt(embedding.sumOf { it.toDouble() * it })
        if (!length.isFinite() || length <= 0) return null
        return FloatArray(embedding.size) { (embedding[it] / length).toFloat() }
    }

    private companion object {
        const val EMBEDDING_SIZE = 128
        const val MIN_SIMILARITY = 0.45f
        const val MIN_LEAD = 0.05f
    }
}
