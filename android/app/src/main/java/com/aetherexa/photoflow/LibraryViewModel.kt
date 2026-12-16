package com.aetherexa.photoflow

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aetherexa.photoflow.core.FaceCandidate
import com.aetherexa.photoflow.core.PeopleGrouper
import com.aetherexa.photoflow.core.PersonGroup
import com.aetherexa.photoflow.core.PhotoZestFeatureFlags
import com.aetherexa.photoflow.core.ScanMemoryPolicy
import com.aetherexa.photoflow.data.DeviceLibrary
import com.aetherexa.photoflow.data.LibraryAccess
import com.aetherexa.photoflow.data.LibraryEntry
import com.aetherexa.photoflow.data.LibraryMedia
import com.aetherexa.photoflow.data.LibrarySnapshot
import com.aetherexa.photoflow.data.LibraryStore
import com.aetherexa.photoflow.data.LocalTagEdits
import com.aetherexa.photoflow.data.PeopleAnalyzer
import com.aetherexa.photoflow.data.PhotoItem
import com.aetherexa.photoflow.data.Thumbnails
import com.aetherexa.photoflow.data.VisionAnalyzer
import com.aetherexa.photoflow.data.VisionWorkGate
import com.aetherexa.photoflow.data.ZipExporter
import com.aetherexa.photoflow.data.openPeopleAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal enum class LibraryPhase { CONNECT, LOADING, READY, INDEXING, MATCHING, ERROR }

/** Gallery UI sees the MediaStore timeline immediately, while analysis is a resumable local cache. */
internal class LibraryViewModel(private val app: Application) : AndroidViewModel(app) {
    private val store = LibraryStore(app)
    private val prefs = app.getSharedPreferences("photozest_library_settings", Context.MODE_PRIVATE)
    private val edits = LocalTagEdits(app)
    private val worker = Mutex()
    private val actions = Mutex()
    private var job: Job? = null
    private var refreshDelay: Job? = null
    private var exportJob: Job? = null
    private var pendingExport: List<LibraryMedia>? = null
    private var generation = 0L
    private var foreground = false
    private var closed = false
    private var maintenance = false

    var access by mutableStateOf(LibraryAccess.NONE)
        private set
    var phase by mutableStateOf(LibraryPhase.CONNECT)
        private set
    var media by mutableStateOf<List<LibraryMedia>>(emptyList())
        private set
    val entries = mutableStateMapOf<String, LibraryEntry>()
    var people by mutableStateOf<List<PersonGroup>>(emptyList())
        private set
    var favorites by mutableStateOf<Set<String>>(emptySet())
        private set
    var indexedCount by mutableStateOf(0)
        private set
    var faceIndexedCount by mutableStateOf(0)
        private set
    var failedCount by mutableStateOf(0)
        private set
    var revision by mutableStateOf(0)
        private set
    var message by mutableStateOf("Connect your photo library")
        private set
    var autoIndex by mutableStateOf(prefs.getBoolean("auto_index", true))
        private set
    var autoPeople by mutableStateOf(PhotoZestFeatureFlags.peopleGrouping && prefs.getBoolean("auto_people", true))
        private set
    var export by mutableStateOf<PeopleExport>(PeopleExport.Idle)
        private set
    var exporting by mutableStateOf(false)
        private set

    val working get() = phase == LibraryPhase.LOADING || phase == LibraryPhase.INDEXING || phase == LibraryPhase.MATCHING
    val canEditPeople get() = access != LibraryAccess.NONE && phase != LibraryPhase.LOADING && phase != LibraryPhase.MATCHING

    fun enter() {
        foreground = true
        refresh()
    }

    fun leave() {
        foreground = false
        generation++
        refreshDelay?.cancel()
        job?.cancel()
        if (phase == LibraryPhase.INDEXING || phase == LibraryPhase.MATCHING) phase = LibraryPhase.READY
    }

    fun contentChanged() {
        if (!foreground) return
        refreshDelay?.cancel()
        refreshDelay = viewModelScope.launch {
            delay(750)
            if (foreground) refresh()
        }
    }

    fun refresh() {
        if (!foreground || closed || maintenance) return
        val current = DeviceLibrary.access(app)
        val previous = access
        val token = ++generation
        job?.cancel()
        access = current
        // Selected access may have changed without changing the permission enum. Hide old
        // memberships immediately, and never populate from the persistent cache before a fresh query.
        if (current != previous || current == LibraryAccess.SELECTED || current == LibraryAccess.NONE) {
            clearVisible()
            Thumbnails.clear()
        }
        phase = if (current == LibraryAccess.NONE) LibraryPhase.CONNECT else LibraryPhase.LOADING
        message = if (current == LibraryAccess.NONE) "Choose which photos PhotoZest can access" else "Loading your library…"
        job = viewModelScope.launch {
            try {
                worker.withLock {
                    if (token != generation) return@withLock
                    if (current == LibraryAccess.NONE) {
                        actions.withLock { withContext(Dispatchers.IO) { store.clearAll() } }
                        return@withLock
                    }
                    val source = DeviceLibrary.read(app)
                    if (token != generation || DeviceLibrary.access(app) != current) return@withLock
                    // Cold start/changed grants can display the new authorized timeline before
                    // reading cached semantic metadata. No previous face data is restored yet.
                    if (media.isEmpty() && source.isNotEmpty()) media = source
                    val snapshot = actions.withLock {
                        val loaded = withContext(Dispatchers.IO) { store.sync(source) }
                        if (token == generation && DeviceLibrary.access(app) == current) applySnapshot(source, loaded)
                        loaded
                    }
                    if (token != generation || DeviceLibrary.access(app) != current) return@withLock
                    if (autoIndex && PhotoZestFeatureFlags.onDeviceRecognition && source.isNotEmpty()) {
                        index(snapshot, token, current)
                    } else {
                        phase = LibraryPhase.READY
                        message = if (!autoIndex) "Smart indexing paused" else "Your library is ready"
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (token == generation) {
                    if (DeviceLibrary.access(app) != current) {
                        clearVisible()
                        access = DeviceLibrary.access(app)
                        phase = LibraryPhase.CONNECT
                        message = "Photo permission changed. Refresh to continue."
                    } else {
                        phase = LibraryPhase.ERROR
                        message = "Couldn't refresh the photo library. Try again."
                    }
                }
            } catch (_: LinkageError) {
                if (token == generation) {
                    phase = LibraryPhase.ERROR
                    message = "A local AI model couldn't start. Your originals are safe."
                }
            }
        }
    }

    private fun clearVisible() {
        Snapshot.withMutableSnapshot {
            media = emptyList()
            entries.clear()
            people = emptyList()
            favorites = emptySet()
            indexedCount = 0; faceIndexedCount = 0; failedCount = 0
            revision++
        }
    }

    private fun applySnapshot(source: List<LibraryMedia>, snapshot: LibrarySnapshot) {
        val old = media.associate { it.id to it.version }
        val next = source.associate { it.id to it.version }
        if (old.any { (id, version) -> next[id] != version }) Thumbnails.clear()
        Snapshot.withMutableSnapshot {
            media = source
            entries.clear()
            for (entry in snapshot.entries) entries[entry.id] = entry
            favorites = snapshot.favorites
            people = snapshot.people.map { it.group }
            indexedCount = snapshot.entries.count { it.analysis != null }
            faceIndexedCount = snapshot.entries.count { it.facesIndexed }
            failedCount = snapshot.entries.count { it.failed }
            revision++
            phase = LibraryPhase.READY
        }
    }

    private suspend fun index(snapshot: LibrarySnapshot, token: Long, grant: LibraryAccess) =
        withContext(Dispatchers.Default) {
            val working = snapshot.entries.toMutableList()
            val scanPeople = autoPeople && PhotoZestFeatureFlags.peopleGrouping
            val memory = app.getSystemService(ActivityManager::class.java)
            val inline = ScanMemoryPolicy.shareDecode(scanPeople, memory?.isLowRamDevice ?: true,
                memory?.memoryClass ?: 0)
            val pending = working.indices.filter { i ->
                val e = working[i]
                !e.failed && (e.analysis == null || scanPeople && !e.facesIndexed)
            }
            val versions = working.associate { it.id to it.media.version }
            var dirty = snapshot.peopleDirty
            var peopleFailed = false
            var analyzed = working.count { it.analysis != null }
            var faceCount = working.count { it.facesIndexed }
            var failures = working.count { it.failed }
            val changed = linkedMapOf<String, LibraryEntry>()
            var lastPublish = 0L
            var completed = 0

            fun checkAccess() {
                coroutineContext.ensureActive()
                if (DeviceLibrary.access(app) != grant) throw SecurityException("Photo access changed")
            }

            suspend fun publish(force: Boolean = false) {
                val now = SystemClock.elapsedRealtime()
                if (!force && completed > 1 && changed.size < 8 && now - lastPublish < 450) return
                withContext(Dispatchers.Main.immediate) {
                    if (token != generation) return@withContext
                    Snapshot.withMutableSnapshot {
                        entries.putAll(changed)
                        indexedCount = analyzed
                        faceIndexedCount = faceCount
                        failedCount = failures
                        revision++
                        phase = LibraryPhase.INDEXING
                        message = if (scanPeople && !peopleFailed)
                            "Indexing photos and people locally" else "Indexing photos locally"
                    }
                    changed.clear()
                }
                lastPublish = now
            }

            fun replace(pos: Int, updated: LibraryEntry) {
                val old = working[pos]
                if (old.analysis == null && updated.analysis != null) analyzed++
                if (!old.facesIndexed && updated.facesIndexed) faceCount++
                if (!old.failed && updated.failed) failures++
                working[pos] = updated
                changed[updated.id] = updated
                completed++
            }

            suspend fun group() {
                if (!dirty || !scanPeople) return
                checkAccess()
                withContext(Dispatchers.Main.immediate) {
                    if (token == generation) {
                        phase = LibraryPhase.MATCHING
                        message = "Matching faces across your indexed photos…"
                    }
                }
                val grouper = PeopleGrouper()
                withContext(Dispatchers.IO) {
                    store.visitFaces(versions) { uri, faces ->
                        coroutineContext.ensureActive()
                        grouper.addPhoto(uri, faces)
                    }
                }
                val found = grouper.groups { coroutineContext.ensureActive() }
                checkAccess()
                actions.withLock {
                    val reconciled = withContext(Dispatchers.IO) { store.reconcilePeople(found, versions) }
                    withContext(Dispatchers.Main.immediate) {
                        if (token == generation) people = reconciled.map { it.group }
                    }
                }
                dirty = false
            }

            if (pending.isNotEmpty()) withContext(Dispatchers.Main.immediate) {
                if (token == generation) {
                    phase = LibraryPhase.INDEXING
                    message = "Indexing photos locally…"
                }
            }

            // A bounded batch per model session. Original pixels are never held for a whole batch.
            for (batch in pending.chunked(120)) {
                checkAccess()
                VisionWorkGate.run {
                    var detector: PeopleAnalyzer? = null
                    fun model(): PeopleAnalyzer = detector ?: openPeopleAnalyzer(app.contentResolver, app.assets)
                        .also { detector = it }

                    suspend fun readFaces(bitmap: Bitmap?): List<FaceCandidate>? = try {
                        if (bitmap == null) null else model().readFaces(bitmap)
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { peopleFailed = true; null }
                    catch (_: LinkageError) { peopleFailed = true; null }

                    try {
                        VisionAnalyzer(app.contentResolver).use { vision ->
                            for (pos in batch) {
                                checkAccess()
                                val entry = working[pos]
                                if (entry.analysis != null) continue
                                var faces: List<FaceCandidate>? = null
                                val callback: (suspend (Bitmap) -> Unit)? =
                                    if (inline && !entry.facesIndexed && !peopleFailed) { b -> faces = readFaces(b) } else null
                                val updated = try {
                                    val analyzedPhoto = vision.analyze(entry.media.source, true, false,
                                        warmThumbnail = pos < 18, onDecoded = callback)
                                    val manual = edits.load(entry.media.source, analyzedPhoto.metadata)
                                    val metadata = if (analyzedPhoto.metadata.capturedAt != null) analyzedPhoto.metadata
                                        else analyzedPhoto.metadata.copy(capturedAt = entry.media.capturedAt,
                                            timeSource = entry.media.timeSource)
                                    val photo = analyzedPhoto.copy(metadata = metadata,
                                        visualTags = analyzedPhoto.visualTags + entry.media.bucketName,
                                        manualTags = manual.tags, manualCity = manual.city)
                                    photo.searchDocument
                                    entry.copy(analysis = photo, facesIndexed = entry.facesIndexed || faces != null)
                                } catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { entry.copy(failed = true) }
                                checkAccess()
                                withContext(Dispatchers.IO) { store.saveAnalysis(updated, faces) }
                                if (faces != null) dirty = true
                                replace(pos, updated)
                                publish()
                            }
                        }
                        // The low-memory path has released all ML Kit clients at this point.
                        if (scanPeople && !peopleFailed) for (pos in batch) {
                            checkAccess()
                            val entry = working[pos]
                            if (entry.failed || entry.facesIndexed) continue
                            val faces = try {
                                model().readFaces(entry.media.source.uri)
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { peopleFailed = true; break }
                            catch (_: LinkageError) { peopleFailed = true; break }
                            checkAccess()
                            if (faces == null) {
                                val failed = entry.copy(failed = true)
                                withContext(Dispatchers.IO) { store.saveAnalysis(failed) }
                                replace(pos, failed)
                            } else {
                                withContext(Dispatchers.IO) { store.saveFaces(entry, faces) }
                                dirty = true
                                replace(pos, entry.copy(facesIndexed = true))
                            }
                            publish()
                        }
                    } finally {
                        try { detector?.close() } catch (_: Exception) { peopleFailed = true }
                    }
                }
                publish(force = true)
                group()
                // Yield to foreground interaction/thermal scheduling between native sessions.
                delay(100)
            }
            if (dirty) group()
            withContext(Dispatchers.Main.immediate) {
                if (token == generation) {
                    phase = LibraryPhase.READY
                    message = if (peopleFailed) "Photos indexed. People detection needs a retry."
                        else if (failures > 0) "$failures photos couldn't be analyzed"
                        else "Your on-device catalog is up to date"
                }
            }
        }

    fun setAutoIndexEnabled(enabled: Boolean) {
        autoIndex = enabled
        prefs.edit().putBoolean("auto_index", enabled).apply()
        refresh()
    }

    fun setAutoPeopleEnabled(enabled: Boolean) {
        autoPeople = enabled && PhotoZestFeatureFlags.peopleGrouping
        prefs.edit().putBoolean("auto_people", autoPeople).apply()
        if (access != LibraryAccess.NONE) refresh()
    }

    fun retryFailures() {
        if (access == LibraryAccess.NONE) return
        job?.cancel()
        viewModelScope.launch {
            try {
                worker.withLock { withContext(Dispatchers.IO) { store.resetFailures() } }
                if (foreground) refresh()
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { message = "Couldn't reset failed photos. Refresh to try again." }
        }
    }

    fun clearPeople() {
        if (maintenance || access == LibraryAccess.NONE) return
        maintenance = true
        job?.cancel()
        generation++
        autoPeople = false
        prefs.edit().putBoolean("auto_people", false).apply()
        people = emptyList()
        phase = LibraryPhase.LOADING
        message = "Clearing private face data…"
        viewModelScope.launch {
            try {
                worker.withLock { actions.withLock { withContext(Dispatchers.IO) { store.clearPeople() } } }
            } catch (_: Exception) {
                message = "Couldn't clear face data. Please try again."
            } finally {
                maintenance = false
                if (foreground) refresh()
            }
        }
    }

    fun renamePerson(id: Int, name: String) {
        if (!canEditPeople || people.none { it.id == id }) return
        val safeName = name.trim().replace(Regex("\\s+"), " ").take(48)
        val token = generation
        viewModelScope.launch {
            actions.withLock {
                if (token != generation || DeviceLibrary.access(app) != access || access == LibraryAccess.NONE) return@withLock
                try {
                    val updated = withContext(Dispatchers.IO) { store.renamePerson(id, safeName) }
                    if (token == generation && access != LibraryAccess.NONE) people = updated.map { it.group }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { message = "Couldn't save the person name." }
            }
        }
    }

    fun removeMatch(personId: Int, item: LibraryMedia) {
        if (!canEditPeople || entries[item.id]?.media?.version != item.version) return
        val token = generation
        viewModelScope.launch {
            actions.withLock {
                if (token != generation || DeviceLibrary.access(app) != access || access == LibraryAccess.NONE) return@withLock
                try {
                    val updated = withContext(Dispatchers.IO) { store.exclude(personId, item) }
                    if (token == generation && access != LibraryAccess.NONE) people = updated.map { it.group }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { message = "Couldn't save the match correction." }
            }
        }
    }

    fun toggleFavorite(item: LibraryMedia) {
        if (access == LibraryAccess.NONE || media.none { it.id == item.id && it.version == item.version }) return
        val token = generation
        viewModelScope.launch {
            actions.withLock {
                if (token != generation || DeviceLibrary.access(app) != access || access == LibraryAccess.NONE) return@withLock
                val favorite = item.id !in favorites
                try {
                    withContext(Dispatchers.IO) { store.saveFavorite(item, favorite) }
                    if (token == generation) favorites = if (favorite) favorites + item.id else favorites - item.id
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { message = "Couldn't save this favorite." }
            }
        }
    }

    fun currentItems(ids: Set<String>): List<LibraryMedia> =
        if (DeviceLibrary.access(app) != access || access == LibraryAccess.NONE) emptyList()
        else media.filter { it.id in ids }

    fun prepareExport(ids: Set<String>): Boolean {
        if (exporting) return false
        val items = currentItems(ids)
        if (items.isEmpty()) return false
        pendingExport = items
        exporting = true
        export = PeopleExport.Idle
        return true
    }

    fun finishExport(output: Uri?) {
        val items = pendingExport
        pendingExport = null
        if (output == null) { exporting = false; return }
        exportJob = viewModelScope.launch {
            try {
                // The document picker can pause/resume the app and invalidate a partial-access
                // UI snapshot. Validate against a fresh provider query, not the UI's transient list.
                val visible = if (items != null && DeviceLibrary.access(app) != LibraryAccess.NONE)
                    DeviceLibrary.read(app).associateBy { it.id } else emptyMap()
                if (items == null || items.any { visible[it.id]?.version != it.version }) {
                    ZipExporter.discardIncomplete(app.contentResolver, output)
                    export = PeopleExport.Failed("Photo access changed; select the photos again.")
                    return@launch
                }
                export = PeopleExport.Saving(0, items.size)
                ZipExporter.exportOriginals(app.contentResolver, output, items.map { it.placeholder() }) { n ->
                    withContext(Dispatchers.Main.immediate) { export = PeopleExport.Saving(n, items.size) }
                }
                export = PeopleExport.Saved(items.size)
            } catch (_: CancellationException) {
                ZipExporter.discardIncomplete(app.contentResolver, output)
                export = PeopleExport.Idle
            } catch (_: Exception) {
                ZipExporter.discardIncomplete(app.contentResolver, output)
                export = PeopleExport.Failed("Couldn't export the selected originals.")
            } finally {
                exporting = false
            }
        }
    }

    fun cancelExport() { exportJob?.cancel() }

    override fun onCleared() {
        closed = true
        leave()
        // SQLiteOpenHelper remains app-private; blocking native reads finish safely before GC.
        super.onCleared()
    }
}
