package com.aetherexa.photoflow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.PhotoQuery
import com.aetherexa.photoflow.core.PhotoZestFeatureFlags
import com.aetherexa.photoflow.core.PhotoTagEngine
import com.aetherexa.photoflow.data.LibraryMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class GalleryGlyph(val label: String) {
    PHOTOS("Photos"), PEOPLE("People"), ALBUMS("Collections"), SEARCH("Search"),
    SETTINGS("Settings"), REFRESH("Refresh"), BACK("Back"), FAVORITE("Favorite"),
    SHARE("Share"), INFO("Information"), CHECK("Selected"), CLOSE("Close")
}

/** A small original line-icon family matching the PhotoZest palette. */
@Composable
internal fun GalleryIcon(glyph: GalleryGlyph, color: Color, side: Dp = 23.dp) {
    Canvas(Modifier.size(side).semantics { contentDescription = glyph.label }) {
        val unit = size.minDimension / 24f
        fun p(x: Float, y: Float) = Offset(x * unit, y * unit)
        val stroke = Stroke(1.65f * unit, cap = StrokeCap.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, p(x1, y1), p(x2, y2), 1.65f * unit, StrokeCap.Round)
        fun ring(x: Float, y: Float, r: Float) = drawCircle(color, r * unit, p(x, y), style = stroke)
        fun rect(x: Float, y: Float, w: Float, h: Float) =
            drawRoundRect(color, p(x, y), Size(w * unit, h * unit), CornerRadius(2.6f * unit), style = stroke)
        fun path(vararg coords: Pair<Float, Float>, close: Boolean = false) {
            val path = Path()
            coords.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * unit, y * unit) else path.lineTo(x * unit, y * unit) }
            if (close) path.close()
            drawPath(path, color, style = stroke)
        }
        when (glyph) {
            GalleryGlyph.PHOTOS -> {
                rect(3f, 3.8f, 18f, 16.4f); ring(16.6f, 8.1f, 1.6f)
                path(4f to 17f, 9f to 11f, 13f to 15f, 16f to 12.5f, 20f to 17f)
            }
            GalleryGlyph.PEOPLE -> {
                ring(9f, 7.5f, 3f); ring(17.3f, 9.2f, 2.3f)
                drawArc(color, 180f, 180f, false, p(3f, 13f), Size(12f * unit, 10f * unit), style = stroke)
                drawArc(color, 205f, 155f, false, p(14f, 14f), Size(7f * unit, 8f * unit), style = stroke)
            }
            GalleryGlyph.ALBUMS -> { rect(3.5f, 7f, 17f, 14f); line(6f, 3.7f, 18f, 3.7f); line(7f, 12f, 17f, 12f); line(7f, 16f, 13f, 16f) }
            GalleryGlyph.SEARCH -> { ring(10f, 10f, 6.1f); line(14.7f, 14.7f, 20.4f, 20.4f) }
            GalleryGlyph.SETTINGS -> {
                line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f)
                drawCircle(color, 2.1f * unit, p(9f, 6f)); drawCircle(color, 2.1f * unit, p(15f, 12f))
                drawCircle(color, 2.1f * unit, p(10f, 18f))
            }
            GalleryGlyph.REFRESH -> {
                drawArc(color, -65f, 300f, false, p(4f, 4f), Size(16f * unit, 16f * unit), style = stroke)
                path(13.7f to 3f, 19.7f to 4.9f, 19.7f to 10.4f)
            }
            GalleryGlyph.BACK -> { line(20f, 12f, 5f, 12f); path(11f to 6f, 5f to 12f, 11f to 18f) }
            GalleryGlyph.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            GalleryGlyph.FAVORITE -> {
                val heart = Path().apply {
                    moveTo(12f * unit, 20f * unit)
                    cubicTo(2f * unit, 12f * unit, 1f * unit, 7f * unit, 6f * unit, 5f * unit)
                    cubicTo(9f * unit, 3.7f * unit, 11f * unit, 6f * unit, 12f * unit, 7.3f * unit)
                    cubicTo(13f * unit, 6f * unit, 15f * unit, 3.7f * unit, 18f * unit, 5f * unit)
                    cubicTo(23f * unit, 7f * unit, 22f * unit, 12f * unit, 12f * unit, 20f * unit)
                    close()
                }
                drawPath(heart, color, style = stroke)
            }
            GalleryGlyph.SHARE -> { ring(5f, 12f, 2.3f); ring(18f, 5.5f, 2.3f); ring(18f, 18.5f, 2.3f); line(7f, 11f, 15.8f, 6.6f); line(7f, 13f, 15.8f, 17.4f) }
            GalleryGlyph.INFO -> { ring(12f, 12f, 9f); drawCircle(color, 1f * unit, p(12f, 7.6f)); line(12f, 11f, 12f, 17f) }
            GalleryGlyph.CHECK -> path(5f to 12f, 10f to 17f, 19f to 7f)
        }
    }
}

@Composable
internal fun GalleryNavigation(current: GalleryTab, onSelect: (GalleryTab) -> Unit) {
    Surface(color = Color.White, shadowElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 5.dp, vertical = 7.dp)) {
            GalleryTab.entries.forEach { tab ->
                val selected = current == tab
                Column(Modifier.weight(1f).clip(RoundedCornerShape(15.dp)).clickable { onSelect(tab) }
                    .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.width(52.dp).height(31.dp).clip(RoundedCornerShape(13.dp))
                        .background(if (selected) GalleryTint else Color.Transparent),
                        contentAlignment = Alignment.Center) {
                        GalleryIcon(tab.glyph, if (selected) GalleryAccent else GalleryMuted)
                    }
                    Text(tab.title, color = if (selected) GalleryAccent else GalleryMuted, fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
internal fun GallerySettingRow(title: String, description: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = GalleryInk)
            Text(description, fontSize = 12.sp, color = GalleryMuted, lineHeight = 16.sp)
        }
        Switch(enabled, change)
    }
}

@Composable
internal fun GalleryConnect(vm: LibraryViewModel, onConnect: () -> Unit, onManual: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth().height(152.dp).clip(RoundedCornerShape(26.dp)).background(GalleryTint),
            contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(GalleryGlyph.PHOTOS, GalleryGlyph.PEOPLE, GalleryGlyph.ALBUMS).forEachIndexed { index, glyph ->
                    Box(Modifier.size(if (index == 1) 76.dp else 59.dp).clip(RoundedCornerShape(22.dp))
                        .background(Color.White), contentAlignment = Alignment.Center) {
                        GalleryIcon(glyph, GalleryAccent, if (index == 1) 38.dp else 29.dp)
                    }
                }
            }
        }
        Text("Your moments, connected.", color = GalleryInk, fontSize = 29.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text("Browse your device photos, rediscover people and organize memories in one familiar gallery.",
            color = GalleryMuted, fontSize = 15.sp, textAlign = TextAlign.Center, lineHeight = 21.sp)
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GallerySettingRow("Smart indexing", "Use local AI to classify your photos.", vm.autoIndex, vm::setAutoIndexEnabled)
                if (PhotoZestFeatureFlags.peopleGrouping) GallerySettingRow("People albums",
                    "Find and group faces privately on your device.", vm.autoPeople, vm::setAutoPeopleEnabled)
                Text("Choose full or selected photo access. No cloud photo upload, video access or write access is needed.",
                    color = GalleryMuted, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        Button(onClick = onConnect, modifier = Modifier.fillMaxWidth().height(49.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Connect photo library", fontWeight = FontWeight.Bold)
        }
        OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Text("Import individual photos or folders")
        }
        TextButton(onClick = onSettings) { Text("Manage permissions in Settings", fontSize = 12.sp) }
    }
}

@Composable
internal fun GalleryIndexStatus(vm: LibraryViewModel) {
    val total = vm.media.size
    if (total == 0) return
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(vm.message, color = GalleryInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("${vm.indexedCount} of $total indexed" +
                        if (vm.autoPeople) " · ${vm.faceIndexedCount} face-scanned" else "",
                        color = GalleryMuted, fontSize = 11.sp)
                }
                if (!vm.autoIndex) TextButton(onClick = { vm.setAutoIndexEnabled(true) }) { Text("Resume", fontSize = 12.sp) }
                else if (vm.working && vm.phase != LibraryPhase.LOADING)
                    TextButton(onClick = { vm.setAutoIndexEnabled(false) }) { Text("Pause", fontSize = 12.sp) }
                else if (vm.failedCount > 0)
                    TextButton(onClick = vm::retryFailures) { Text("Retry", fontSize = 12.sp) }
                else if (vm.autoPeople && vm.faceIndexedCount < total)
                    TextButton(onClick = vm::refresh) { Text("Retry", fontSize = 12.sp) }
            }
            if (vm.phase == LibraryPhase.MATCHING) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
            else if (vm.working || vm.indexedCount < total) LinearProgressIndicator(
                progress = { ((if (vm.autoPeople) vm.faceIndexedCount else vm.indexedCount).toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp))
        }
    }
}

@Composable
internal fun GalleryLibraryHeader(vm: LibraryViewModel, onManual: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("All photos", color = GalleryInk, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("${vm.media.size} photos on this device", color = GalleryMuted, fontSize = 12.sp)
            }
            OutlinedButton(onClick = onManual, shape = RoundedCornerShape(13.dp)) {
                Text("Import", fontSize = 12.sp)
            }
        }
        GalleryIndexStatus(vm)
    }
}

private fun dayLabel(value: String?): String {
    val date = value?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return "Unknown date"
    return when (date) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault()))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GalleryPhotoGrid(
    photos: List<LibraryMedia>, selected: Set<String>, onClick: (LibraryMedia) -> Unit,
    onLongClick: (LibraryMedia) -> Unit, chronological: Boolean, empty: String,
    modifier: Modifier = Modifier, header: @Composable () -> Unit = {}
) {
    val groups = remember(photos, chronological) {
        if (chronological) photos.groupBy { it.date } else mapOf(null to photos)
    }
    LazyVerticalGrid(columns = GridCells.Adaptive(110.dp), modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 5.dp, end = 5.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        if (photos.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                Text(empty, color = GalleryMuted, textAlign = TextAlign.Center, fontSize = 14.sp)
            }
        }
        for ((day, dayPhotos) in groups) {
            if (chronological) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(dayLabel(day), Modifier.padding(start = 12.dp, top = 9.dp, bottom = 5.dp),
                    color = GalleryInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            items(dayPhotos, key = { "${it.id}:${it.version}" }) { item ->
                val checked = item.id in selected
                Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(7.dp))
                    .combinedClickable(onClick = { onClick(item) }, onLongClick = { onLongClick(item) })
                    .semantics { contentDescription = item.source.name }
                    .then(if (checked) Modifier.border(3.dp, GalleryAccent, RoundedCornerShape(7.dp)) else Modifier)) {
                    PhotoThumbnail(item.source.uri, Modifier.fillMaxSize())
                    if (selected.isNotEmpty()) Box(Modifier.padding(6.dp).align(Alignment.TopEnd)
                        .size(24.dp).clip(CircleShape)
                        .background(if (checked) GalleryAccent else Color.Black.copy(alpha = .32f))
                        .border(1.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        if (checked) GalleryIcon(GalleryGlyph.CHECK, Color.White, 17.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun GalleryPeopleTab(vm: LibraryViewModel, combining: Boolean, selected: Set<Int>,
                             onCombine: () -> Unit, onSelect: (Int) -> Unit) {
    val media = remember(vm.media) { vm.media.associateBy { it.id } }
    LazyVerticalGrid(columns = GridCells.Adaptive(108.dp), modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(13.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("People albums", fontSize = 24.sp, color = GalleryInk, fontWeight = FontWeight.Bold)
                        Text("${vm.people.size} groups · Add a name to find them again", color = GalleryMuted, fontSize = 12.sp)
                    }
                }
                GalleryIndexStatus(vm)
                if (!combining && vm.people.size >= 2)
                    OutlinedButton(onClick = onCombine, modifier = Modifier.fillMaxWidth()) { Text("Combine people") }
                if (!vm.autoPeople)
                    Button(onClick = { vm.setAutoPeopleEnabled(true); if (!vm.autoIndex) vm.setAutoIndexEnabled(true) },
                        modifier = Modifier.fillMaxWidth()) { Text("Find people") }
            }
        }
        if (vm.people.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text(if (vm.working && vm.autoPeople) "People albums appear after the first batch of face matches."
                else "No groups yet. Turn on People indexing to find faces privately.",
                Modifier.padding(16.dp), color = GalleryMuted, textAlign = TextAlign.Center)
        }
        items(vm.people, key = { it.id }) { group ->
            val cover = group.photos.entries.firstOrNull { it.key in media }
            val checked = group.id in selected
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(if (checked) GalleryTint else Color.White)
                .then(if (checked) Modifier.border(2.dp, GalleryAccent, RoundedCornerShape(18.dp)) else Modifier)
                .clickable { onSelect(group.id) }.padding(horizontal = 4.dp, vertical = 13.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    if (cover != null) key(media[cover.key]?.version) {
                        FaceCover(media[cover.key]?.source?.uri, cover.value, 85.dp)
                    } else Box(Modifier.size(85.dp).clip(CircleShape).background(GalleryTint), contentAlignment = Alignment.Center) {
                        GalleryIcon(GalleryGlyph.PEOPLE, GalleryAccent, 36.dp)
                    }
                    if (combining) Box(Modifier.size(22.dp).clip(CircleShape)
                        .background(if (checked) GalleryAccent else Color.White)
                        .border(1.dp, GalleryAccent, CircleShape), contentAlignment = Alignment.Center) {
                        if (checked) GalleryIcon(GalleryGlyph.CHECK, Color.White, 16.dp)
                    }
                }
                Text(group.label, fontWeight = FontWeight.SemiBold, color = GalleryInk,
                    overflow = TextOverflow.Ellipsis, maxLines = 1, fontSize = 13.sp)
                Text("${group.photos.size} photos", color = GalleryMuted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun CollectionTile(name: String, count: Int, cover: LibraryMedia?, icon: GalleryGlyph, onClick: () -> Unit) {
    Card(onClick = onClick, shape = RoundedCornerShape(17.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Box(Modifier.fillMaxWidth().height(105.dp).background(GalleryTint), contentAlignment = Alignment.Center) {
            if (cover != null) key(cover.version) { PhotoThumbnail(cover.source.uri, Modifier.fillMaxSize()) }
            else GalleryIcon(icon, GalleryAccent, 38.dp)
        }
        Column(Modifier.padding(10.dp)) {
            Text(name, color = GalleryInk, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$count photos", color = GalleryMuted, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun GalleryCollectionsTab(vm: LibraryViewModel, onOpen: (String) -> Unit, onManual: () -> Unit) {
    val buckets = remember(vm.media) { vm.media.groupBy { it.bucketId }.values.sortedByDescending { it.size } }
    val favorites = remember(vm.media, vm.favorites) { vm.media.filter { it.id in vm.favorites } }
    val smart = remember(vm.revision, vm.media) {
        vm.media.mapNotNull { media -> vm.entries[media.id]?.analysis?.category?.let { it to media } }
            .groupBy({ it.first }, { it.second }).entries.sortedByDescending { it.value.size }
    }
    LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text("Collections", color = GalleryInk, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("Keep memories close, without creating copies.", fontSize = 12.sp, color = GalleryMuted)
            }
        }
        item { CollectionTile("Favorites", favorites.size, favorites.firstOrNull(), GalleryGlyph.FAVORITE) { onOpen("favorites") } }
        item {
            Card(onClick = onManual, colors = CardDefaults.cardColors(containerColor = GalleryTint),
                shape = RoundedCornerShape(17.dp)) {
                Column(Modifier.fillMaxWidth().height(154.dp).padding(13.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    GalleryIcon(GalleryGlyph.ALBUMS, GalleryAccent, 35.dp)
                    Column {
                        Text("Import & organize", fontWeight = FontWeight.SemiBold, color = GalleryInk)
                        Text("Sort folders or selected photos", fontSize = 11.sp, color = GalleryMuted)
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Device albums", color = GalleryInk, fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.padding(top = 8.dp))
        }
        items(buckets, key = { "bucket:${it.first().bucketId}" }) { album ->
            CollectionTile(album.first().bucketName, album.size, album.first(), GalleryGlyph.ALBUMS) {
                onOpen("bucket:${album.first().bucketId}")
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Smart collections", color = GalleryInk, fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (smart.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Collections appear as photos are indexed.", color = GalleryMuted)
        }
        items(smart, key = { "category:${it.key.name}" }) { album ->
            CollectionTile(album.key.display, album.value.size, album.value.first(), GalleryGlyph.PHOTOS) {
                onOpen("category:${album.key.name}")
            }
        }
    }
}

@Composable
internal fun GallerySearchTab(vm: LibraryViewModel, selected: Set<String>, onSelect: (LibraryMedia) -> Unit,
                              onOpen: (LibraryMedia, List<LibraryMedia>) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<Category?>(null) }
    var personId by rememberSaveable { mutableStateOf<Int?>(null) }
    var month by rememberSaveable { mutableStateOf<String?>(null) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val query = remember(text, category, month) { PhotoQuery(category = category, month = month, text = text) }
    val active = text.isNotBlank() || category != null || personId != null || month != null
    val people = vm.people
    val library = vm.media
    val revision = vm.revision
    var results by remember(query, personId, revision, people, library) { mutableStateOf<List<LibraryMedia>>(emptyList()) }
    var searching by remember(query, personId, revision, people, library) { mutableStateOf(active) }
    LaunchedEffect(query, personId, revision, people, library) {
        if (!active) return@LaunchedEffect
        val catalog = vm.entries.toMap()
        delay(90)
        results = withContext(Dispatchers.Default) {
            val membership = personId?.let { id -> people.firstOrNull { it.id == id }?.photos?.keys.orEmpty() }
            val names = HashMap<String, MutableList<String>>()
            if (query.term.isNotEmpty()) people.forEach { person ->
                person.photos.keys.forEach { id -> names.getOrPut(id) { mutableListOf() }.add(person.label) }
            }
            library.filter { media ->
                ensureActive()
                val entry = catalog[media.id]
                (membership == null || media.id in membership) &&
                    (query.category == null || entry?.analysis != null) &&
                    (entry?.photo ?: media.placeholder()).searchDocument.matches(query, names[media.id].orEmpty())
            }
        }
        searching = false
    }
    val months = remember(library) { library.mapNotNull { it.capturedAt?.take(7) }.distinct().take(18) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Find a memory", color = GalleryInk, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(text, { text = it.take(100) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                leadingIcon = { GalleryIcon(GalleryGlyph.SEARCH, GalleryAccent) },
                trailingIcon = { if (text.isNotEmpty()) IconButton(onClick = { text = "" }) { GalleryIcon(GalleryGlyph.CLOSE, GalleryMuted) } },
                placeholder = { Text("Name, place, tag or filename…", fontSize = 13.sp) },
                shape = RoundedCornerShape(17.dp),
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Private on-device search", color = GalleryMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { showFilters = !showFilters }) { Text(if (showFilters) "Hide filters" else "Filters") }
                if (active) TextButton(onClick = { text = ""; category = null; personId = null; month = null }) { Text("Clear") }
            }
            if (showFilters || !active) {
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
                        FilterChip(value == month, { month = if (value == month) null else value },
                            label = { Text(runCatching { YearMonth.parse(value).format(DateTimeFormatter.ofPattern("MMM yyyy")) }.getOrDefault(value)) })
                    }
                }
            }
        }
        if (active) {
            Text(if (searching) "Searching…" else "${results.size} photos", Modifier.padding(horizontal = 18.dp, vertical = 3.dp),
                color = GalleryMuted, fontSize = 12.sp)
            GalleryPhotoGrid(results, selected, { onOpen(it, results) }, onSelect, false,
                if (searching) "Searching your library…" else "No photos match these filters.",
                Modifier.weight(1f))
        } else Box(Modifier.fillMaxSize().padding(22.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                GalleryIcon(GalleryGlyph.SEARCH, GalleryAccent, 35.dp)
                Text("Search by a name, album, month or scene", textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, color = GalleryInk)
                Text("Smart results improve as your private catalog is indexed.", textAlign = TextAlign.Center, color = GalleryMuted, fontSize = 12.sp)
            }
        }
    }
}
