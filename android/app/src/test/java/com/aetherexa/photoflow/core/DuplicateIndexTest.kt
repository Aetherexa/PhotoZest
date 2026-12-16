package com.aetherexa.photoflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class DuplicateIndexTest {
    private val categories = Category.entries.filter { it != Category.PAYMENTS }
    private fun signature(hash: Long, ratio: Double = 1.5, category: Category = Category.PORTRAITS) =
        DuplicateSignature(category, hash, ratio)

    private fun linear(existing: List<DuplicateSignature>, result: DuplicateSignature): Int? =
        existing.indexOfFirst { previous ->
            val payment = previous.payment
            when {
                payment != null || result.payment != null ->
                    payment?.referenceLast4 != null &&
                        payment.referenceLast4 == result.payment?.referenceLast4 &&
                        payment.amountPaise == result.payment.amountPaise &&
                        payment.provider == result.payment.provider
                previous.category == Category.SCREENSHOTS || result.category == Category.SCREENSHOTS -> false
                else -> previous.category == result.category && previous.category != Category.REVIEW &&
                    CategoryEngine.looksLikeDuplicate(previous.hash, result.hash, previous.aspectRatio, result.aspectRatio)
            }
        }.takeIf { it >= 0 }

    @Test
    fun indexedMatchesAreIdenticalToLinearScanForLargeMixedImport() {
        val rng = Random(2026)
        val history = mutableListOf<DuplicateSignature>()
        val index = DuplicateIndex()
        repeat(5000) { i ->
            val duplicate = if (i % 3 == 0 && history.isNotEmpty()) history[rng.nextInt(history.size)] else null
            val candidate = if (duplicate != null) {
                var hash = duplicate.hash
                repeat(rng.nextInt(0, 6)) { hash = hash xor (1L shl rng.nextInt(64)) }
                duplicate.copy(hash = hash, aspectRatio = duplicate.aspectRatio + rng.nextDouble(-0.07, 0.07))
            } else signature(rng.nextLong(), rng.nextDouble(0.3, 3.0), categories.random(rng))
            assertEquals("photo $i", linear(history, candidate), index.add(i, candidate))
            history += candidate
        }
    }

    @Test
    fun fourChangedBandsCannotHideAnEligibleMatch() {
        val bits = listOf(0, 13, 26, 39, 52)
        for (untouched in bits.indices) {
            val index = DuplicateIndex()
            val hash = -625998725828878161L
            val changed = bits.filterIndexed { i, _ -> i != untouched }
                .fold(hash) { acc, bit -> acc xor (1L shl bit) }
            assertNull(index.add(0, signature(hash)))
            assertEquals(0, index.add(1, signature(changed)))
        }
    }

    @Test
    fun firstMatchAndAspectRatioAndCategoryRulesArePreserved() {
        val index = DuplicateIndex()
        index.add(0, signature(0, ratio = 1.8))
        index.add(1, signature(0, ratio = 1.5))
        index.add(2, signature(15, ratio = 1.5))
        assertEquals(1, index.add(3, signature(3, ratio = 1.51)))
        assertNull(index.add(4, signature(0, category = Category.SCREENSHOTS)))
        assertNull(index.add(5, signature(0, category = Category.SCREENSHOTS)))
        assertNull(index.add(6, signature(0, category = Category.REVIEW)))
        assertNull(index.add(7, signature(0, category = Category.REVIEW)))
        assertNull(index.add(8, signature(0, category = Category.LANDSCAPES)))
        assertNull(index.add(9, signature(0, ratio = Double.NaN)))
    }

    @Test
    fun receiptsAreMatchedOnlyByExistingPaymentRules() {
        val receipt = PaymentInsight(PaymentProvider.GPAY, 1400L, null, null,
            PaymentDirection.OUTGOING, PaymentStatus.SUCCESS, "1234", 0.9f, false)
        val items = listOf(
            signature(0, category = Category.PAYMENTS).copy(payment = receipt),
            signature(-1, ratio = 2.0, category = Category.PAYMENTS).copy(payment = receipt),
            signature(0, category = Category.PAYMENTS).copy(payment = receipt.copy(referenceLast4 = null)),
            signature(0, category = Category.PAYMENTS).copy(payment = receipt.copy(provider = PaymentProvider.PHONEPE)),
            signature(0, category = Category.PAYMENTS).copy(payment = receipt.copy(amountPaise = null))
        )
        val index = DuplicateIndex()
        items.forEachIndexed { i, item -> assertEquals(linear(items.take(i), item), index.add(i, item)) }
    }
}
