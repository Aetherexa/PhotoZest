package com.aetherexa.photoflow.core

import kotlin.math.sqrt

/** Face rectangle relative to the orientation-corrected photo. */
internal data class FaceRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)

internal data class FaceCandidate(val region: FaceRegion, val embedding: FloatArray, val quality: Float = 1f)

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
    private data class Sample(val region: FaceRegion, val vector: FloatArray, val quality: Float)
    private data class Proposal(val sample: Sample, val cluster: Cluster?, val similarity: Float)

    private class Cluster {
        val photos = linkedMapOf<String, FaceRegion>()
        val anchors = mutableListOf<Sample>()
    }

    private data class PhotoSamples(val samples: List<Sample>, val averageQuality: Double)
    private val samplesByPhoto = LinkedHashMap<String, PhotoSamples>()

    fun addPhoto(photoId: String, faces: List<FaceCandidate>) {
        val examples = faces.mapNotNull { face ->
            val vector = normalizeFaceEmbedding(face.embedding)
            if (vector == null || !face.quality.isFinite()) null
            else Sample(face.region, vector, face.quality.coerceIn(0f, 1f))
        }
        if (examples.isNotEmpty()) {
            samplesByPhoto[photoId] = PhotoSamples(
                examples, examples.sumOf { it.quality.toDouble() } / examples.size
            )
        }
    }

    fun groups(checkActive: () -> Unit = {}): List<PersonGroup> {
        val clusters = mutableListOf<Cluster>()
        // Establish identities from clearer photos before attaching distant or dim faces.
        val ordered = samplesByPhoto.entries.sortedWith(
            compareByDescending<Map.Entry<String, PhotoSamples>> { it.value.averageQuality }
                .thenByDescending { it.value.samples.size }.thenBy { it.key }
        )
        for ((photoId, photo) in ordered) {
            checkActive()
            // Evaluate a photo together so two of its faces cannot claim the same person group.
            val proposals = photo.samples.sortedByDescending { it.quality }.map { sample ->
                checkActive()
                bestMatch(sample, clusters, checkActive)
            }
            val contenders = proposals.filter { it.cluster != null }.groupBy { it.cluster }
            for (proposal in proposals) {
                val assigned = proposal.cluster?.takeIf { group ->
                    contenders.getValue(group).none {
                        it !== proposal && proposal.similarity - it.similarity < MIN_LEAD
                    }
                }
                val group = assigned ?: Cluster().also(clusters::add)
                group.photos[photoId] = proposal.sample.region
                rememberAnchor(group, proposal.sample, proposal.similarity)
            }
        }
        return clusters.sortedByDescending { it.photos.size }
            .mapIndexed { index, cluster -> PersonGroup(index + 1, cluster.photos.toMap()) }
    }

    private fun bestMatch(sample: Sample, clusters: List<Cluster>, checkActive: () -> Unit): Proposal {
        var best: Cluster? = null
        var bestScore = -1f
        var runnerUp = -1f
        var eligible = false
        for ((index, cluster) in clusters.withIndex()) {
            // Check within very large identity sets, not just between whole photos.
            if (index and 63 == 0) checkActive()
            var strongest = -1f
            var second = -1f
            var weakest = 1f
            for (anchor in cluster.anchors) {
                val score = cosine(sample.vector, anchor.vector)
                if (score > strongest) {
                    second = strongest
                    strongest = score
                } else if (score > second) {
                    second = score
                }
                weakest = minOf(weakest, score)
            }
            val multiple = cluster.anchors.size > 1
            val ranking = if (multiple) 0.85f * strongest + 0.15f * second else strongest
            if (ranking > bestScore) {
                runnerUp = bestScore
                bestScore = ranking
                best = cluster
                eligible = strongest >= 0.45f && weakest >= 0.29f ||
                    multiple && strongest >= 0.42f && second >= 0.38f && weakest >= 0.23f
            } else if (ranking > runnerUp) {
                runnerUp = ranking
            }
        }
        return Proposal(sample, best.takeIf { eligible && bestScore - runnerUp >= MIN_LEAD }, bestScore)
    }

    private fun rememberAnchor(cluster: Cluster, sample: Sample, similarity: Float) {
        val anchors = cluster.anchors
        if (anchors.isEmpty()) {
            anchors.add(sample)
            return
        }
        // Dim and distant faces can join a group without becoming its reference photos.
        if (similarity < 0.50f || sample.quality < anchors.first().quality - 0.18f ||
            anchors.any { cosine(it.vector, sample.vector) > 0.94f }) return
        anchors.add(sample)
        anchors.sortByDescending { it.quality }
        if (anchors.size > MAX_ANCHORS) anchors.removeAt(anchors.lastIndex)
    }

    private fun cosine(first: FloatArray, second: FloatArray): Float {
        var dot = 0f
        for (index in first.indices) dot += first[index] * second[index]
        return dot
    }

    private companion object {
        const val MIN_LEAD = 0.045f
        const val MAX_ANCHORS = 5
    }
}

internal fun normalizeFaceEmbedding(embedding: FloatArray): FloatArray? {
    if (embedding.size != 128) return null
    val length = sqrt(embedding.sumOf { it.toDouble() * it })
    if (!length.isFinite() || length <= 0) return null
    return FloatArray(embedding.size) { (embedding[it] / length).toFloat() }
}
