package com.aetherexa.photoflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PeopleGroupingTest {
    private val left = FaceRegion(0.1f, 0.1f, 0.3f, 0.3f)
    private val right = FaceRegion(0.7f, 0.1f, 0.9f, 0.3f)

    @Test
    fun groupPhotoCanBelongToMultiplePeople() {
        val grouper = PeopleGrouper()
        grouper.addPhoto("group", listOf(face(0.0, left), face(100.0, right)))
        grouper.addPhoto("firstPortrait", listOf(face(15.0)))
        grouper.addPhoto("secondPortrait", listOf(face(110.0)))

        val groups = grouper.groups()
        assertEquals(2, groups.size)
        assertEquals(mapOf("group" to left, "firstPortrait" to left), groups[0].photos)
        assertEquals(mapOf("group" to right, "secondPortrait" to left), groups[1].photos)
    }

    @Test
    fun similarFacesFromOnePhotoKeepTheirOwnGroups() {
        val grouper = PeopleGrouper()
        grouper.addPhoto("group", listOf(face(0.0, left), face(35.0, right)))
        grouper.addPhoto("firstPortrait", listOf(face(-15.0)))
        grouper.addPhoto("secondPortrait", listOf(face(50.0)))

        assertEquals(listOf(left, right), grouper.groups().map { it.photos.getValue("group") })
    }

    @Test
    fun ambiguousMatchRemainsUngrouped() {
        val grouper = PeopleGrouper()
        grouper.addPhoto("group", listOf(face(0.0, left), face(55.0, right)))
        grouper.addPhoto("ambiguous", listOf(face(27.5)))

        val groups = grouper.groups()
        assertEquals(3, groups.size)
        assertTrue(groups.all { it.photos.size == 1 })
    }

    @Test
    fun intermediateFaceCannotBridgeTwoDifferentFaces() {
        val grouper = PeopleGrouper()
        grouper.addPhoto("first", listOf(face(0.0)))
        grouper.addPhoto("second", listOf(face(38.0)))
        grouper.addPhoto("third", listOf(face(76.0)))

        assertEquals(listOf(setOf("first", "second"), setOf("third")),
            grouper.groups().map { it.photos.keys })
    }

    @Test
    fun distantFacesCanJoinTheSameClearReferenceInEitherImportOrder() {
        val photos = listOf(
            "dim" to listOf(face(-58.0, quality = 0.36f)),
            "distant" to listOf(face(58.0, quality = 0.40f)),
            "clear" to listOf(face(0.0))
        )
        val original = PeopleGrouper()
        val reversed = PeopleGrouper()
        photos.forEach { (id, faces) -> original.addPhoto(id, faces) }
        photos.asReversed().forEach { (id, faces) -> reversed.addPhoto(id, faces) }

        assertEquals(setOf("clear", "distant", "dim"), original.groups().single().photos.keys)
        assertEquals(original.groups(), reversed.groups())
    }

    @Test
    fun similarlyScoredFacesInOneGroupShotDoNotClaimASharedReference() {
        val grouper = PeopleGrouper()
        grouper.addPhoto("portrait", listOf(face(0.0)))
        grouper.addPhoto("group", listOf(face(18.0, left, 0.50f), face(-18.0, right, 0.50f)))

        assertEquals(3, grouper.groups().size)
        assertTrue(grouper.groups().none { "portrait" in it.photos && "group" in it.photos })
    }

    @Test
    fun singlePhotoFacesAreListedAndInvalidVectorsAreIgnored() {
        val grouper = PeopleGrouper()
        grouper.addPhoto("first", listOf(face(0.0), FaceCandidate(left, FloatArray(128))))
        grouper.addPhoto("second", listOf(face(180.0), FaceCandidate(right, floatArrayOf(10f))))
        grouper.addPhoto("third", listOf(FaceCandidate(right, FloatArray(128) { Float.NaN })))

        assertEquals(listOf(setOf("first"), setOf("second")), grouper.groups().map { it.photos.keys })
    }

    @Test
    fun albumForOnePersonFindsOnlyTheirPhotos() {
        val people = listOf(PersonGroup(1, mapOf("portrait" to left, "together" to left)),
            PersonGroup(2, mapOf("other" to right, "together" to right)))

        assertEquals(setOf("portrait", "together"),
            matchingPeoplePhotoIds(people, setOf(1), PeopleMatchMode.ALL))
    }

    @Test
    fun combinationOffersIntersectionAndDeduplicatedUnion() {
        val people = listOf(
            PersonGroup(1, mapOf("first" to left, "together" to left)),
            PersonGroup(2, mapOf("second" to right, "together" to right)),
            PersonGroup(3, mapOf("unrelated" to right, "first" to right))
        )
        assertEquals(setOf("together"), matchingPeoplePhotoIds(people, setOf(1, 2), PeopleMatchMode.ALL))
        assertEquals(setOf("first", "second", "together"),
            matchingPeoplePhotoIds(people, setOf(1, 2), PeopleMatchMode.ANY))
        assertTrue(matchingPeoplePhotoIds(people, setOf(2, 3), PeopleMatchMode.ALL).isEmpty())
    }

    @Test
    fun emptyOrRemovedSelectionDoesNotFallBackToOtherPhotos() {
        val people = listOf(PersonGroup(1, mapOf("portrait" to left)))

        for (mode in PeopleMatchMode.entries) {
            assertTrue(matchingPeoplePhotoIds(people, emptySet(), mode).isEmpty())
            assertTrue(matchingPeoplePhotoIds(people, setOf(1, 2), mode).isEmpty())
        }
    }

    @Test
    fun faceAlignmentUndoesRotationScaleAndTranslation() {
        val template = listOf(
            FacePoint(38.2946, 51.6963), FacePoint(73.5318, 51.5014),
            FacePoint(56.0252, 71.7366), FacePoint(41.5493, 92.3655), FacePoint(70.7299, 92.2041)
        )
        val photoPoints = template.map { FacePoint(200 - 2 * it.y, 40 + 2 * it.x) }
        val transform = checkNotNull(FaceAlignment.fit(photoPoints))
        template.zip(photoPoints).forEach { (expected, source) ->
            assertEquals(expected.x,
                transform.scaleCos * source.x - transform.scaleSin * source.y + transform.translateX, 0.0001)
            assertEquals(expected.y,
                transform.scaleSin * source.x + transform.scaleCos * source.y + transform.translateY, 0.0001)
        }
        assertNull(FaceAlignment.fit(List(5) { FacePoint(120.0, 60.0) }))
    }

    private fun face(degrees: Double, region: FaceRegion = left, quality: Float = 1f): FaceCandidate {
        val radians = Math.toRadians(degrees)
        val vector = FloatArray(128)
        vector[0] = (10 * cos(radians)).toFloat()
        vector[1] = (10 * sin(radians)).toFloat()
        return FaceCandidate(region, vector, quality)
    }
}
