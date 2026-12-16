package com.aetherexa.photoflow.core

/** Exact versioned face anchors allow user labels to survive an incremental gallery regroup.
 * A replaced photo, competing identity, or tied split must not silently inherit a name.
 */
internal data class LibraryPerson(val group: PersonGroup, val versions: Map<String, String>)
internal data class PersonExclusion(val personId: Int, val photoId: String, val version: String, val region: FaceRegion)
internal data class ReconciledPeople(val groups: List<LibraryPerson>, val nextId: Int)

internal object LibraryPeople {
    private data class Anchor(val photo: String, val version: String, val region: FaceRegion)

    fun reconcile(
        detected: List<PersonGroup>,
        previous: List<LibraryPerson>,
        currentVersions: Map<String, String>,
        nextId: Int,
        excluded: Set<PersonExclusion> = emptySet()
    ): ReconciledPeople {
        val previousById = previous.associateBy { it.group.id }
        val anchors = HashMap<Anchor, MutableSet<Int>>()
        previous.forEach { person ->
            person.group.photos.forEach { (photo, region) ->
                val version = person.versions[photo]
                if (version != null && currentVersions[photo] == version)
                    anchors.getOrPut(Anchor(photo, version, region)) { mutableSetOf() }.add(person.group.id)
            }
        }
        // Count exact shared unchanged faces. Reject competing named identities conservatively.
        val overlaps = detected.map { candidate ->
            val votes = HashMap<Int, Int>()
            candidate.photos.forEach { (photo, region) ->
                currentVersions[photo]?.let { version ->
                    anchors[Anchor(photo, version, region)].orEmpty().forEach { id ->
                        votes[id] = (votes[id] ?: 0) + 1
                    }
                }
            }
            votes
        }
        val proposals = overlaps.map { votes ->
            val sorted = votes.entries.sortedByDescending { it.value }
            val named = votes.keys.count { previousById[it]?.group?.name?.isNotBlank() == true }
            sorted.firstOrNull()?.takeIf { winner ->
                named <= 1 && (sorted.size == 1 || winner.value > sorted[1].value) &&
                    (named == 0 || previousById[winner.key]?.group?.name?.isNotBlank() == true)
            }
        }
        val contenders = proposals.withIndex().filter { it.value != null }.groupBy { it.value!!.key }
        var id = maxOf(nextId, (previous.maxOfOrNull { it.group.id } ?: 0) + 1)
        val result = detected.mapIndexedNotNull { position, candidate ->
            val proposed = proposals[position]
            val inherited = proposed?.takeIf { winner ->
                contenders[winner.key].orEmpty().none {
                    it.index != position && it.value!!.value >= winner.value
                }
            }?.let { previousById[it.key]?.group }
            val assignedId = inherited?.id ?: id++
            val photos = candidate.photos.filter { (photo, region) ->
                val version = currentVersions[photo]
                version != null && PersonExclusion(assignedId, photo, version, region) !in excluded
            }
            if (photos.isEmpty()) null else LibraryPerson(
                PersonGroup(assignedId, photos, inherited?.name.orEmpty()),
                photos.keys.associateWith { currentVersions.getValue(it) }
            )
        }.sortedWith(compareByDescending<LibraryPerson> { it.group.photos.size }.thenBy { it.group.id })
        return ReconciledPeople(result, id)
    }

    fun visible(previous: List<LibraryPerson>, currentVersions: Map<String, String>): List<LibraryPerson> =
        previous.mapNotNull { person ->
            val photos = person.group.photos.filterKeys { photo ->
                currentVersions[photo] != null && person.versions[photo] == currentVersions[photo]
            }
            if (photos.isEmpty()) null else LibraryPerson(person.group.copy(photos = photos),
                person.versions.filterKeys { it in photos })
        }
}
