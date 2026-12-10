package com.aetherexa.photoflow

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.PeopleMatchMode
import com.aetherexa.photoflow.core.PhotoZestFeatureFlags
import com.aetherexa.photoflow.core.ScreenshotSignals
import com.aetherexa.photoflow.core.matchingPeoplePhotoIds
import com.aetherexa.photoflow.data.DeviceLibrary
import com.aetherexa.photoflow.data.LibraryAccess
import com.aetherexa.photoflow.data.LibraryMedia

internal val GalleryBackground = Color(0xFFF8F7FA)
internal val GalleryInk = Color(0xFF252439)
internal val GalleryMuted = Color(0xFF727184)
internal val GalleryAccent = Color(0xFF6751C4)
internal val GalleryTint = Color(0xFFECE7FA)
internal val GalleryLine = Color(0xFFE9E6EE)

internal enum class GalleryTab(val title: String, val glyph: GalleryGlyph) {
    PHOTOS("Photos", GalleryGlyph.PHOTOS),
    PEOPLE("People", GalleryGlyph.PEOPLE),
    COLLECTIONS("Collections", GalleryGlyph.ALBUMS),
    SEARCH("Search", GalleryGlyph.SEARCH)
}

@Composable
internal fun PhotoZestShell() {
    if (!PhotoZestFeatureFlags.libraryGallery) {
        PhotoFlowScreen()
        return
    }
    var manual by rememberSaveable { mutableStateOf(false) }
    val library: LibraryViewModel = viewModel(key = "device-library")
    val imports: PhotoFlowViewModel = viewModel(key = "manual-imports")
    if (manual) {
        BackHandler(enabled = !imports.isBusy) { manual = false }
        Column(Modifier.fillMaxSize().background(GalleryBackground)) {
            Row(Modifier.statusBarsPadding().fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { manual = false }, enabled = !imports.isBusy) {
                    GalleryIcon(GalleryGlyph.BACK, GalleryAccent)
                    Spacer(Modifier.width(6.dp)); Text("Gallery")
                }
                Text("Import & organize", fontWeight = FontWeight.SemiBold, color = GalleryInk)
            }
            Box(Modifier.weight(1f)) { PhotoFlowScreen(imports) }
        }
    } else {
        DeviceGalleryScreen(library) { manual = true }
    }
}

private fun Context.hostActivity(): ComponentActivity? {
    var context: Context = this
    while (context is ContextWrapper) {
        if (context is ComponentActivity) return context
        val base = context.baseContext
        if (base === context) break
        context = base
    }
    return context as? ComponentActivity
}

@Composable
private fun LibraryLifecycle(vm: LibraryViewModel) {
    val context = LocalContext.current
    val activity = context.hostActivity()
    DisposableEffect(activity, vm) {
        if (activity == null) {
            vm.enter()
            onDispose { vm.leave() }
        } else {
            var resumed = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        if (!resumed) { resumed = true; vm.enter() }
                    }
                    Lifecycle.Event.ON_PAUSE -> resumed = false
                    Lifecycle.Event.ON_STOP -> vm.leave()
                    else -> Unit
                }
            }
            activity.lifecycle.addObserver(observer)
            if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !resumed) {
                resumed = true
                vm.enter()
            }
            onDispose { activity.lifecycle.removeObserver(observer); vm.leave() }
        }
    }
    val grant = vm.access
    DisposableEffect(grant, context, vm) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { vm.contentChanged() }
        }
        val registered = grant != LibraryAccess.NONE && runCatching {
            context.contentResolver.registerContentObserver(DeviceLibrary.uri, true, observer)
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }
}

@Composable
private fun DeviceGalleryScreen(vm: LibraryViewModel, onManualImport: () -> Unit) {
    LibraryLifecycle(vm)
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refresh()
    }
    val requestAccess = { permission.launch(DeviceLibrary.permissions()) }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        vm.finishExport(it)
    }

    var tab by rememberSaveable { mutableStateOf(GalleryTab.PHOTOS) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var combining by rememberSaveable { mutableStateOf(false) }
    var peopleIds by rememberSaveable { mutableStateOf(intArrayOf()) }
    var matchMode by rememberSaveable { mutableStateOf(PeopleMatchMode.ALL) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var viewer by remember { mutableStateOf<Pair<List<LibraryMedia>, String>?>(null) }
    var renameId by rememberSaveable { mutableStateOf<Int?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var clearPeople by remember { mutableStateOf(false) }
    var shareConfirmation by remember { mutableStateOf<Pair<Set<String>, Boolean>?>(null) }

    val accessible = vm.access != LibraryAccess.NONE
    val personId = album?.takeIf { it.startsWith("person:") }?.substringAfter(':')?.toIntOrNull()
    val person = vm.people.firstOrNull { it.id == personId }
    val albumIds = remember(album, vm.media, vm.favorites, vm.revision, vm.people, peopleIds, matchMode) {
        when {
            album == "favorites" -> vm.favorites
            album == "combined" -> matchingPeoplePhotoIds(vm.people, peopleIds.toSet(), matchMode)
            personId != null -> person?.photos?.keys.orEmpty()
            album?.startsWith("bucket:") == true -> vm.media.filter { it.bucketId == album?.substringAfter(':') }.map { it.id }.toSet()
            album?.startsWith("category:") == true -> vm.media.filter {
                vm.entries[it.id]?.analysis?.category?.name == album?.substringAfter(':')
            }.map { it.id }.toSet()
            else -> emptySet()
        }
    }
    val albumItems = remember(vm.media, albumIds) { vm.media.filter { it.id in albumIds } }
    val albumTitle = when {
        album == "favorites" -> "Favorites"
        album == "combined" -> "Together"
        personId != null -> person?.label ?: "Person"
        album?.startsWith("bucket:") == true -> albumItems.firstOrNull()?.bucketName ?: "Device album"
        album?.startsWith("category:") == true -> Category.entries.firstOrNull { it.name == album?.substringAfter(':') }?.display ?: "Smart collection"
        else -> tab.title
    }
    val selected = remember(selection, vm.media) {
        if (selection.isEmpty()) emptySet() else vm.media.asSequence().map { it.id }.filter { it in selection }.toSet()
    }
    val canShare = selected.isNotEmpty() && accessible
    fun back() {
        when {
            viewer != null -> viewer = null
            selection.isNotEmpty() -> selection = emptySet()
            album != null -> { album = null; combining = false; peopleIds = intArrayOf() }
            combining -> { combining = false; peopleIds = intArrayOf() }
            tab != GalleryTab.PHOTOS -> tab = GalleryTab.PHOTOS
        }
    }
    BackHandler(enabled = viewer != null || album != null || selection.isNotEmpty() || combining || tab != GalleryTab.PHOTOS,
        onBack = ::back)

    // Never keep an open viewer/selection after a fresh permission snapshot removes its media.
    LaunchedEffect(vm.media) {
        selection = selected
        viewer?.let { (items, id) ->
            val versions = vm.media.associate { it.id to it.version }
            val remaining = items.filter { versions[it.id] == it.version }
            if (remaining.none { it.id == id }) viewer = null
            else viewer = remaining to id
        }
    }

    fun transfer(ids: Set<String>, zip: Boolean) {
        val items = vm.currentItems(ids)
        if (items.isEmpty()) {
            Toast.makeText(context, "Choose accessible photos first.", Toast.LENGTH_SHORT).show()
            return
        }
        val filtered = items.map { it.id }.toSet()
        if (items.any { vm.entries[it.id]?.photo?.payment != null ||
                    vm.entries[it.id]?.photo?.category == Category.SCREENSHOTS ||
                    ScreenshotSignals.namedScreenshot(it.source.name) }) {
            shareConfirmation = filtered to zip
            return
        }
        if (zip) {
            if (vm.prepareExport(filtered)) {
                try { zipPicker.launch("PhotoZest-Photos.zip") }
                catch (_: Exception) { vm.finishExport(null) }
            }
        } else if (!sharePhotoUris(context, items.map { it.source.uri })) {
            Toast.makeText(context, "Couldn't share this set. Export a ZIP instead.", Toast.LENGTH_LONG).show()
        }
    }
    fun open(item: LibraryMedia, items: List<LibraryMedia>) {
        if (selection.isNotEmpty()) selection = if (item.id in selection) selection - item.id else selection + item.id
        else viewer = items to item.id
    }
    val selectItem: (LibraryMedia) -> Unit = { item ->
        selection = if (item.id in selection) selection - item.id else selection + item.id
    }

    Scaffold(
        containerColor = GalleryBackground,
        topBar = {
            Column(Modifier.fillMaxWidth().background(GalleryBackground).statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (album != null || selected.isNotEmpty() || combining) {
                        IconButton(onClick = ::back) { GalleryIcon(GalleryGlyph.BACK, GalleryInk) }
                    }
                    Column(Modifier.weight(1f).padding(start = if (album == null && selected.isEmpty() && !combining) 6.dp else 0.dp)) {
                        Text(if (selected.isNotEmpty()) "${selected.size} selected" else if (album != null) albumTitle
                            else if (combining) "Choose people" else "PhotoZest",
                            fontSize = 24.sp, fontWeight = FontWeight.Bold, color = GalleryInk, maxLines = 1)
                        Text(if (album != null) "${albumItems.size} photos" else if (combining) "Build a shared-person album"
                            else "Your private photo library", color = GalleryMuted, fontSize = 11.sp, maxLines = 1)
                    }
                    if (selected.isNotEmpty()) {
                        TextButton(onClick = { transfer(selected, false) }, enabled = canShare) { Text("Share") }
                        TextButton(onClick = { transfer(selected, true) }, enabled = canShare && !vm.exporting) { Text("ZIP") }
                    } else {
                        IconButton(onClick = { vm.refresh() }, enabled = accessible) {
                            GalleryIcon(GalleryGlyph.REFRESH, GalleryAccent)
                        }
                        IconButton(onClick = { showSettings = true }) {
                            GalleryIcon(GalleryGlyph.SETTINGS, GalleryAccent)
                        }
                    }
                }
                if (vm.access == LibraryAccess.SELECTED) {
                    Row(Modifier.fillMaxWidth().background(GalleryTint).padding(start = 18.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Selected-photo access", color = GalleryInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = requestAccess) { Text("Manage access", fontSize = 11.sp) }
                    }
                }
            }
        },
        bottomBar = {
            if (selected.isEmpty() && album == null && !combining) GalleryNavigation(tab) {
                tab = it; selection = emptySet(); album = null; combining = false
            }
            else if (combining && album == null) {
                Surface(color = Color.White) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${peopleIds.size} selected", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Button(enabled = peopleIds.size >= 2, onClick = { album = "combined" }) { Text("View photos") }
                    }
                }
            }
        }
    ) { inset ->
        Box(Modifier.fillMaxSize().padding(inset)) {
            when {
                !accessible -> GalleryConnect(vm, requestAccess, onManualImport) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}")))
                }
                vm.phase == LibraryPhase.LOADING && vm.media.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = GalleryAccent)
                    Spacer(Modifier.height(12.dp)); Text(vm.message, color = GalleryMuted)
                }
                album != null -> GalleryPhotoGrid(albumItems, selected, onClick = { open(it, albumItems) },
                    onLongClick = selectItem, chronological = true, empty = "No accessible photos in this album.") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp)) {
                        if (album == "combined") {
                            Text(vm.people.filter { it.id in peopleIds }.joinToString(" + ") { it.label },
                                color = GalleryInk, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(matchMode == PeopleMatchMode.ALL, { matchMode = PeopleMatchMode.ALL },
                                    label = { Text("Everyone together") })
                                FilterChip(matchMode == PeopleMatchMode.ANY, { matchMode = PeopleMatchMode.ANY },
                                    label = { Text("Any selected") })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (personId != null && person != null) OutlinedButton(
                                onClick = { renameId = personId }, enabled = vm.canEditPeople) { Text("Edit name") }
                            Button(onClick = { transfer(albumIds, false) }, enabled = albumItems.isNotEmpty()) { Text("Share album") }
                            OutlinedButton(onClick = { transfer(albumIds, true) },
                                enabled = albumItems.isNotEmpty() && !vm.exporting) { Text("ZIP") }
                        }
                    }
                }
                tab == GalleryTab.PHOTOS -> GalleryPhotoGrid(vm.media, selected,
                    onClick = { open(it, vm.media) }, onLongClick = selectItem, chronological = true,
                    empty = if (vm.phase == LibraryPhase.ERROR) vm.message else "No photos in your current library access.") {
                    GalleryLibraryHeader(vm, onManualImport)
                }
                tab == GalleryTab.PEOPLE -> GalleryPeopleTab(vm, combining, peopleIds.toSet(),
                    onCombine = { combining = true; peopleIds = intArrayOf(); matchMode = PeopleMatchMode.ALL },
                    onSelect = { id ->
                        if (combining) peopleIds = if (id in peopleIds) peopleIds.filter { it != id }.toIntArray()
                        else peopleIds + id
                        else album = "person:$id"
                    })
                tab == GalleryTab.COLLECTIONS -> GalleryCollectionsTab(vm, onOpen = { album = it }, onManualImport)
                tab == GalleryTab.SEARCH -> GallerySearchTab(vm, selected, onSelect = selectItem,
                    onOpen = { photo, items -> open(photo, items) })
            }
        }
    }

    viewer?.let { (items, id) ->
        GalleryViewer(vm, items, id, personId, onDismiss = { viewer = null },
            onShare = { transfer(setOf(it.id), false) })
    }
    renameId?.let { id ->
        vm.people.firstOrNull { it.id == id }?.let { group ->
            var name by rememberSaveable(id) { mutableStateOf(group.name) }
            AlertDialog(onDismissRequest = { renameId = null }, title = { Text("Name this person") },
                text = { OutlinedTextField(name, { name = it.take(48) }, singleLine = true,
                    label = { Text("Name") }) },
                confirmButton = { Button(onClick = { vm.renamePerson(id, name); renameId = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { renameId = null }) { Text("Cancel") } })
        }
    }
    if (showSettings) AlertDialog(onDismissRequest = { showSettings = false },
        title = { Text("Library settings") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                GallerySettingRow("Smart indexing", "Analyze new photos on your device while the app is open.",
                    vm.autoIndex, vm::setAutoIndexEnabled)
                if (PhotoZestFeatureFlags.peopleGrouping) GallerySettingRow(
                    "Find people automatically", "Face data stays in PhotoZest's private catalog.",
                    vm.autoPeople, vm::setAutoPeopleEnabled)
                TextButton(onClick = { showSettings = false; requestAccess() }) { Text("Manage photo access") }
                TextButton(onClick = { showSettings = false; onManualImport() }) { Text("Manual import & organize") }
                if (vm.people.isNotEmpty() || vm.faceIndexedCount > 0) TextButton(
                    onClick = { showSettings = false; clearPeople = true }) { Text("Clear private face data") }
            }
        }, confirmButton = { Button(onClick = { showSettings = false }) { Text("Done") } })
    if (clearPeople) AlertDialog(onDismissRequest = { clearPeople = false },
        title = { Text("Clear People data?") },
        text = { Text("Saved face embeddings, labels and match corrections will be removed from PhotoZest. Your photos will remain in the device library. Automatic People indexing will be switched off.") },
        confirmButton = { Button(onClick = { vm.clearPeople(); clearPeople = false; album = null }) { Text("Clear data") } },
        dismissButton = { TextButton(onClick = { clearPeople = false }) { Text("Cancel") } })
    shareConfirmation?.let { (ids, zip) ->
        AlertDialog(onDismissRequest = { shareConfirmation = null },
            title = { Text("Share original screenshots?") },
            text = { Text("Original screenshots may contain personal or transaction information. Review them before continuing.") },
            confirmButton = { Button(onClick = {
                shareConfirmation = null
                val safe = vm.currentItems(ids)
                if (zip) {
                    if (vm.prepareExport(safe.map { it.id }.toSet())) try { zipPicker.launch("PhotoZest-Photos.zip") }
                        catch (_: Exception) { vm.finishExport(null) }
                } else sharePhotoUris(context, safe.map { it.source.uri })
            }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { shareConfirmation = null }) { Text("Cancel") } })
    }
    val export = vm.export
    if (export is PeopleExport.Saving) AlertDialog(onDismissRequest = {},
        title = { Text("Exporting originals") },
        text = { Column {
            Text("${export.completed} of ${export.total} photos")
            LinearProgressIndicator(progress = { export.completed.toFloat() / export.total.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth())
        } }, confirmButton = { TextButton(onClick = vm::cancelExport) { Text("Cancel") } })
    LaunchedEffect(export) {
        if (export is PeopleExport.Saved) Toast.makeText(context, "ZIP saved: ${export.count} photos", Toast.LENGTH_LONG).show()
        if (export is PeopleExport.Failed) Toast.makeText(context, export.message, Toast.LENGTH_LONG).show()
    }
}
