package com.aetherexa.photoflow

import android.app.Application
import android.app.ActivityManager
import android.os.SystemClock
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.PhotoZestFeatureFlags
import com.aetherexa.photoflow.core.DuplicateIndex
import com.aetherexa.photoflow.core.DuplicateSignature
import com.aetherexa.photoflow.core.ScanCadence
import com.aetherexa.photoflow.core.ScanMemoryPolicy
import com.aetherexa.photoflow.core.PeopleGrouper
import com.aetherexa.photoflow.core.PersonGroup
import com.aetherexa.photoflow.core.SmartTag
import com.aetherexa.photoflow.data.FolderScanner
import com.aetherexa.photoflow.data.PhotoItem
import com.aetherexa.photoflow.data.VisionAnalyzer
import com.aetherexa.photoflow.data.VisionWorkGate
import com.aetherexa.photoflow.data.FolderMover
import com.aetherexa.photoflow.data.LocalTagEdits
import com.aetherexa.photoflow.data.GallerySelection
import com.aetherexa.photoflow.data.GalleryOriginalResolver
import com.aetherexa.photoflow.data.PhotoSource
import com.aetherexa.photoflow.data.SourceBatch
import com.aetherexa.photoflow.data.InlinePeopleScan
import com.aetherexa.photoflow.data.Thumbnails
import com.aetherexa.photoflow.data.FolderLayout
import com.aetherexa.photoflow.data.ZipExporter
import com.aetherexa.photoflow.data.openPeopleAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable

enum class WorkflowPhase { IDLE, SCANNING, ANALYZING, LINKING, READY, MOVING, ERROR }
enum class InputKind { FOLDER, GALLERY }

internal sealed interface PeopleScan {
    data object Idle : PeopleScan
    data class Running(val completed: Int, val total: Int) : PeopleScan
    data class Ready(val groups: List<PersonGroup>, val unreadable: Int) : PeopleScan
    data object Failed : PeopleScan
}

internal sealed interface PeopleExport {
    data object Idle : PeopleExport
    data class Saving(val completed: Int, val total: Int) : PeopleExport
    data class Saved(val count: Int) : PeopleExport
    data class Failed(val message: String) : PeopleExport
}

class PhotoFlowViewModel(private val app: Application) : AndroidViewModel(app) {
    private val settings = app.getSharedPreferences("photozest_settings", Context.MODE_PRIVATE)
    val photos = mutableStateListOf<PhotoItem>()
        // Exposes categories and tags with observable replacement updates, not mutable item internals.

    var importRevision by mutableStateOf(0)
        private set
    var phase by mutableStateOf(WorkflowPhase.IDLE)
        private set
    var selectedFolder by mutableStateOf("No folder selected")
        private set
    var selectedCount by mutableStateOf(0)
        private set
    var processedCount by mutableStateOf(0)
        private set
    var failedCount by mutableStateOf(0)
        private set
    var message by mutableStateOf("Choose a trip folder to begin")
        private set
    var useOnDeviceAI by mutableStateOf(PhotoZestFeatureFlags.onDeviceRecognition)
    var useScreenshotOCR by mutableStateOf(PhotoZestFeatureFlags.screenshotOcr)
    var inputKind by mutableStateOf(InputKind.FOLDER)
        private set
    var linkedOriginals by mutableStateOf(0)
        private set
    var unmatchedOriginals by mutableStateOf(0)
        private set
    var sourceUri by mutableStateOf<Uri?>(null)
        private set
    var moveTotal by mutableStateOf(0)
        private set
    var movedCount by mutableStateOf(0)
        private set
    var moveFailures by mutableStateOf<List<String>>(emptyList())
        private set
    var outputFolder by mutableStateOf<Uri?>(null)
        private set
    internal var peopleScan by mutableStateOf<PeopleScan>(PeopleScan.Idle)
        private set
    internal var autoGroupPeople by mutableStateOf(
        PhotoZestFeatureFlags.peopleGrouping && settings.getBoolean("auto_group_people", true)
    )
        private set
    internal var peopleExport by mutableStateOf<PeopleExport>(PeopleExport.Idle)
        private set
    private var pendingPeopleExport by mutableStateOf<List<PhotoItem>?>(null)
    private var task: Job? = null
    private var peopleTask: Job? = null
    private val manualEdits = LocalTagEdits(app)
    private val memory = app.getSystemService(ActivityManager::class.java)

    val isSorting get() = phase == WorkflowPhase.SCANNING || phase == WorkflowPhase.ANALYZING
    val isBusy get() = isSorting || phase == WorkflowPhase.LINKING ||
        phase == WorkflowPhase.MOVING || peopleScan is PeopleScan.Running ||
        pendingPeopleExport != null || peopleExport is PeopleExport.Saving

    fun scan(uri: Uri, folderName: String) = startScan(folderName, uri, InputKind.FOLDER) {
        FolderScanner.scan(app, uri)
    }

    fun scanFromGallery(uris: List<Uri>) = startScan("Gallery selection", null, InputKind.GALLERY) {
        GallerySelection.read(app.contentResolver, uris)
    }

    private fun startScan(folderName: String, treeUri: Uri?, kind: InputKind,
                          gather: suspend () -> SourceBatch) {
        if (isBusy) return
        task?.cancel()
        // Snapshot feature switches at the start; the whole import uses consistent settings.
        val detectPeople = autoGroupPeople
        val inlinePeople = ScanMemoryPolicy.shareDecode(detectPeople,
            memory?.isLowRamDevice ?: true, memory?.memoryClass ?: 0)
        val useAI = useOnDeviceAI && PhotoZestFeatureFlags.onDeviceRecognition
        val useOCR = useScreenshotOCR && PhotoZestFeatureFlags.screenshotOcr
        task = viewModelScope.launch {
            Thumbnails.clear()
            Snapshot.withMutableSnapshot {
                importRevision++
                selectedFolder = folderName
                sourceUri = treeUri
                inputKind = kind
                linkedOriginals = 0
                unmatchedOriginals = 0
                movedCount = 0
                moveTotal = 0
                moveFailures = emptyList()
                outputFolder = null
                peopleScan = PeopleScan.Idle
                peopleExport = PeopleExport.Idle
                photos.clear()
                processedCount = 0
                selectedCount = 0
                failedCount = 0
                phase = WorkflowPhase.SCANNING
                message = if (kind == InputKind.GALLERY)
                    "Reading the photos you selected…" else "Reading the selected folder…"
            }
            try {
                val batch = gather()
                val sources = batch.photos
                val notices = buildList {
                    if (batch.limitReached) add(if (kind == InputKind.GALLERY)
                        "Only the first ${GallerySelection.MAX_PICKED} selected photos were imported."
                        else "The ${FolderScanner.MAX_PHOTOS}-photo folder limit was reached; more photos may remain.")
                    if (batch.depthLimitReached) add("Some deeply nested folders were not scanned.")
                    if (batch.unreadableFolders > 0) add("${batch.unreadableFolders} folders couldn't be opened.")
                }.joinToString(" ")
                selectedCount = sources.size
                if (sources.isEmpty()) {
                    phase = WorkflowPhase.READY
                    message = listOf("No supported images were selected.", notices)
                        .filter { it.isNotBlank() }.joinToString(" ")
                    return@launch
                }
                phase = WorkflowPhase.ANALYZING
                message = if (inlinePeople) "Sorting photos and finding people locally…"
                    else "Analyzing locally on your device"
                if (inlinePeople) peopleScan = PeopleScan.Running(0, sources.size)
                val results = VisionWorkGate.run { analyzeSources(sources, useAI, useOCR, inlinePeople) }
                Snapshot.withMutableSnapshot {
                    peopleScan = results
                    phase = WorkflowPhase.READY
                    message = listOf("${photos.size} sorted • $failedCount skipped", notices,
                        if (results is PeopleScan.Failed) "People detection couldn't finish. Retry from People." else "")
                        .filter { it.isNotBlank() }.joinToString(" · ")
                }
                if (detectPeople && !inlinePeople) findPeople()
            } catch (_: CancellationException) {
                Snapshot.withMutableSnapshot {
                    phase = if (photos.isEmpty()) WorkflowPhase.IDLE else WorkflowPhase.READY
                    peopleScan = PeopleScan.Idle
                    message = "Sorting canceled • ${photos.size} photos kept • $processedCount of $selectedCount checked."
                }
            } catch (error: Exception) {
                phase = WorkflowPhase.ERROR
                peopleScan = PeopleScan.Idle
                message = error.message ?: "Could not access the selected folder"
            }
        }
    }

    /** Serial, bounded memory pipeline. Only small immutable result batches reach Compose. */
    private suspend fun analyzeSources(
        sources: List<PhotoSource>, useAI: Boolean, useOCR: Boolean, inlinePeople: Boolean
    ): PeopleScan = withContext(Dispatchers.Default) {
        val cadence = ScanCadence(sources.size)
        val duplicates = DuplicateIndex()
        val pending = mutableListOf<PhotoItem>()
        val markDuplicates = mutableSetOf<Int>()
        var sorted = 0
        var completed = 0
        var failures = 0
        val people = if (inlinePeople)
            InlinePeopleScan { openPeopleAnalyzer(app.contentResolver, app.assets) } else null

        suspend fun publish() {
            withContext(Dispatchers.Main.immediate) {
                Snapshot.withMutableSnapshot {
                    photos.addAll(pending)
                    for (index in markDuplicates) {
                        val previous = photos[index]
                        if (SmartTag.MAYBE_DUPLICATE !in previous.tags) {
                            photos[index] = previous.copy(tags = previous.tags + SmartTag.MAYBE_DUPLICATE)
                        }
                    }
                    processedCount = completed
                    failedCount = failures
                    if (people != null) peopleScan = if (people.available)
                        PeopleScan.Running(completed, sources.size) else PeopleScan.Failed
                }
                // Clearing inside the same dispatch avoids publishing a batch twice if canceled
                // just as the return from the main dispatcher is taking place.
                pending.clear()
                markDuplicates.clear()
            }
        }

        try {
            VisionAnalyzer(app.contentResolver).use { analyzer ->
                for (source in sources) {
                    coroutineContext.ensureActive()
                    try {
                        val onImage: (suspend (android.graphics.Bitmap) -> Unit)? =
                            people?.takeIf { it.available }?.let { session ->
                                { bitmap -> session.add(source.uri.toString(), bitmap) }
                            }
                        val analyzed = analyzer.analyze(source, useAI, useOCR,
                            warmThumbnail = sorted < 18, onDecoded = onImage)
                        val edits = manualEdits.load(source, analyzed.metadata)
                        val result = analyzed.copy(manualTags = edits.tags, manualCity = edits.city)
                        val match = duplicates.add(sorted, DuplicateSignature(result.category,
                            result.hash, result.width.toDouble() / result.height.coerceAtLeast(1), result.payment))
                        if (match != null) markDuplicates.add(match)
                        val indexed = if (match == null) result else result.copy(
                            tags = result.tags + SmartTag.MAYBE_DUPLICATE,
                            reason = result.reason + "; similar-looking photo")
                        // Materialize local search fields on the worker rather than the first UI read.
                        indexed.searchDocument
                        pending.add(indexed)
                        sorted++
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        failures++
                    }
                    completed++
                    if (cadence.shouldPublish(completed, SystemClock.elapsedRealtime())) publish()
                }
            }
            // Release the native model sessions before CPU-only clustering.
            people?.close()
            if (people == null || sorted == 0) PeopleScan.Idle
            else if (!people.available) PeopleScan.Failed
            else {
                withContext(Dispatchers.Main.immediate) { message = "Matching people across photos…" }
                try {
                    people.finish { coroutineContext.ensureActive() }?.let {
                        PeopleScan.Ready(it, failures)
                    } ?: PeopleScan.Failed
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    PeopleScan.Failed
                }
            }
        } catch (cancel: CancellationException) {
            // Preserve every completed photo in an interrupted import.
            withContext(NonCancellable) { publish() }
            throw cancel
        } finally {
            people?.close()
        }
    }

    fun cancel() {
        if (isSorting) {
            task?.cancel()
        }
    }

    internal fun setAutoGroupPeopleEnabled(enabled: Boolean) {
        if (!PhotoZestFeatureFlags.peopleGrouping || isBusy) return
        autoGroupPeople = enabled
        settings.edit().putBoolean("auto_group_people", enabled).apply()
    }

    internal fun findPeople() {
        if (!PhotoZestFeatureFlags.peopleGrouping || isBusy || peopleScan is PeopleScan.Ready) return
        val inputs = photos.distinctBy { it.originUri }
        if (inputs.isEmpty()) return
        peopleScan = PeopleScan.Running(0, inputs.size)
        peopleTask = viewModelScope.launch {
            try {
                peopleScan = VisionWorkGate.run { withContext(Dispatchers.Default) {
                    val grouper = PeopleGrouper()
                    var unreadable = 0
                    val cadence = ScanCadence(inputs.size)
                    openPeopleAnalyzer(app.contentResolver, app.assets).use { analyzer ->
                        for ((index, photo) in inputs.withIndex()) {
                            coroutineContext.ensureActive()
                            val faces = analyzer.readFaces(photo.source.uri)
                            if (faces == null) unreadable++ else grouper.addPhoto(photo.originUri.toString(), faces)
                            if (cadence.shouldPublish(index + 1, SystemClock.elapsedRealtime())) {
                                withContext(Dispatchers.Main.immediate) {
                                    peopleScan = PeopleScan.Running(index + 1, inputs.size)
                                }
                            }
                        }
                    }
                    PeopleScan.Ready(grouper.groups { coroutineContext.ensureActive() }, unreadable)
                } }
            } catch (_: CancellationException) {
                peopleScan = PeopleScan.Idle
            } catch (_: Exception) {
                peopleScan = PeopleScan.Failed
            } catch (_: LinkageError) {
                peopleScan = PeopleScan.Failed
            }
        }
    }

    internal fun cancelPeopleScan() {
        if (peopleScan is PeopleScan.Running) {
            if (isSorting) cancel() else peopleTask?.cancel()
        }
    }

    internal fun clearPeople() {
        if (peopleScan !is PeopleScan.Running) peopleScan = PeopleScan.Idle
    }

    internal fun renamePerson(id: Int, name: String) {
        if (isBusy) return
        val current = peopleScan as? PeopleScan.Ready ?: return
        val cleanName = name.trim().replace(Regex("\\s+"), " ").take(48)
        peopleScan = current.copy(groups = current.groups.map { group ->
            if (group.id == id) group.copy(name = cleanName) else group
        })
    }

    internal fun removePersonMatch(id: Int, photoId: Uri) {
        if (isBusy) return
        val current = peopleScan as? PeopleScan.Ready ?: return
        peopleScan = current.copy(groups = current.groups.mapNotNull { group ->
            if (group.id != id) group else {
                val photos = group.photos - photoId.toString()
                if (photos.isEmpty()) null else group.copy(photos = photos)
            }
        })
    }

    internal fun preparePeopleExport(items: List<PhotoItem>): Boolean {
        if (!PhotoZestFeatureFlags.peopleGrouping || isBusy || items.isEmpty()) return false
        pendingPeopleExport = items.toList()
        peopleExport = PeopleExport.Idle
        return true
    }

    internal fun finishPeopleExport(output: Uri?) {
        val items = pendingPeopleExport
        pendingPeopleExport = null
        if (output == null) return
        if (items == null) {
            // The process may have been recreated while the document picker was open.
            viewModelScope.launch { ZipExporter.discardIncomplete(app.contentResolver, output) }
            return
        }
        peopleExport = PeopleExport.Saving(0, items.size)
        task = viewModelScope.launch {
            try {
                ZipExporter.exportOriginals(app.contentResolver, output, items) { completed ->
                    withContext(Dispatchers.Main.immediate) {
                        peopleExport = PeopleExport.Saving(completed, items.size)
                    }
                }
                peopleExport = PeopleExport.Saved(items.size)
            } catch (_: CancellationException) {
                peopleExport = PeopleExport.Idle
            } catch (error: Exception) {
                peopleExport = PeopleExport.Failed(error.message ?: "Couldn't export the photos.")
            }
        }
    }

    internal fun cancelPeopleExport() {
        if (peopleExport is PeopleExport.Saving) task?.cancel()
    }

    fun changeCategory(uri: Uri, category: Category) {
        if (isBusy) return
        val index = photos.indexOfFirst { it.source.uri == uri }
        if (index >= 0) {
            photos[index] = photos[index].copy(
                category = category, confidence = 1f, reason = "Manually selected",
                // A false-positive receipt removed by the user must stop contributing to expense totals.
                payment = if (category == Category.PAYMENTS) photos[index].payment else null
            )
        }
    }

    fun toggleTag(uri: Uri, tag: SmartTag) {
        if (isBusy) return
        val index = photos.indexOfFirst { it.source.uri == uri }
        if (index >= 0) {
            val item = photos[index]
            photos[index] = item.copy(tags = if (tag in item.tags) item.tags - tag else item.tags + tag)
        }
    }

    /** Searchable labels are virtual: multiple labels never create multiple file copies. */
    fun addManualTag(uri: Uri, raw: String) {
        if (isBusy) return
        val value = raw.trim().replace(Regex("\\s+"), " ").take(48)
        if (value.isBlank()) return
        updatePhoto(uri) { item ->
            if (item.manualTags.size >= 30) item else item.copy(manualTags = item.manualTags + value)
        }
    }

    fun removeManualTag(uri: Uri, value: String) {
        if (isBusy) return
        updatePhoto(uri) { item -> item.copy(manualTags = item.manualTags - value) }
    }

    fun setManualCity(uri: Uri, raw: String) {
        if (isBusy) return
        val value = raw.trim().replace(Regex("\\s+"), " ").take(60).ifBlank { null }
        updatePhoto(uri) { item -> item.copy(manualCity = value) }
    }

    private fun updatePhoto(uri: Uri, change: (PhotoItem) -> PhotoItem) {
        val index = photos.indexOfFirst { it.source.uri == uri }
        if (index < 0) return
        val updated = change(photos[index])
        photos[index] = updated
        manualEdits.save(updated.source, updated.metadata, updated.manualTags, updated.manualCity)
    }

    /** Called only after the user explicitly grants write access to a source directory. */
    fun linkGalleryOriginals(tree: Uri, folderName: String) {
        if (inputKind != InputKind.GALLERY || isBusy || photos.isEmpty()) return
        task = viewModelScope.launch {
            phase = WorkflowPhase.LINKING
            message = "Verifying gallery selections against original files…"
            try {
                val report = GalleryOriginalResolver.link(app, tree, photos.toList())
                Snapshot.withMutableSnapshot {
                    for (index in photos.indices) {
                        val original = photos[index]
                        if (!original.moved) {
                            val linked = report.linked[original.originUri]
                            // Restore read-only gallery reference if a previous source folder was different.
                            val source = linked ?: original.source.copy(
                                uri = original.originUri, parentUri = Uri.EMPTY)
                            photos[index] = original.copy(source = source)
                        }
                    }
                }
                sourceUri = tree
                linkedOriginals = report.linked.size
                unmatchedOriginals = report.unmatched
                selectedFolder = folderName
                phase = WorkflowPhase.READY
                message = "$linkedOriginals verified originals ready to move; $unmatchedOriginals unmatched."
            } catch (c: CancellationException) {
                phase = WorkflowPhase.READY
                message = "Folder verification canceled. Nothing moved."
            } catch (error: Exception) {
                phase = WorkflowPhase.READY
                message = "Could not verify originals: ${error.message ?: "folder is not accessible"}. Nothing moved."
            }
        }
    }

    fun moveToFolder(destinationUri: Uri, originals: Set<Uri>, layout: FolderLayout, collectionName: String) {
        if (!PhotoZestFeatureFlags.originalFolderMoves) {
            message = "Moving original files is disabled for this PhotoZest release."
            return
        }
        if (isBusy) return
        val rootUri = sourceUri ?: return
        val pending = photos.filter { !it.moved && it.originUri in originals &&
            it.source.parentUri != Uri.EMPTY }
        if (pending.isEmpty()) return
        val byOrigin = photos.withIndex().associate { it.value.originUri to it.index }
        task = viewModelScope.launch {
            processedCount = 0
            failedCount = 0
            moveTotal = pending.size
            movedCount = 0
            moveFailures = emptyList()
            phase = WorkflowPhase.MOVING
            message = "Moving originals into categorized folders…"
            try {
                val report = FolderMover.move(app, rootUri, destinationUri, collectionName.ifBlank { selectedFolder }, pending, layout) { item, outcome, failure ->
                    withContext(NonCancellable + Dispatchers.Main) {
                        Snapshot.withMutableSnapshot {
                            val index = byOrigin[item.originUri]
                            if (outcome != null && index != null) {
                                photos[index] = photos[index].copy(
                                    source = photos[index].source.copy(uri = outcome.destination, parentUri = outcome.parent),
                                    moved = true
                                )
                                movedCount++
                            }
                            if (failure != null) {
                                moveFailures = moveFailures + failure
                                failedCount++
                            }
                            processedCount++
                        }
                    }
                }
                outputFolder = report.output
                phase = WorkflowPhase.READY
                message = if (report.failures.isEmpty()) {
                    "${report.successes} originals moved successfully. No duplicate photo copies created."
                } else {
                    "${report.successes} moved · ${report.failures.size} could not be moved. Originals remain at their source locations."
                }
            } catch (_: CancellationException) {
                phase = WorkflowPhase.READY
                message = "Move interrupted. $movedCount files moved; others remain in their original folders."
            } catch (error: Exception) {
                phase = WorkflowPhase.ERROR
                message = error.message ?: "Move failed; source photos were not deleted by PhotoZest."
            }
        }
    }

    fun clearStatus() {
        if (!isBusy && phase == WorkflowPhase.ERROR) phase = WorkflowPhase.READY
    }
}
