package com.aetherexa.photoflow.core

/** Typed local retrieval contract, independent of Compose or any language-model provider. */
internal data class PhotoQuery(
    val category: Category? = null,
    val qualityTag: SmartTag? = null,
    val city: String? = null,
    val timeOfDay: String? = null,
    val month: String? = null,
    val requiredTags: Set<String> = emptySet(),
    val provider: PaymentProvider? = null,
    val direction: PaymentDirection? = null,
    val text: String = ""
) {
    val term = text.trim()
}

internal data class PhotoSearchDocument(
    val category: Category,
    val qualityTags: Set<SmartTag>,
    val city: String,
    val timeOfDay: String?,
    val month: String?,
    val filename: String,
    val labels: String,
    val tags: Set<String>,
    val provider: PaymentProvider?,
    val direction: PaymentDirection?
) {
    fun matches(query: PhotoQuery, people: Collection<String> = emptyList()): Boolean =
        (query.category == null || category == query.category) &&
            (query.qualityTag == null || query.qualityTag in qualityTags) &&
            (query.city == null || city == query.city) &&
            (query.timeOfDay == null || timeOfDay == query.timeOfDay) &&
            (query.month == null || month == query.month) &&
            (query.provider == null || provider == query.provider) &&
            (query.direction == null || direction == query.direction) &&
            (query.requiredTags.isEmpty() || tags.containsAll(query.requiredTags)) &&
            (query.term.isEmpty() ||
                filename.contains(query.term, ignoreCase = true) ||
                labels.contains(query.term, ignoreCase = true) ||
                people.any { it.contains(query.term, ignoreCase = true) } ||
                tags.any { it.contains(query.term, ignoreCase = true) })
}
