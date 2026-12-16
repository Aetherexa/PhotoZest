package com.aetherexa.photoflow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.GALLERY_QUERY_LIMIT
import com.aetherexa.photoflow.core.GallerySearchContext
import com.aetherexa.photoflow.core.PersonGroup
import com.aetherexa.photoflow.core.PhotoQuery
import com.aetherexa.photoflow.core.PhotoTagEngine
import com.aetherexa.photoflow.core.SearchPerson
import com.aetherexa.photoflow.core.normalizeSearchText
import com.aetherexa.photoflow.core.parseGalleryQuery
import com.aetherexa.photoflow.core.refineGalleryQuery
import com.aetherexa.photoflow.data.LibraryEntry
import com.aetherexa.photoflow.data.LibraryMedia
import com.aetherexa.photoflow.data.SearchModelStatus
import com.aetherexa.photoflow.data.createGallerySearchModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.coroutines.coroutineContext

private data class GallerySearchResult(
    val photos: List<LibraryMedia>,
    val labels: List<String>,
    val evaluatedRewrite: String?,
    val usedRewrite: Boolean
)

@Composable
internal fun GallerySearchTab(
    vm: LibraryViewModel,
    selected: Set<String>,
    onSelect: (LibraryMedia) -> Unit,
    onOpen: (LibraryMedia, List<LibraryMedia>) -> Unit
) {
    var text by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<Category?>(null) }
    var personId by rememberSaveable { mutableStateOf<Int?>(null) }
    var month by rememberSaveable { mutableStateOf<String?>(null) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val active = text.isNotBlank() || category != null || personId != null || month != null
    val library = vm.media
    val people = vm.people
    val favorites = vm.favorites
    val revision = vm.revision

    val model = remember { createGallerySearchModel() }
    var modelStatus by remember { mutableStateOf(SearchModelStatus.UNAVAILABLE) }
    var gettingModel by remember { mutableStateOf(false) }
    var requestedRefinement by remember(text) { mutableStateOf(false) }
    var rewrite by remember(text) { mutableStateOf<String?>(null) }
    var modelMessage by remember(text) { mutableStateOf<String?>(null) }

    DisposableEffect(model) {
        onDispose { runCatching { model?.close() } }
    }
    LaunchedEffect(model, gettingModel) {
        if (model == null) return@LaunchedEffect
        try {
            modelStatus = if (gettingModel) {
                withTimeoutOrNull(180_000) { model.download() } ?: SearchModelStatus.DOWNLOADING
            } else withTimeoutOrNull(5_000) { model.status() } ?: SearchModelStatus.UNAVAILABLE
            while (modelStatus == SearchModelStatus.DOWNLOADING) {
                delay(3_000)
                modelStatus = withTimeoutOrNull(5_000) { model.status() } ?: SearchModelStatus.UNAVAILABLE
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            modelStatus = SearchModelStatus.UNAVAILABLE
            if (gettingModel) modelMessage = "Model setup failed. Your photo search is still available."
        } finally {
            if (gettingModel) gettingModel = false
        }
    }
    LaunchedEffect(model, text, requestedRefinement) {
        if (model == null || !requestedRefinement) return@LaunchedEffect
        rewrite = try {
            withTimeoutOrNull(15_000) { model.rewrite(text) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        modelMessage = if (rewrite == null) "AI refinement unavailable. Showing your local search." else null
        requestedRefinement = false
    }
    val manual = remember(category, month) { PhotoQuery(category = category, month = month) }
    var result by remember(text, manual, personId, library) { mutableStateOf<GallerySearchResult?>(null) }
    LaunchedEffect(text, manual, personId, library, people, favorites, revision, rewrite) {
        if (!active) return@LaunchedEffect
        delay(125)
        val catalog = vm.entries.toMap()
        result = withContext(Dispatchers.Default) {
            searchGallery(library, catalog, people, favorites, text, manual, personId, rewrite, LocalDate.now())
        }
    }
    val months = remember(library) { library.mapNotNull { it.capturedAt?.take(7) }.distinct().take(18) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text("Find a memory", color = GalleryInk, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(GALLERY_QUERY_LIMIT) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { GalleryIcon(GalleryGlyph.SEARCH, GalleryAccent) },
                trailingIcon = {
                    if (text.isNotBlank()) IconButton(onClick = { text = "" }) {
                        GalleryIcon(GalleryGlyph.CLOSE, GalleryMuted)
                    }
                },
                placeholder = { Text("Group photos from last month", fontSize = 13.sp) },
                shape = RoundedCornerShape(17.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Color.White, focusedContainerColor = Color.White
                )
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("On-device search", color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { showFilters = !showFilters }) { Text(if (showFilters) "Hide filters" else "Filters") }
                if (active) TextButton(onClick = { text = ""; category = null; personId = null; month = null }) { Text("Clear") }
            }
            if (showFilters) {
                if (people.isNotEmpty()) {
                    Text("People", color = GalleryMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(people.take(20), key = { it.id }) { person ->
                            FilterChip(person.id == personId, { personId = if (person.id == personId) null else person.id },
                                label = { Text(person.label, maxLines = 1) })
                        }
                    }
                }
                Text("Categories", color = GalleryMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Category.entries.filter { it != Category.REVIEW }) { type ->
                        FilterChip(type == category, { category = if (category == type) null else type },
                            label = { Text(type.display) })
                    }
                }
                if (months.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(months) { value ->
                        val label = remember(value) {
                            runCatching { YearMonth.parse(value).format(DateTimeFormatter.ofPattern("MMM yyyy")) }.getOrDefault(value)
                        }
                        FilterChip(value == month, { month = if (value == month) null else value }, label = { Text(label) })
                    }
                }
            }
            val current = result
            if (current != null && current.labels.isNotEmpty()) {
                Text(
                    text = current.labels.joinToString(" · "),
                    color = GalleryInk,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(GalleryTint).padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
            when {
                modelStatus == SearchModelStatus.DOWNLOADABLE && !gettingModel ->
                    TextButton(onClick = { gettingModel = true }) { Text("Download Gemini Nano for AI refinement") }
                gettingModel || modelStatus == SearchModelStatus.DOWNLOADING ->
                    Text("Gemini Nano download in progress", color = GalleryMuted, fontSize = 12.sp)
                requestedRefinement -> Text("Refining with Gemini Nano…", color = GalleryMuted, fontSize = 12.sp)
                rewrite != null && current != null && current.evaluatedRewrite == rewrite && current.usedRewrite -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AI interpretation: $rewrite", fontSize = 12.sp, color = GalleryMuted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { rewrite = null; modelMessage = null }) { Text("Undo") }
                }
                modelStatus == SearchModelStatus.READY && text.isNotBlank() -> TextButton(
                    onClick = { modelMessage = null; requestedRefinement = true; focus.clearFocus() }
                ) { Text("Refine with Gemini Nano") }
            }
            val note = modelMessage ?: if (rewrite != null && current != null && current.evaluatedRewrite == rewrite && !current.usedRewrite)
                "AI refinement could not preserve the query. Showing your local search." else null
            if (note != null) Text(note, color = GalleryMuted, fontSize = 12.sp)
        }
        if (active) {
            val results = result?.photos.orEmpty()
            Text(
                if (result == null) "Searching…" else if (results.size == 1) "1 photo" else results.size.toString() + " photos",
                Modifier.padding(horizontal = 18.dp, vertical = 3.dp),
                color = GalleryMuted, fontSize = 12.sp
            )
            GalleryPhotoGrid(
                results, selected, { onOpen(it, results) }, onSelect, false,
                if (result == null) "Searching your library…"
                else if (vm.indexedCount < library.size) "No matches yet. More scenes become searchable as photos are indexed."
                else "No photos match this search. Try fewer details or a different date.",
                Modifier.weight(1f)
            )
        } else {
            val examples = buildList {
                add("Group photos from last month")
                add("My best landscapes")
                people.firstOrNull { it.name.isNotBlank() }?.let { add("Photos with " + it.name) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Try a search", color = GalleryInk, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(examples) { example ->
                        AssistChip(onClick = { text = example.take(GALLERY_QUERY_LIMIT) }, label = { Text(example) })
                    }
                }
                Text("Put the search in quotes to match an exact phrase.", color = GalleryMuted, fontSize = 12.sp)
            }
        }
    }
}

private suspend fun searchGallery(
    library: List<LibraryMedia>,
    catalog: Map<String, LibraryEntry>,
    people: List<PersonGroup>,
    favorites: Set<String>,
    text: String,
    manual: PhotoQuery,
    selectedPersonId: Int?,
    rewrite: String?,
    today: LocalDate
): GallerySearchResult {
    val groupedNames = people.groupBy { normalizeSearchText(it.label) }.values.map { group ->
        SearchPerson(group.first().label, group.map(PersonGroup::id).toSet())
    }
    val context = GallerySearchContext(
        people = groupedNames,
        cities = catalog.values.mapNotNull { it.analysis?.resolvedCity }
            .filter { it != PhotoTagEngine.UNKNOWN_LOCATION }.toSet(),
        albums = library.map(LibraryMedia::bucketName).toSet()
    )
    val parsed = parseGalleryQuery(text, context, today)
    val refined = rewrite?.let { refineGalleryQuery(parsed, it, context, today) }
    val plan = refined ?: parsed
    val members = selectedPersonId?.let { id -> people.firstOrNull { it.id == id }?.photos?.keys.orEmpty() }
    val peopleByPhoto = HashMap<String, MutableList<PersonGroup>>()
    val needsPeople = plan.people.isNotEmpty() || plan.excludedPeople.isNotEmpty() ||
        plan.words.isNotEmpty() || plan.filters.term.isNotEmpty()
    if (needsPeople) for (person in people) {
        coroutineContext.ensureActive()
        person.photos.keys.forEach { id -> peopleByPhoto.getOrPut(id) { mutableListOf() }.add(person) }
    }
    val matches = buildList {
        for (media in library) {
            coroutineContext.ensureActive()
            if (members != null && media.id !in members) continue
            val entry = catalog[media.id]
            if ((plan.filters.category != null || manual.category != null) && entry?.analysis == null) continue
            val photo = entry?.photo ?: media.placeholder()
            val doc = photo.searchDocument
            if (!doc.matches(manual)) continue
            val groups = peopleByPhoto[media.id].orEmpty()
            val score = plan.score(doc, photo.metadata.date ?: media.date, media.bucketName,
                groups.map(PersonGroup::id).toSet(), groups.map(PersonGroup::label), media.id in favorites)
            if (score != null) add(media to score)
        }
    }
    return GallerySearchResult(
        photos = matches.sortedByDescending { it.second }.map { it.first },
        labels = (plan.labels() + listOfNotNull(manual.category?.display, manual.month,
            selectedPersonId?.let { id -> people.firstOrNull { it.id == id }?.label })).distinct(),
        evaluatedRewrite = rewrite,
        usedRewrite = refined != null
    )
}
