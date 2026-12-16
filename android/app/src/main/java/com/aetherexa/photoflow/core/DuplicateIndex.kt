package com.aetherexa.photoflow.core

/** The same conservative duplicate suggestions as a linear scan, indexed by five dHash bands. */
internal data class DuplicateSignature(
    val category: Category,
    val hash: Long,
    val aspectRatio: Double,
    val payment: PaymentInsight? = null
)

internal class DuplicateIndex {
    private data class Candidate(val index: Int, val signature: DuplicateSignature)
    private data class Receipt(val provider: PaymentProvider, val amount: Long?, val reference: String)

    private val buckets = Array(Category.entries.size) { HashMap<Int, MutableList<Candidate>>() }
    private val receipts = HashMap<Receipt, Int>()

    /** Return the earliest matching index, then index this item for later photos. */
    fun add(index: Int, signature: DuplicateSignature): Int? {
        val payment = signature.payment
        if (payment != null) {
            val reference = payment.referenceLast4 ?: return null
            val key = Receipt(payment.provider, payment.amountPaise, reference)
            return receipts.putIfAbsent(key, index)
        }
        if (signature.category == Category.SCREENSHOTS || signature.category == Category.REVIEW) return null
        var first = Int.MAX_VALUE
        val categoryBuckets = buckets[signature.category.ordinal]
        val candidate = Candidate(index, signature)
        // A 64-bit hash with at most four differences must share one of five disjoint bands.
        // Always run the original aspect-ratio and Hamming-distance checks on candidates.
        for (bandIndex in 0 until 5) {
            val shift = bandIndex * 13
            val mask = if (bandIndex == 4) 0xfffL else 0x1fffL
            val band = (bandIndex shl 13) or ((signature.hash ushr shift) and mask).toInt()
            val matches = categoryBuckets.getOrPut(band) { mutableListOf() }
            for (existing in matches) {
                if (existing.index >= first) break // insertion order
                if (CategoryEngine.looksLikeDuplicate(
                        existing.signature.hash, signature.hash,
                        existing.signature.aspectRatio, signature.aspectRatio
                    )) {
                    first = existing.index
                    break
                }
            }
            matches.add(candidate)
        }
        return first.takeUnless { it == Int.MAX_VALUE }
    }
}
