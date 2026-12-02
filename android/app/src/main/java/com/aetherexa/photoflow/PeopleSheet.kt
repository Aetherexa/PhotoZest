package com.aetherexa.photoflow

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aetherexa.photoflow.core.FaceRegion
import com.aetherexa.photoflow.core.PersonGroup
import com.aetherexa.photoflow.data.PhotoItem
import com.aetherexa.photoflow.data.Thumbnails
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleSheet(
    vm: PhotoFlowViewModel,
    photos: List<PhotoItem>,
    onDismiss: () -> Unit,
    onView: (PersonGroup) -> Unit,
    onClear: () -> Unit
) {
    var naming by remember { mutableStateOf<PersonGroup?>(null) }
    val photoUris = remember(photos) { photos.associate { it.originUri.toString() to it.source.uri } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("People", style = MaterialTheme.typography.headlineSmall)
            when (val state = vm.peopleScan) {
                PeopleScan.Idle -> {
                    Text("Find recurring faces in your imported photos. The scan runs on your device. Groups and names are kept for this session.")
                    Button(onClick = vm::findPeople, enabled = !vm.isBusy) { Text("Find people") }
                }
                is PeopleScan.Running -> {
                    Text("Finding people in ${state.completed} of ${state.total} photos")
                    LinearProgressIndicator(
                        progress = { state.completed.toFloat() / state.total },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = vm::cancelPeopleScan) { Text("Cancel scan") }
                }
                is PeopleScan.Ready -> {
                    if (state.groups.isEmpty()) {
                        Text("No people groups to show. Try photos with clear, front-facing faces.")
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                            items(state.groups, key = { it.id }) { person ->
                                val cover = person.photos.entries.first()
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Row(
                                        Modifier.weight(1f).clickable(role = Role.Button) { onView(person) }.padding(vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        FaceCover(photoUris[cover.key], cover.value)
                                        Column(Modifier.weight(1f)) {
                                            Text(person.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.titleSmall)
                                            val count = person.photos.size
                                            Text(if (count == 1) "1 photo" else "$count photos",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    TextButton(onClick = { naming = person }, enabled = !vm.isBusy) {
                                        Text(if (person.name.isBlank()) "Name" else "Rename")
                                    }
                                }
                            }
                        }
                    }
                    if (state.unreadable > 0) {
                        Text("${state.unreadable} could not be opened.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onClear, enabled = !vm.isBusy) { Text("Clear people results") }
                }
                PeopleScan.Failed -> {
                    Text("PhotoZest couldn't finish scanning for people.")
                    Button(onClick = vm::findPeople, enabled = !vm.isBusy) { Text("Try again") }
                }
            }
        }
        naming?.let { person ->
            var name by remember(person.id) { mutableStateOf(person.name) }
            AlertDialog(
                onDismissRequest = { naming = null },
                title = { Text("Name this person") },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(48) },
                        label = { Text("Name") },
                        placeholder = { Text("Person ${person.id}") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        vm.renamePerson(person.id, name)
                        naming = null
                    }) { Text("Save name") }
                },
                dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun FaceCover(uri: Uri?, region: FaceRegion) {
    val resolver = LocalContext.current.contentResolver
    val bitmap by produceState<Bitmap?>(null, uri) {
        value = null
        value = uri?.let { Thumbnails.get(resolver, it) }
    }
    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)) {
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
