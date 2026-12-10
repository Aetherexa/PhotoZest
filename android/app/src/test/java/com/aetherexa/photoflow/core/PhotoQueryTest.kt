package com.aetherexa.photoflow.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoQueryTest {
    private val trek = PhotoSearchDocument(Category.GROUP, setOf(SmartTag.SOCIAL_READY),
        "Lonavala", "Morning", "2026-11", "IMG_12.jpg", "Mountain 83%",
        setOf("Trekkers", "Trip with friends", "Group photos", "Nature", "Lonavala"), null, null)

    @Test fun combinesTypedFiltersAndCaseInsensitivePersonNames() {
        val query = PhotoQuery(category = Category.GROUP, city = "Lonavala",
            month = "2026-11", timeOfDay = "Morning", qualityTag = SmartTag.SOCIAL_READY,
            requiredTags = setOf("Trekkers", "Nature"), text = "  aNITA  ")
        assertTrue(trek.matches(query, listOf("Anita", "Person 2")))
        assertFalse(trek.matches(query, listOf("Someone else")))
        assertFalse(trek.matches(query.copy(city = "Mumbai"), listOf("Anita")))
        assertFalse(trek.matches(query.copy(requiredTags = setOf("Food")), listOf("Anita")))
    }

    @Test fun literalSearchDoesNotCombineTextAcrossUnrelatedFields() {
        assertTrue(trek.matches(PhotoQuery(text = "img_12")))
        assertTrue(trek.matches(PhotoQuery(text = "mountain")))
        assertTrue(trek.matches(PhotoQuery(text = "trip with")))
        assertTrue(trek.matches(PhotoQuery(text = "  ")))
        assertFalse(trek.matches(PhotoQuery(text = "jpg Mountain")))
        assertFalse(trek.matches(PhotoQuery(category = Category.FOOD)))
    }

    @Test fun typedPaymentFiltersNeverIncludeNonReceiptPhotos() {
        val query = PhotoQuery(provider = PaymentProvider.PHONEPE, direction = PaymentDirection.OUTGOING)
        val receipt = trek.copy(category = Category.PAYMENTS,
            provider = PaymentProvider.PHONEPE, direction = PaymentDirection.OUTGOING)
        assertFalse(trek.matches(query))
        assertTrue(receipt.matches(query))
        assertFalse(receipt.matches(query.copy(direction = PaymentDirection.INCOMING)))
    }
}
