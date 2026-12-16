package com.aetherexa.photoflow.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.PhotoMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class LibraryAccess { NONE, SELECTED, FULL }

internal object DeviceLibrary {
    val uri: Uri get() = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun access(context: Context): LibraryAccess {
        fun granted(permission: String) =
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES) -> LibraryAccess.FULL
            Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ->
                LibraryAccess.SELECTED
            Build.VERSION.SDK_INT < 33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> LibraryAccess.FULL
            else -> LibraryAccess.NONE
        }
    }

    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** List every currently accessible image without opening or decoding its contents. */
    suspend fun read(context: Context): List<LibraryMedia> = withContext(Dispatchers.IO) {
        require(access(context) != LibraryAccess.NONE) { "Photo access is required" }
        val resolver = context.contentResolver
        val storeVersion = if (Build.VERSION.SDK_INT >= 29)
            runCatching { MediaStore.getVersion(context) }.getOrDefault("") else "legacy"
        val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        val volumeCols = if (Build.VERSION.SDK_INT >= 29) cols + MediaStore.MediaColumns.VOLUME_NAME else cols
        val projection = if (Build.VERSION.SDK_INT >= 30)
            volumeCols + MediaStore.MediaColumns.GENERATION_MODIFIED else volumeCols
        val result = ArrayList<LibraryMedia>()
        val seen = HashSet<String>()
        val cursor = resolver.query(uri, projection, null, null, null)
            ?: throw IllegalStateException("The photo library is temporarily unavailable")
        cursor.use { c ->
            val indices = projection.associateWith { c.getColumnIndex(it) }
            fun string(key: String): String? = indices[key]?.let {
                if (it < 0 || c.isNull(it)) null else c.getString(it)
            }
            fun number(key: String): Long = indices[key]?.let {
                if (it < 0 || c.isNull(it)) 0 else c.getLong(it)
            } ?: 0
            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                val id = number(MediaStore.Images.Media._ID)
                if (id <= 0) continue
                val volume = if (Build.VERSION.SDK_INT >= 29) string(MediaStore.MediaColumns.VOLUME_NAME) else null
                val base = if (Build.VERSION.SDK_INT >= 29 && volume != null)
                    MediaStore.Images.Media.getContentUri(volume) else uri
                val content = ContentUris.withAppendedId(base, id)
                if (!seen.add(content.toString())) continue
                val name = string(MediaStore.Images.Media.DISPLAY_NAME) ?: "Photo $id"
                val size = number(MediaStore.Images.Media.SIZE)
                val width = number(MediaStore.Images.Media.WIDTH).toInt()
                val height = number(MediaStore.Images.Media.HEIGHT).toInt()
                val taken = number(MediaStore.Images.Media.DATE_TAKEN)
                val modified = number(MediaStore.Images.Media.DATE_MODIFIED)
                val generation = number(MediaStore.MediaColumns.GENERATION_MODIFIED)
                val signature = listOf("v1", storeVersion, name, size, width, height, taken, modified, generation)
                    .joinToString("|")
                result.add(LibraryMedia(PhotoSource(content, Uri.EMPTY, name, size), signature,
                    width, height, if (taken > 0) taken else modified * 1000,
                    if (taken > 0) "MediaStore capture date" else "File modification date",
                    "${volume.orEmpty()}:${string(MediaStore.Images.Media.BUCKET_ID) ?: "other"}",
                    string(MediaStore.Images.Media.BUCKET_DISPLAY_NAME) ?: "Other photos"))
            }
        }
        result.sortedWith(compareByDescending<LibraryMedia> { it.timeMillis }.thenByDescending { it.id })
    }
}

internal data class LibraryMedia(
    val source: PhotoSource, val version: String, val width: Int, val height: Int,
    val timeMillis: Long, val timeSource: String, val bucketId: String, val bucketName: String
) {
    val id: String = source.uri.toString()
    val capturedAt: String? = if (timeMillis > 0) runCatching {
        Instant.ofEpochMilli(timeMillis).atZone(ZoneId.systemDefault()).format(CLOCK)
    }.getOrNull() else null
    val date: String? get() = capturedAt?.take(10)
    private companion object {
        val CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    }
    fun placeholder() = PhotoItem(source, width, height, 0L, Category.REVIEW, 0f,
        "Waiting for on-device analysis", emptySet(), "",
        metadata = PhotoMetadata(capturedAt = capturedAt, timeSource = timeSource),
        visualTags = setOf(bucketName))
}

internal data class LibraryEntry(
    val media: LibraryMedia, val analysis: PhotoItem? = null,
    val facesIndexed: Boolean = false, val failed: Boolean = false
) {
    val photo: PhotoItem by lazy(LazyThreadSafetyMode.PUBLICATION) { analysis ?: media.placeholder() }
    val id get() = media.id
    val date get() = analysis?.metadata?.date ?: media.date
}
