package com.aetherexa.photoflow

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aetherexa.photoflow.core.FaceRegion
import com.aetherexa.photoflow.core.PeopleMatchMode
import com.aetherexa.photoflow.core.PersonGroup
import com.aetherexa.photoflow.core.matchingPeoplePhotoIds
import com.aetherexa.photoflow.data.PhotoItem
import com.aetherexa.photoflow.data.Thumbnails
import kotlin.math.roundToInt

private enum class PeoplePage { DIRECTORY, PICK_PEOPLE, PHOTOS }

private data class PhotoTransfer(val label: String, val perform: () -> Unit)

@Composable
internal fun PeopleScreen(
    vm: PhotoFlowViewModel,
    photos: List<PhotoItem>,
    onClose: () -> Unit,
    onExport: (List<PhotoItem>) -> Unit
) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(PeoplePage.DIRECTORY) }
    var selectedIds by rememberSaveable { mutableStateOf(intArrayOf()) }
    var mode by rememberSaveable { mutableStateOf(PeopleMatchMode.ALL) }
    var namingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var openPhotoId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var transfer by remember { mutableStateOf<PhotoTransfer?>(null) }

    val scan = vm.peopleScan
    val groups = (scan as? PeopleScan.Ready)?.groups.orEmpty()
    val photoById = remember(photos) { photos.associateBy { it.originUri.toString() } }
    val selected = remember(selectedIds) { selectedIds.toSet() }
    val selectedPeople = remember(groups, selected) { groups.filter { it.id in selected } }
    val singlePerson = if (selected.size == 1) selectedPeople.singleOrNull() else null
    val albumPhotos = remember(groups, selected, mode, photoById) {
        matchingPeoplePhotoIds(groups, selected, mode).mapNotNull(photoById::get)
            .distinctBy { it.source.uri }
            .sortedWith(compareByDescending<PhotoItem> { it.metadata.capturedAt.orEmpty() }
                .thenBy { it.source.name })
    }
    val choosing = page == PeoplePage.PICK_PEOPLE
    val inAlbum = page == PeoplePage.PHOTOS

    fun back() {
        when {
            inAlbum && selected.size > 1 -> page = PeoplePage.PICK_PEOPLE
            page != PeoplePage.DIRECTORY -> {
                selectedIds = intArrayOf()
                page = PeoplePage.DIRECTORY
            }
            else -> onClose()
        }
    }
    BackHandler(onBack = ::back)

    fun transferPhotos(label: String, action: () -> Unit) {
        if (albumPhotos.any { it.payment != null }) transfer = PhotoTransfer(label, action)
        else action()
    }
    val title = when (page) {
        PeoplePage.DIRECTORY -> "People"
        PeoplePage.PICK_PEOPLE -> "Select people"
        PeoplePage.PHOTOS -> singlePerson?.label ?: "Combined photos"
    }
    Scaffold(
        topBar = {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = ::back) { Text("Back") }
                Text(title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge)
                if (inAlbum && singlePerson != null) {
                    TextButton(onClick = { namingId = singlePerson.id }, enabled = !vm.isBusy) {
                        Text("Edit name")
                    }
                }
                if (page == PeoplePage.DIRECTORY && groups.size > 1) {
                    TextButton(onClick = {
                        selectedIds = intArrayOf()
                        mode = PeopleMatchMode.ALL
                        page = PeoplePage.PICK_PEOPLE
                    }) { Text("Combine people") }
                }
            }
        },
        bottomBar = {
            when (page) {
                PeoplePage.DIRECTORY -> Unit
                PeoplePage.PICK_PEOPLE -> {
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                            .navigationBarsPadding().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${selectedPeople.size} selected")
                        Button(
                            onClick = { page = PeoplePage.PHOTOS },
                            enabled = selectedPeople.size >= 2 && selectedPeople.size == selected.size
                        ) { Text("View photos") }
                    }
                }
                PeoplePage.PHOTOS -> {
                    AlbumActions(
                        vm = vm,
                        enabled = albumPhotos.isNotEmpty() && !vm.isBusy,
                        onShare = {
                            transferPhotos("Share photos") {
                                if (!sharePhotoUris(context, albumPhotos.map { it.source.uri })) {
                                    Toast.makeText(context, "Couldn't share this set. Try exporting a ZIP.",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        onExport = { transferPhotos("Export ZIP") { onExport(albumPhotos) } }
                    )
                }
            }
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            when (scan) {
                PeopleScan.Idle -> {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (vm.isBusy) "People detection starts after the photo import." else
                            "Find faces in this import. Names and groups are kept for this session.")
                        Button(onClick = vm::findPeople, enabled = !vm.isBusy) { Text("Scan photos") }
                    }
                }
                is PeopleScan.Running -> {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (scan.completed == scan.total) "Matching people across photos…"
                            else "Finding people on this device · ${scan.completed} of ${scan.total} photos")
                        LinearProgressIndicator(progress = { scan.completed.toFloat() / scan.total },
                            modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = vm::cancelPeopleScan) { Text("Cancel scan") }
                    }
                }
                is PeopleScan.Failed -> {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("PhotoZest couldn't finish finding people.")
                        Button(onClick = vm::findPeople, enabled = !vm.isBusy) { Text("Try again") }
                    }
                }
                is PeopleScan.Ready -> {
                    if (inAlbum) {
                        if (selected.size > 1) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(selectedPeople.joinToString(", ") { it.label },
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = mode == PeopleMatchMode.ALL,
                                        onClick = { mode = PeopleMatchMode.ALL },
                                        label = { Text("All selected") }, enabled = !vm.isBusy)
                                    FilterChip(selected = mode == PeopleMatchMode.ANY,
                                        onClick = { mode = PeopleMatchMode.ANY },
                                        label = { Text("Any selected") }, enabled = !vm.isBusy)
                                }
                            }
                        }
                        Text(photoCount(albumPhotos.size), modifier = Modifier.padding(16.dp, 6.dp),
                            style = MaterialTheme.typography.titleMedium)
                        if (albumPhotos.isEmpty()) {
                            Text(if (selectedPeople.size != selected.size) "This selection contains a group that is no longer available." else
                                "No photos match this selection.", Modifier.padding(16.dp))
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                contentPadding = PaddingValues(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(albumPhotos, key = { it.originUri.toString() }) { photo ->
                                    PhotoThumbnail(photo.source.uri, Modifier.fillMaxWidth().aspectRatio(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(role = Role.Button) { openPhotoId = photo.originUri.toString() }
                                        .semantics { contentDescription = photo.source.name })
                                }
                            }
                        }
                    } else {
                        if (groups.isEmpty()) {
                            Text("No people found in this import.", Modifier.padding(16.dp))
                        }
                        if (scan.unreadable > 0) {
                            Text("${scan.unreadable} photos couldn't be opened.",
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            items(groups, key = { it.id }) { person ->
                                val cover = person.photos.entries.first()
                                val checked = person.id in selected
                                val interaction = if (choosing) Modifier.toggleable(checked, role = Role.Checkbox) {
                                    selectedIds = if (it) selectedIds + person.id
                                        else selectedIds.filterNot { id -> id == person.id }.toIntArray()
                                } else Modifier.clickable(role = Role.Button) {
                                    selectedIds = intArrayOf(person.id)
                                    page = PeoplePage.PHOTOS
                                }
                                Row(
                                    Modifier.fillMaxWidth().then(interaction).padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    FaceCover(photoById[cover.key]?.source?.uri, cover.value)
                                    Column(Modifier.weight(1f)) {
                                        Text(person.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.titleMedium)
                                        Text(photoCount(person.photos.size), style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (choosing) Checkbox(checked = checked, onCheckedChange = null)
                                }
                            }
                            if (!choosing && groups.isNotEmpty()) {
                                item {
                                    TextButton(onClick = { confirmClear = true }, enabled = !vm.isBusy) {
                                        Text("Clear people groups")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    groups.firstOrNull { it.id == namingId }?.let { person ->
        var name by rememberSaveable(person.id) { mutableStateOf(person.name) }
        AlertDialog(
            onDismissRequest = { namingId = null },
            title = { Text("Edit name") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it.take(48) }, singleLine = true,
                    label = { Text("Name") }, placeholder = { Text("Person ${person.id}") })
            },
            confirmButton = {
                Button(onClick = {
                    vm.renamePerson(person.id, name)
                    namingId = null
                }) { Text("Save name") }
            },
            dismissButton = { TextButton(onClick = { namingId = null }) { Text("Cancel") } }
        )
    }
    openPhotoId?.let(photoById::get)?.let { photo ->
        ReviewDialog(vm, photo, onDismiss = { openPhotoId = null })
    }
    transfer?.let { action ->
        AlertDialog(
            onDismissRequest = { transfer = null },
            title = { Text("Include payment screenshots?") },
            text = { Text("The originals include payment screenshots that may show personal and transaction details.") },
            confirmButton = {
                Button(onClick = {
                    transfer = null
                    action.perform()
                }) { Text(action.label) }
            },
            dismissButton = { TextButton(onClick = { transfer = null }) { Text("Cancel") } }
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear people groups?") },
            text = { Text("Groups and names for this import will be removed.") },
            confirmButton = {
                Button(onClick = { vm.clearPeople(); confirmClear = false }) { Text("Clear groups") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AlbumActions(
    vm: PhotoFlowViewModel, enabled: Boolean, onShare: () -> Unit, onExport: () -> Unit
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val export = vm.peopleExport) {
            PeopleExport.Idle -> Unit
            is PeopleExport.Saving -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Exporting ${export.completed} of ${export.total} photos",
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::cancelPeopleExport) { Text("Cancel") }
                }
                LinearProgressIndicator(progress = { export.completed.toFloat() / export.total },
                    modifier = Modifier.fillMaxWidth())
            }
            is PeopleExport.Saved -> Text("ZIP saved with ${photoCount(export.count)}.")
            is PeopleExport.Failed -> Text(export.message, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onShare, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("Share photos")
            }
            OutlinedButton(onClick = onExport, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("Export ZIP")
            }
        }
    }
}

private fun photoCount(count: Int) = if (count == 1) "1 photo" else "$count photos"

@Composable
internal fun FaceCover(uri: Uri?, region: FaceRegion, size: androidx.compose.ui.unit.Dp = 56.dp) {
    val resolver = LocalContext.current.contentResolver
    val bitmap by key(uri) {
        produceState<Bitmap?>(null, uri) {
            value = uri?.let { Thumbnails.get(resolver, it) }
        }
    }
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)) {
        bitmap?.let { photo ->
            val left = (region.left * photo.width).roundToInt().coerceIn(0, photo.width - 1)
            val top = (region.top * photo.height).roundToInt().coerceIn(0, photo.height - 1)
            val right = (region.right * photo.width).roundToInt().coerceIn(left + 1, photo.width)
            val bottom = (region.bottom * photo.height).roundToInt().coerceIn(top + 1, photo.height)
            Image(
                painter = BitmapPainter(photo.asImageBitmap(), IntOffset(left, top), IntSize(right - left, bottom - top)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}
