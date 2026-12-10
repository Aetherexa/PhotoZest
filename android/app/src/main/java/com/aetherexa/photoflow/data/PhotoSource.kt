package com.aetherexa.photoflow.data

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CancellationException
import androidx.documentfile.provider.DocumentFile
import android.content.Context
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.SmartTag
import com.aetherexa.photoflow.core.PhotoMetadata
import com.aetherexa.photoflow.core.PhotoSearchDocument
import com.aetherexa.photoflow.core.PhotoTagEngine
import com.aetherexa.photoflow.core.PaymentInsight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class PhotoSource(val uri: Uri, val parentUri: Uri, val name: String, val bytes: Long)

data class PhotoItem(
    val source: PhotoSource,
    val width: Int,
    val height: Int,
    val hash: Long,
    val category: Category,
    val confidence: Float,
    val reason: String,
    val tags: Set<SmartTag>,
    val labels: String,
    val moved: Boolean = false,
    val originUri: Uri = source.uri,
    val metadata: PhotoMetadata = PhotoMetadata(),
    val visualTags: Set<String> = emptySet(),
    val manualTags: Set<String> = emptySet(),
    val manualCity: String? = null,
    val payment: PaymentInsight? = null
) {
    val resolvedCity: String get() = manualCity ?: metadata.location
    val searchableTags: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        PhotoTagEngine.derivedTags(
            category, tags, metadata.copy(approximateCity = manualCity ?: metadata.approximateCity),
            visualTags, manualTags
        ) + resolvedCity + (payment?.searchableTags ?: emptySet())
    }
    internal val searchDocument: PhotoSearchDocument by lazy(LazyThreadSafetyMode.PUBLICATION) {
        PhotoSearchDocument(category, tags, resolvedCity, metadata.timeOfDay, metadata.month,
            source.name, labels, searchableTags, payment?.provider, payment?.direction)
    }
}


data class SourceBatch(
    val photos: List<PhotoSource>,
    val limitReached: Boolean = false,
    val depthLimitReached: Boolean = false,
    val unreadableFolders: Int = 0
)

object FolderScanner {
    private val accepted = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "bmp")
    const val MAX_PHOTOS = 900
    private const val MAX_DEPTH = 6
    private val projection = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE
    )

    private data class Child(val uri: Uri, val name: String?, val directory: Boolean, val bytes: Long)

    /**
     * Query child metadata together rather than making several provider IPCs per DocumentFile.
     * Use the same tree-scoped document URIs for reading, exact original verification and moves.
     */
    suspend fun scan(context: Context, treeUri: Uri): SourceBatch = withContext(Dispatchers.IO) {
        val tree = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalArgumentException("Unable to open selected folder")
        if (!tree.isDirectory) throw IllegalArgumentException("Selected item is not a folder")
        val files = mutableListOf<PhotoSource>()
        val pending = ArrayDeque<Pair<Uri, Int>>()
        val visited = mutableSetOf(tree.uri)
        val seenFiles = mutableSetOf<Uri>()
        var depthLimited = false
        var unavailable = 0
        var limited = false
        pending.add(tree.uri to 0)
        while (pending.isNotEmpty() && !limited) {
            coroutineContext.ensureActive()
            val (folder, depth) = pending.removeFirst()
            try {
                children(context, treeUri, folder) { child ->
                    if (child.directory) {
                        if (depth < MAX_DEPTH) {
                            if (visited.add(child.uri)) pending.add(child.uri to (depth + 1))
                        } else if (child.uri !in visited) {
                            depthLimited = true
                        }
                    } else if (child.name != null &&
                        child.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in accepted &&
                        seenFiles.add(child.uri)) {
                        if (files.size == MAX_PHOTOS) limited = true
                        else files.add(PhotoSource(child.uri, folder, child.name, child.bytes))
                    }
                    !limited
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (depth == 0) throw error
                unavailable++
            }
        }
        SourceBatch(files.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            limited, depthLimited, unavailable)
    }

    private suspend fun children(
        context: Context, treeUri: Uri, folder: Uri, consume: (Child) -> Boolean
    ) {
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri, DocumentsContract.getDocumentId(folder)
        )
        // Some third-party providers expose only document IDs. Fall back to individual
        // metadata reads for those providers, before consuming any rows.
        val fastCursor = try {
            resolver.query(childrenUri, projection, null, null, null)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
        fastCursor?.use { cursor ->
            val idColumn = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
            val sizeColumn = cursor.getColumnIndex(Document.COLUMN_SIZE)
            if (idColumn >= 0 && nameColumn >= 0 && mimeColumn >= 0 && sizeColumn >= 0) {
                while (cursor.moveToNext()) {
                    coroutineContext.ensureActive()
                    val id = cursor.getString(idColumn) ?: continue
                    val child = Child(DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                        cursor.getString(nameColumn), cursor.getString(mimeColumn) == Document.MIME_TYPE_DIR,
                        if (cursor.isNull(sizeColumn)) -1L else cursor.getLong(sizeColumn))
                    if (!consume(child)) break
                }
                return
            }
        }
        resolver.query(childrenUri, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            while (cursor.moveToNext()) {
                coroutineContext.ensureActive()
                val id = cursor.getString(idColumn) ?: continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                val doc = DocumentFile.fromSingleUri(context, uri) ?: continue
                val directory = doc.isDirectory
                if (!directory && !doc.isFile) continue
                if (!consume(Child(uri, doc.name, directory, doc.length()))) break
            }
        } ?: throw IllegalStateException("Could not read the folder contents")
    }
}
