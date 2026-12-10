package com.aetherexa.photoflow

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aetherexa.photoflow.data.BitmapLoader
import com.aetherexa.photoflow.data.DecodeGate
import com.aetherexa.photoflow.data.LibraryMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private val detailGate = DecodeGate(1)

/** Swipeable original-framing viewer with a bounded display decode, zoom and live metadata. */
@Composable
internal fun GalleryViewer(vm: LibraryViewModel, items: List<LibraryMedia>, initialId: String,
                           personId: Int?, onDismiss: () -> Unit, onShare: (LibraryMedia) -> Unit) {
    if (items.isEmpty()) return
    val start = items.indexOfFirst { it.id == initialId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start) { items.size }
    val current = items.getOrNull(pager.currentPage.coerceIn(0, items.lastIndex)) ?: return
    var showInfo by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val people = remember(vm.people, current.id) { vm.people.filter { current.id in it.photos } }
    val analysis = vm.entries[current.id]?.analysis
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF15141D)).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { GalleryIcon(GalleryGlyph.CLOSE, Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(current.source.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text("${pager.currentPage + 1} / ${items.size}", color = Color(0xFFBDB8CA), fontSize = 11.sp)
                }
                IconButton(onClick = { vm.toggleFavorite(current) }) {
                    GalleryIcon(GalleryGlyph.FAVORITE, if (current.id in vm.favorites) Color(0xFFFFA3C0) else Color.White)
                }
                IconButton(onClick = { onShare(current) }) { GalleryIcon(GalleryGlyph.SHARE, Color.White) }
                IconButton(onClick = { showInfo = !showInfo }) {
                    GalleryIcon(GalleryGlyph.INFO, if (showInfo) Color(0xFFC8B8FF) else Color.White)
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(),
                key = { items[it].id }) { page ->
                FullGalleryPhoto(items[page])
            }
            if (showInfo) {
                Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).background(Color(0xFF22212D))
                    .verticalScroll(rememberScrollState()).padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Photo information", fontWeight = FontWeight.Bold, color = Color.White)
                    Text(current.bucketName, color = Color.White, fontSize = 13.sp)
                    Text(analysis?.metadata?.capturedAt ?: current.capturedAt ?: "Unknown date",
                        color = Color(0xFFCBC7D7), fontSize = 12.sp)
                    Text("${analysis?.width ?: current.width} × ${analysis?.height ?: current.height} · " +
                        if (current.source.bytes > 0) String.format(Locale.US, "%.1f MB", current.source.bytes / 1e6)
                        else "Unknown file size", color = Color(0xFFCBC7D7), fontSize = 12.sp)
                    if (analysis != null) {
                        Text("Smart collection: ${analysis.category.display}", color = Color(0xFFD4C8FF), fontSize = 13.sp)
                        Text(analysis.searchableTags.take(8).joinToString(" · "), color = Color(0xFFCBC7D7), fontSize = 11.sp)
                    } else Text("AI analysis pending", color = Color(0xFFCBC7D7), fontSize = 12.sp)
                    if (people.isNotEmpty()) Text("People: " + people.joinToString(", ") { it.label },
                        color = Color(0xFFD4C8FF), fontSize = 13.sp)
                }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(current.capturedAt?.take(10) ?: "Original photo", color = Color(0xFFCAC5D3), fontSize = 12.sp,
                    modifier = Modifier.weight(1f))
                Text("Swipe · pinch to zoom", color = Color(0xFFCAC5D3), fontSize = 11.sp)
            }
            if (personId != null && people.any { it.id == personId }) TextButton(
                onClick = { confirmRemove = true }, enabled = vm.canEditPeople,
                modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Remove incorrect match", color = Color(0xFFD4C8FF))
            }
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
        title = { Text("Remove this People match?") },
        text = { Text("This photo will be removed from the person's album. Its original file stays in the gallery.") },
        confirmButton = { Button(onClick = {
            if (personId != null) vm.removeMatch(personId, current)
            confirmRemove = false
        }) { Text("Remove match") } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FullGalleryPhoto(media: LibraryMedia) {
    val resolver = LocalContext.current.contentResolver
    var finished by remember(media.id, media.version) { mutableStateOf(false) }
    val bitmap by key(media.id, media.version) {
        produceState<Bitmap?>(null) {
            var owned: Bitmap? = null
            try {
                detailGate.load(media.id) {
                    withContext(Dispatchers.IO) { owned = BitmapLoader.decode(resolver, media.source.uri, 2200).first }
                }
                value = owned
                owned = null // Transferred to Compose; don't recycle while rendering.
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { }
            finally { owned?.recycle(); finished = true }
        }
    }
    var zoom by remember(media.id, media.version) { mutableStateOf(1f) }
    var offset by remember(media.id, media.version) { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val transform = rememberTransformableState { scale, pan, _ ->
        zoom = (zoom * scale).coerceIn(1f, 5f)
        val x = bounds.width * (zoom - 1f) / 2f
        val y = bounds.height * (zoom - 1f) / 2f
        offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
    }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { bounds = it }
        .pointerInput(media.id) { detectTapGestures(onDoubleTap = {
            zoom = if (zoom > 1f) 1f else 2.5f; offset = Offset.Zero
        }) }
        .transformable(state = transform, canPan = { zoom > 1f }), contentAlignment = Alignment.Center) {
        val picture = bitmap
        if (picture == null) {
            PhotoThumbnail(media.source.uri, Modifier.fillMaxSize())
            if (!finished) CircularProgressIndicator(color = Color(0xFFC8B8FF), modifier = Modifier.size(26.dp))
            else Text("Full-size preview unavailable", color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp))
        } else Image(picture.asImageBitmap(), contentDescription = media.source.name,
            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y
            })
    }
}
