package com.aetherexa.photoflow.core

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class GalleryQueryTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val context = GallerySearchContext(
        people = listOf(SearchPerson("Anita Patil", setOf(1)), SearchPerson("Dev", setOf(2))),
        cities = setOf("Pune", "Navi Mumbai", "Mumbai"),
        albums = setOf("Trek 2026")
    )

    private fun photo(
        category: Category = Category.GROUP, city: String = "Pune", tags: Set<String> = emptySet(),
        filename: String = "IMG_1105.jpg", quality: Set<SmartTag> = emptySet()
    ) = PhotoSearchDocument(category, quality, city, "Morning", "2026-11",
        filename, "", tags, null, null)

    private fun plan(request: String) = parseGalleryQuery(request, context, today)

    @Test fun peopleAndDateAreRequiredTogether() {
        val parsed = plan("Show group photos with Anita and Dev from last month")
        assertEquals(Category.GROUP, parsed.filters.category)
        assertEquals(listOf("Anita Patil", "Dev"), parsed.people.map { it.name })
        assertEquals(emptyList<String>(), parsed.words)
        assertNotNull(parsed.score(photo(), "2026-11-01", "Camera", setOf(1, 2), emptyList(), false))
        assertNull(parsed.score(photo(), "2026-11-01", "Camera", setOf(1), emptyList(), false))
        assertNull(parsed.score(photo(), "2026-12-01", "Camera", setOf(1, 2), emptyList(), false))
        assertNull(parsed.score(photo(Category.SELFIES), "2026-11-01", "Camera", setOf(1, 2), emptyList(), false))
    }

    @Test fun separatePeopleInAnOrQueryMatchEitherIdentity() {
        val parsed = plan("Photos with Anita or Dev in November 2026")
        assertEquals(PeopleMatchMode.ANY, parsed.peopleMode)
        assertNotNull(parsed.score(photo(), "2026-11-30", "Camera", setOf(1), emptyList(), false))
        assertNotNull(parsed.score(photo(), "2026-11-30", "Camera", setOf(2), emptyList(), false))
        assertNull(parsed.score(photo(), "2026-11-30", "Camera", emptySet(), emptyList(), false))
    }

    @Test fun exclusionUsesTheIndexedFaceGroup() {
        val parsed = plan("Photos with Anita without Dev")
        assertEquals(emptyList<String>(), parsed.words)
        assertNotNull(parsed.score(photo(), null, "Camera", setOf(1), emptyList(), false))
        assertNull(parsed.score(photo(), null, "Camera", setOf(1, 2), emptyList(), false))
    }

    @Test fun datesRespectTheCalendarAcrossYearBoundaries() {
        val parsed = parseGalleryQuery("Photos from last month", context, LocalDate.of(2027, 1, 2))
        assertEquals(SearchDate(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), parsed.date)
        assertFalse(parsed.date!!.includes("2027-01-01"))
        assertTrue(plan("Photos from November").date!!.includes("2025-11-11"))
        assertFalse(plan("Photos from November 2026").date!!.includes("2025-11-11"))
        assertTrue(plan("Photos from the last 7 days").date!!.includes("2026-12-10"))
        assertFalse(plan("Photos from the last 7 days").date!!.includes("2026-12-09"))
        assertFalse(plan("Photos after 2026-11-12").date!!.includes("2026-11-12"))
        assertTrue(plan("Photos after 2026-11-12").date!!.includes("2026-11-13"))
        assertEquals("November 2025", plan("Group photos from November last year").date!!.label())
        assertTrue(plan("Yesterday's group photos").words.isEmpty())
    }

    @Test fun placesAndAlbumsSelectActualCatalogFacets() {
        val parsed = plan("Show group photos in Navi Mumbai from Trek 2026 album")
        assertEquals("Navi Mumbai", parsed.filters.city)
        assertEquals("Trek 2026", parsed.album)
        assertNotNull(parsed.score(photo(city = "Navi Mumbai"), "2026-11-01", "Trek 2026", emptySet(), emptyList(), false))
        assertNull(parsed.score(photo(city = "Mumbai"), "2026-11-01", "Trek 2026", emptySet(), emptyList(), false))
    }

    @Test fun selectedHinglishPhrasesAndSceneSynonymsWorkOffline() {
        val date = plan("pichle mahine ki group wali tasveeren dikhao")
        assertEquals(Category.GROUP, date.filters.category)
        assertEquals("November 2026", date.date!!.label())
        assertEquals(emptyList<String>(), date.words)
        assertNotNull(plan("trek photos").score(photo(tags = setOf("hiking")), "2026-11-01",
            "Camera", emptySet(), emptyList(), false))
    }

    @Test fun bestFirstUsesExistingQualityTagsAndFavoritesRemainAFilter() {
        val parsed = plan("My best favorite landscapes")
        val frame = photo(Category.LANDSCAPES, quality = setOf(SmartTag.FRAME_WORTHY))
        val ordinary = photo(Category.LANDSCAPES)
        assertTrue(parsed.score(frame, null, "Camera", emptySet(), emptyList(), true)!! >
            parsed.score(ordinary, null, "Camera", emptySet(), emptyList(), true)!!)
        assertNull(parsed.score(frame, null, "Camera", emptySet(), emptyList(), false))
    }

    @Test fun exactPhraseAndFilenameSearchRemainAvailable() {
        val quoted = plan("\"group photos\"")
        assertNull(quoted.filters.category)
        assertEquals("group photos", quoted.filters.term)
        assertNotNull(plan("IMG_1105.jpg").score(photo(), null, "Camera", emptySet(), emptyList(), false))
    }

    @Test fun modelRefinementKeepsTheUsersHardFilters() {
        val original = plan("Photos with Anita and Dev in Pune from last month on a trek")
        val refined = refineGalleryQuery(original, "hiking", context, today)!!
        assertEquals(original.people, refined.people)
        assertEquals(original.date, refined.date)
        assertEquals("Pune", refined.filters.city)
        assertEquals(listOf("hiking"), refined.words)
        assertNull(refineGalleryQuery(original, "photos in Mumbai", context, today))
        assertNull(refineGalleryQuery(original, "hiking last year", context, today))
        assertNull(refineGalleryQuery(plan("photos with Anita"), "photos with Dev", context, today))
    }
}
