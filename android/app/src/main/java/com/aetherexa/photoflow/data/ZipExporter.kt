package com.aetherexa.photoflow.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.Deflater
import kotlin.coroutines.coroutineContext

internal data class OriginalZipPhoto(val name: String, val open: () -> InputStream)

/** Stream original bytes to a user-chosen document. Never modify/delete source files. */
object ZipExporter {
    private val compressedImageTypes = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif")
    private fun safeName(raw: String): String = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        .trim('.').take(100).ifBlank { "photo.jpg" }
    private fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
    private fun entryName(index: Int, name: String) =
        "${(index + 1).toString().padStart(4, '0')}_${safeName(name)}"

    private suspend fun ZipOutputStream.copyPhoto(
        path: String, open: () -> InputStream, buffer: ByteArray
    ) {
        coroutineContext.ensureActive()
        open().use { input ->
            putNextEntry(ZipEntry(path))
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                write(buffer, 0, count)
            }
            closeEntry()
        }
    }

    private fun openOriginal(resolver: ContentResolver, item: PhotoItem): InputStream =
        resolver.openInputStream(item.source.uri)
            ?: throw IOException("Source image not available: ${item.source.name}")

    /** Write only the requested photos, once each, with their original bytes. */
    internal suspend fun exportOriginals(
        resolver: ContentResolver,
        output: Uri,
        items: List<PhotoItem>,
        onProgress: suspend (Int) -> Unit
    ) {
        try {
            withContext(Dispatchers.IO) {
                val stream = resolver.openOutputStream(output, "wt")
                    ?: throw IOException("Cannot open export destination")
                writeOriginals(stream, items.map { item ->
                    OriginalZipPhoto(item.source.name) { openOriginal(resolver, item) }
                }, onProgress)
            }
        } catch (error: Exception) {
            val deleted = discardIncomplete(resolver, output)
            if (error is CancellationException) throw error
            val message = if (deleted) "Couldn't save the ZIP. Check the photos and destination."
                else "Couldn't save the ZIP. An incomplete file may remain at the destination."
            throw IOException(message, error)
        }
    }

    internal suspend fun writeOriginals(
        output: OutputStream, items: List<OriginalZipPhoto>, onProgress: suspend (Int) -> Unit
    ) {
        ZipOutputStream(output.buffered(64 * 1024)).use { zip ->
            val buffer = ByteArray(64 * 1024)
            for ((index, item) in items.withIndex()) {
                // JPEG, PNG, HEIC and WebP are already compressed; keep one-pass ZIP streaming
                // without burning CPU trying to recompress them. BMP still benefits from DEFLATE.
                val extension = item.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                zip.setLevel(if (extension in compressedImageTypes) Deflater.NO_COMPRESSION else Deflater.BEST_SPEED)
                zip.copyPhoto(entryName(index, item.name), item.open, buffer)
                onProgress(index + 1)
            }
        }
    }

    internal suspend fun discardIncomplete(resolver: ContentResolver, output: Uri): Boolean =
        withContext(NonCancellable + Dispatchers.IO) {
            // This URI comes from CreateDocument and refers only to the new export.
            runCatching { DocumentsContract.deleteDocument(resolver, output) }.getOrDefault(false)
        }

    suspend fun export(
        resolver: ContentResolver,
        output: Uri,
        items: List<PhotoItem>,
        includeSmartCollections: Boolean,
        onProgress: suspend (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val stream = resolver.openOutputStream(output, "w") ?: throw IOException("Cannot open export destination")
        stream.use { os -> ZipOutputStream(os.buffered(64 * 1024)).use { zip ->
            val csvRows = mutableListOf("name,folder,confidence,reason,tags,labels,width,height,bytes")
            val buffer = ByteArray(64 * 1024)
            for ((index, item) in items.withIndex()) {
                coroutineContext.ensureActive()
                val filename = entryName(index, item.source.name)
                val open = { openOriginal(resolver, item) }
                zip.copyPhoto("${item.category.folder}/$filename", open, buffer)
                if (includeSmartCollections) {
                    for (tag in item.tags) {
                        zip.copyPhoto("Smart Collections/${tag.folder}/$filename", open, buffer)
                    }
                }
                csvRows += listOf(
                    item.source.name, item.category.folder, "%.2f".format(java.util.Locale.US, item.confidence),
                    item.reason, item.tags.joinToString("; ") { it.display }, item.labels,
                    item.width.toString(), item.height.toString(), item.source.bytes.toString()
                ).joinToString(",") { csv(it) }
                onProgress(index + 1)
            }
            zip.putNextEntry(ZipEntry("classification-manifest.csv"))
            zip.write(csvRows.joinToString("\n", postfix="\n").toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("README.txt"))
            zip.write(("PhotoFlow Android • Aetherexa\n\n" +
                "Photos sorted into one primary category each. Smart Collections are optional COPIES.\n" +
                "AI, blur, framing and duplicate results are only suggestions. Manually verify before sharing.\n" +
                "Original photos on device were not modified.\n").toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }}
    }
}
