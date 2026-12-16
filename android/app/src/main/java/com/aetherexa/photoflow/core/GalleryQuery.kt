package com.aetherexa.photoflow.core

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal const val GALLERY_QUERY_LIMIT = 180

internal data class SearchPerson(val name: String, val ids: Set<Int>)

internal data class GallerySearchContext(
    val people: List<SearchPerson> = emptyList(),
    val cities: Set<String> = emptySet(),
    val albums: Set<String> = emptySet()
)

internal data class SearchDate(
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val month: Month? = null
) {
    fun includes(value: String?): Boolean {
        val date = value?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
        return (start == null || date >= start) && (end == null || date <= end) &&
            (month == null || date.month == month)
    }

    fun label(): String = when {
        month != null -> month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        start == end -> start.toString()
        start != null && end != null && start.dayOfMonth == 1 &&
            YearMonth.from(start) == YearMonth.from(end) && end == YearMonth.from(start).atEndOfMonth() ->
            start.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + start.year
        start != null && end != null -> "$start to $end"
        start != null -> "From $start"
        else -> "Through $end"
    }
}

/** Exact catalog filters and remaining text terms. The model cannot produce photo IDs. */
internal data class GalleryQuery(
    val filters: PhotoQuery = PhotoQuery(),
    val people: List<SearchPerson> = emptyList(),
    val peopleMode: PeopleMatchMode = PeopleMatchMode.ALL,
    val excludedPeople: List<SearchPerson> = emptyList(),
    val date: SearchDate? = null,
    val album: String? = null,
    val favoritesOnly: Boolean = false,
    val bestFirst: Boolean = false,
    val words: List<String> = emptyList(),
    val originalText: String = ""
) {
    private val exactText = PhotoQuery(text = originalText)

    fun labels(): List<String> = buildList {
        if (people.isNotEmpty()) add(people.joinToString(if (peopleMode == PeopleMatchMode.ANY) " or " else " + ") { it.name })
        excludedPeople.forEach { add("Without " + it.name) }
        date?.let { add(it.label()) }
        filters.city?.let(::add)
        album?.let(::add)
        filters.category?.let { add(it.display) }
        filters.qualityTag?.let { add(it.display) }
        filters.timeOfDay?.let(::add)
        if (favoritesOnly) add("Favorites")
        if (bestFirst) add("Best first")
    }

    /** Null means the photo fails a constraint. Equal scores retain the gallery's date order. */
    fun score(
        photo: PhotoSearchDocument,
        captureDate: String?,
        albumName: String,
        personIds: Set<Int>,
        personNames: List<String>,
        favorite: Boolean
    ): Int? {
        if (!photo.matches(filters, personNames)) return null
        if (date != null && !date.includes(captureDate)) return null
        if (album != null && normalizeSearchText(album) != normalizeSearchText(albumName)) return null
        if (favoritesOnly && !favorite) return null
        if (excludedPeople.any { person -> person.ids.any { it in personIds } }) return null
        if (people.isNotEmpty()) {
            fun contains(person: SearchPerson) = person.ids.any { it in personIds }
            val matched = if (peopleMode == PeopleMatchMode.ANY) people.any(::contains) else people.all(::contains)
            if (!matched) return null
        }
        var rank = 0
        if (words.isNotEmpty()) {
            val terms = searchWords(buildString {
                append(photo.filename).append(' ').append(albumName).append(' ').append(photo.labels)
                append(' ').append(photo.city).append(' ').append(photo.timeOfDay.orEmpty())
                photo.tags.forEach { append(' ').append(it) }
                personNames.forEach { append(' ').append(it) }
            }).toHashSet()
            val exactMatch = originalText.isNotBlank() && photo.matches(exactText, personNames)
            for (word in words) {
                when {
                    word in terms -> rank += 3
                    equivalentWords(word).any { it in terms } -> rank += 1
                    !exactMatch -> return null
                }
            }
            if (exactMatch) rank += 3
        }
        if (bestFirst) {
            if (SmartTag.FRAME_WORTHY in photo.qualityTags) rank += 40
            if (SmartTag.SOCIAL_READY in photo.qualityTags) rank += 20
            if (SmartTag.MAYBE_BLURRED in photo.qualityTags) rank -= 20
        }
        return rank
    }
}

internal fun normalizeSearchText(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT).trim()

private val tokenPattern = Regex("""\d{4}-\d{2}(?:-\d{2})?|[\p{L}\p{M}\p{N}]+""")
private fun searchWords(text: String): List<String> =
    tokenPattern.findAll(normalizeSearchText(text)).map { it.value }.toList()

private val synonyms = listOf(
    setOf("trek", "treks", "trekking", "hike", "hikes", "hiking", "trail", "trails"),
    setOf("beach", "beaches", "seaside", "shore", "coast"),
    setOf("hill", "hills", "mountain", "mountains"),
    setOf("sunset", "sunsets", "dusk"),
    setOf("sunrise", "sunrises", "dawn"),
    setOf("dog", "dogs", "puppy", "puppies"),
    setOf("cat", "cats", "kitten", "kittens"),
    setOf("meal", "meals", "food", "cuisine", "dishes"),
    setOf("waterfall", "waterfalls", "cascade"),
    setOf("flower", "flowers", "blossom", "blossoms")
).flatMap { group -> group.map { it to group } }.toMap()

private fun equivalentWords(word: String) = synonyms[word].orEmpty()

private val filler = setOf(
    "a", "all", "an", "and", "any", "are", "as", "at", "can", "do", "during", "find",
    "for", "from", "give", "has", "have", "i", "image", "images", "in", "is", "me",
    "my", "of", "on", "or", "our", "photo", "photos", "picture", "pictures", "pic",
    "pics", "please", "show", "shot", "shots", "snapshots", "taken", "the", "there",
    "together", "us", "was", "where", "with", "featuring", "appear", "appears", "both",
    "either", "ka", "ki", "ke", "mein", "tasveer", "tasveeren", "dikhana", "dikhao", "wala", "wali",
    "wale", "aur", "ya", "ek", "kuch", "kahan", "saath", "sath", "s"
)

private val categoryPhrases = listOf(
    Category.PAYMENTS to listOf("payment screenshot", "payment screenshots", "payment receipt", "payment receipts"),
    Category.SCREENSHOTS to listOf("screenshot", "screenshots", "screen capture", "screen captures"),
    Category.GROUP to listOf("group photo", "group photos", "group picture", "group pictures", "group shots", "groupfie", "groupfies", "group"),
    Category.LANDSCAPES to listOf("landscape", "landscapes", "scenery"),
    Category.SELFIES to listOf("selfie", "selfies"),
    Category.CANDIDS to listOf("candid", "candids"),
    Category.PORTRAITS to listOf("portrait", "portraits"),
    Category.FOOD to listOf("food photo", "food photos", "food", "meals")
)

private val monthsByWord = Month.values().flatMap {
    listOf(
        it.getDisplayName(TextStyle.FULL, Locale.ENGLISH).lowercase(Locale.ROOT) to it,
        it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).lowercase(Locale.ROOT) to it
    )
}.toMap() + ("sept" to Month.SEPTEMBER)
private val yearPattern = Regex("""(?:19|20)\d{2}""")
private val isoDatePattern = Regex("""\d{4}-\d{2}-\d{2}""")
private val isoMonthPattern = Regex("""\d{4}-\d{2}""")
private val personCues = setOf("with", "of", "featuring", "without", "and", "or", "aur", "ya", "sath", "saath")
private val placeCues = setOf("in", "at", "from", "near", "around", "during", "mein", "me")

private class QueryTokens(val words: List<String>) {
    private val used = BooleanArray(words.size)

    fun available(index: Int) = index in words.indices && !used[index]

    fun startsAt(index: Int, phrase: List<String>): Boolean =
        phrase.isNotEmpty() && phrase.indices.all { available(index + it) && words[index + it] == phrase[it] }

    fun consume(index: Int, length: Int) {
        repeat(length) { used[index + it] = true }
    }

    fun take(phrase: String): Boolean {
        val parts = searchWords(phrase)
        val start = words.indices.firstOrNull { startsAt(it, parts) } ?: return false
        consume(start, parts.size)
        return true
    }

    fun unused() = words.filterIndexed { index, _ -> available(index) }
}

private fun monthSpan(month: YearMonth) = SearchDate(month.atDay(1), month.atEndOfMonth())

private fun readDate(tokens: QueryTokens, today: LocalDate): SearchDate? {
    val currentMonth = YearMonth.from(today)
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    // Interpret "November last year" as one period before looking for a standalone year.
    for (index in tokens.words.indices) {
        val month = monthsByWord[tokens.words[index]] ?: continue
        val qualifier = tokens.words.getOrNull(index + 1)
        if (qualifier !in setOf("last", "this") || tokens.words.getOrNull(index + 2) != "year") continue
        tokens.consume(index, 3)
        val year = if (qualifier == "last") today.year - 1 else today.year
        return monthSpan(YearMonth.of(year, month))
    }
    val relativeDates = listOf(
        listOf("day before yesterday") to SearchDate(today.minusDays(2), today.minusDays(2)),
        listOf("last month", "previous month", "pichle mahine", "pichla mahina") to monthSpan(currentMonth.minusMonths(1)),
        listOf("this month", "is mahine") to SearchDate(currentMonth.atDay(1), today),
        listOf("last year", "previous year", "pichle saal") to SearchDate(
            today.minusYears(1).withDayOfYear(1), today.withDayOfYear(1).minusDays(1)
        ),
        listOf("this year", "is saal") to SearchDate(today.withDayOfYear(1), today),
        listOf("last week", "previous week") to SearchDate(weekStart.minusWeeks(1), weekStart.minusDays(1)),
        listOf("this week") to SearchDate(weekStart, today),
        listOf("last weekend") to SearchDate(weekStart.minusDays(2), weekStart.minusDays(1)),
        listOf("yesterday") to SearchDate(today.minusDays(1), today.minusDays(1)),
        listOf("today", "aaj") to SearchDate(today, today)
    )
    for ((phrases, date) in relativeDates) if (phrases.any(tokens::take)) return date

    val words = tokens.words
    for (index in words.indices) {
        if (!tokens.available(index)) continue
        val word = words[index]
        val previous = words.getOrNull(index - 1)
        val next = words.getOrNull(index + 1)
        if (word == "last" && words.getOrNull(index + 2) in setOf("day", "days")) {
            val days = next?.toLongOrNull()?.takeIf { it in 1..366 } ?: continue
            tokens.consume(index, 3)
            return SearchDate(today.minusDays(days - 1), today)
        }
        val day = if (isoDatePattern.matches(word)) runCatching { LocalDate.parse(word) }.getOrNull() else null
        val yearMonth = if (isoMonthPattern.matches(word)) runCatching { YearMonth.parse(word) }.getOrNull() else null
        val month = monthsByWord[word]
        if (month != null && word.length == 3 && next?.matches(yearPattern) != true &&
            previous !in placeCues && words.size > 1) continue
        val date = when {
            day != null && previous == "after" -> SearchDate(start = day.plusDays(1))
            day != null && previous == "before" -> SearchDate(end = day.minusDays(1))
            day != null -> SearchDate(day, day)
            yearMonth != null -> monthSpan(yearMonth)
            month != null && previous !in personCues -> {
                val year = next?.takeIf(yearPattern::matches)?.toInt()
                if (year != null) {
                    tokens.consume(index + 1, 1)
                    monthSpan(YearMonth.of(year, month))
                } else SearchDate(month = month)
            }
            yearPattern.matches(word) && (words.size == 1 || previous in placeCues) -> {
                val year = word.toInt()
                SearchDate(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
            }
            else -> null
        } ?: continue
        if (day != null && previous in setOf("after", "before")) tokens.consume(index - 1, 1)
        tokens.consume(index, 1)
        return date
    }
    return null
}

private fun takeNamedFacet(tokens: QueryTokens, names: Set<String>): String? {
    for (name in names.sortedByDescending { it.length }) {
        val parts = searchWords(name)
        if (parts.isEmpty()) continue
        val index = tokens.words.indices.firstOrNull { i ->
            tokens.startsAt(i, parts) && (i == 0 && parts.size == tokens.words.size ||
                tokens.words.getOrNull(i - 1) in placeCues || tokens.words.getOrNull(i + parts.size) == "album")
        } ?: continue
        tokens.consume(index, parts.size)
        if (tokens.words.getOrNull(index + parts.size) == "album") tokens.consume(index + parts.size, 1)
        return name
    }
    return null
}

internal fun parseGalleryQuery(text: String, context: GallerySearchContext, today: LocalDate): GalleryQuery {
    val input = text.trim().take(GALLERY_QUERY_LIMIT)
    if (input.length > 2 && input.first() == '"' && input.last() == '"') {
        return GalleryQuery(filters = PhotoQuery(text = input.substring(1, input.lastIndex)), originalText = input)
    }
    if (input.isBlank()) return GalleryQuery()
    val tokens = QueryTokens(searchWords(input))
    val date = readDate(tokens, today)
    val people = mutableListOf<SearchPerson>()
    val excluded = mutableListOf<SearchPerson>()
    val matches = context.people.associateBy { searchWords(it.name) }.toMutableMap()
    // Restored labels can contain full names. A unique first name can act as an alias.
    context.people.groupBy { searchWords(it.name).firstOrNull() }.forEach { (first, options) ->
        if (first != null && options.size == 1) matches.putIfAbsent(listOf(first), options.single())
    }
    val names = matches.entries.sortedByDescending { it.key.size }
    val alternatives = mutableListOf<Boolean>()
    var negative = false
    for (index in tokens.words.indices) {
        if (!tokens.available(index)) continue
        val word = tokens.words[index]
        if (word == "without") negative = true
        if (word in setOf("with", "featuring")) negative = false
        val name = names.firstOrNull { tokens.startsAt(index, it.key) } ?: continue
        val previous = tokens.words.getOrNull(index - 1)
        if (name.key.size == 1 && previous in placeCues &&
            (context.cities + context.albums).any { searchWords(it) == name.key }) continue
        if (negative && previous == "without") tokens.consume(index - 1, 1)
        if (!negative && people.isNotEmpty()) alternatives += previous in setOf("or", "ya")
        tokens.consume(index, name.key.size)
        if (negative) excluded += name.value else people += name.value
    }
    val city = takeNamedFacet(tokens, context.cities)
    val album = takeNamedFacet(tokens, context.albums)
    val category = categoryPhrases.firstOrNull { (_, phrases) -> phrases.any(tokens::take) }?.first
    val timeOfDay = listOf("early morning", "morning", "afternoon", "evening", "night")
        .firstOrNull(tokens::take)?.replaceFirstChar { it.titlecase(Locale.ENGLISH) }
    val quality = when {
        tokens.take("frame worthy") -> SmartTag.FRAME_WORTHY
        tokens.take("social ready") -> SmartTag.SOCIAL_READY
        tokens.take("blurry") || tokens.take("blurred") -> SmartTag.MAYBE_BLURRED
        else -> null
    }
    val favorites = listOf("favorites", "favourites", "favorite", "favourite", "starred").any(tokens::take)
    val best = listOf("best for a frame", "best for framing", "best", "top").any(tokens::take)
    val words = tokens.unused().filterNot { it in filler }.distinct()
    val plan = GalleryQuery(
        filters = PhotoQuery(category = category, qualityTag = quality, city = city, timeOfDay = timeOfDay),
        people = people.distinct(),
        peopleMode = if (alternatives.isNotEmpty() && alternatives.all { it }) PeopleMatchMode.ANY else PeopleMatchMode.ALL,
        excludedPeople = excluded.distinct(),
        date = date,
        album = album,
        favoritesOnly = favorites,
        bestFirst = best,
        words = words,
        originalText = input
    )
    return if (plan.labels().isEmpty() && words.isEmpty()) plan.copy(filters = PhotoQuery(text = input)) else plan
}

/** Keep user-grounded constraints when a language model paraphrases a query. */
internal fun refineGalleryQuery(
    original: GalleryQuery, rewrite: String, context: GallerySearchContext, today: LocalDate
): GalleryQuery? {
    if (rewrite.isBlank() || rewrite.length > GALLERY_QUERY_LIMIT || rewrite.any(Char::isISOControl) ||
        original.filters.term.isNotEmpty()) return null
    val candidate = parseGalleryQuery(rewrite, context, today)
    if (candidate.filters.term.isNotEmpty() || candidate.labels().isEmpty() && candidate.words.isEmpty()) return null
    if (candidate.people.any { it !in original.people } ||
        candidate.excludedPeople.any { it !in original.excludedPeople } ||
        candidate.date != null && candidate.date != original.date ||
        candidate.filters.city != null && candidate.filters.city != original.filters.city ||
        candidate.album != null && candidate.album != original.album ||
        candidate.favoritesOnly && !original.favoritesOnly) return null
    if (candidate.words.isEmpty() && original.words.isNotEmpty() && candidate.filters.category == null &&
        candidate.filters.qualityTag == null && !candidate.bestFirst) return null
    return original.copy(
        filters = original.filters.copy(
            category = original.filters.category ?: candidate.filters.category,
            qualityTag = original.filters.qualityTag ?: candidate.filters.qualityTag,
            timeOfDay = original.filters.timeOfDay ?: candidate.filters.timeOfDay
        ),
        words = candidate.words,
        bestFirst = original.bestFirst || candidate.bestFirst
    )
}
