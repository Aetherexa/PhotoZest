package com.aetherexa.photoflow.core

import org.junit.Assert.*
import org.junit.Test

class LibraryPeopleTest {
    private val left = FaceRegion(.1f, .1f, .3f, .3f)
    private val right = FaceRegion(.6f, .1f, .8f, .3f)
    private fun person(id: Int, name: String, vararg photos: Pair<String, FaceRegion>) =
        LibraryPerson(PersonGroup(id, photos.toMap(), name), photos.associate { it.first to "v1" })

    @Test fun incrementalRegroupKeepsNamedIdentityAndIncludesNewPhotos() {
        val old = person(8, "Anita", "a" to left, "b" to left)
        val detected = PersonGroup(1, mapOf("a" to left, "b" to left, "c" to right))
        val versions = mapOf("a" to "v1", "b" to "v1", "c" to "v1")
        val result = LibraryPeople.reconcile(listOf(detected), listOf(old), versions, 10)
        assertEquals(8, result.groups.single().group.id)
        assertEquals("Anita", result.groups.single().group.name)
        assertEquals(setOf("a", "b", "c"), result.groups.single().group.photos.keys)
        assertEquals(10, result.nextId)
    }

    @Test fun changedPhotoCannotInheritOldPersonLabel() {
        val old = person(8, "Anita", "a" to left)
        val result = LibraryPeople.reconcile(listOf(PersonGroup(1, mapOf("a" to left))),
            listOf(old), mapOf("a" to "v2"), 10)
        assertEquals("", result.groups.single().group.name)
        assertEquals(10, result.groups.single().group.id)
    }

    @Test fun ambiguousMergeDoesNotGiveOnePersonAnotherPersonsName() {
        val a = person(4, "A", "a" to left, "b" to left)
        val b = person(7, "B", "c" to right)
        val result = LibraryPeople.reconcile(listOf(PersonGroup(1, mapOf("a" to left, "b" to left, "c" to right))),
            listOf(a, b), mapOf("a" to "v1", "b" to "v1", "c" to "v1"), 8)
        assertEquals("", result.groups.single().group.name)
        assertEquals(8, result.groups.single().group.id)
    }

    @Test fun splitInheritsOnlyOneClearWinnerAndTiesStayUnnamed() {
        val a = person(8, "A", "a" to left, "b" to left, "c" to right)
        val versions = mapOf("a" to "v1", "b" to "v1", "c" to "v1")
        val split = listOf(PersonGroup(1, mapOf("a" to left, "b" to left)), PersonGroup(2, mapOf("c" to right)))
        val determined = LibraryPeople.reconcile(split, listOf(a), versions, 9).groups
        assertEquals(1, determined.count { it.group.name == "A" })
        assertEquals(setOf("a", "b"), determined.first { it.group.name == "A" }.group.photos.keys)
        val tie = LibraryPeople.reconcile(listOf(PersonGroup(1, mapOf("a" to left)), PersonGroup(2, mapOf("b" to left))),
            listOf(a), versions, 9).groups
        assertTrue(tie.all { it.group.name.isEmpty() })
    }

    @Test fun revokedAccessAndChangedVersionRemoveMemberships() {
        val original = person(3, "A", "a" to left, "b" to right, "c" to left)
        val visible = LibraryPeople.visible(listOf(original), mapOf("a" to "v1", "b" to "v2"))
        assertEquals(mapOf("a" to left), visible.single().group.photos)
        assertEquals(mapOf("a" to "v1"), visible.single().versions)
        assertTrue(LibraryPeople.visible(listOf(original), emptyMap()).isEmpty())
    }

    @Test fun correctionsRemainRemovedAfterRegroup() {
        val a = person(8, "A", "a" to left)
        val detected = PersonGroup(1, mapOf("a" to left, "b" to right))
        val versions = mapOf("a" to "v1", "b" to "v1")
        val result = LibraryPeople.reconcile(listOf(detected), listOf(a), versions, 10,
            setOf(PersonExclusion(8, "b", "v1", right)))
        assertEquals(setOf("a"), result.groups.single().group.photos.keys)
        assertEquals("A", result.groups.single().group.name)
    }
}
