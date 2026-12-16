package com.aetherexa.photoflow.core

import com.aetherexa.photoflow.data.OriginalZipPhoto
import com.aetherexa.photoflow.data.ZipExporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class PeopleZipTest {
    @Test
    fun exportContainsOnlyTheChosenOriginalBytesWithUniqueEntryNames() = runBlocking {
        val first = byteArrayOf(1, 2, 3, 4)
        val second = byteArrayOf(5, 6, 7)
        val zip = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        ZipExporter.writeOriginals(zip, listOf(
            OriginalZipPhoto("image.jpg") { first.inputStream() },
            OriginalZipPhoto("image.jpg") { second.inputStream() }
        )) { progress.add(it) }

        ZipInputStream(zip.toByteArray().inputStream()).use { archive ->
            assertEquals("0001_image.jpg", archive.nextEntry.name)
            assertArrayEquals(first, archive.readBytes())
            assertEquals("0002_image.jpg", archive.nextEntry.name)
            assertArrayEquals(second, archive.readBytes())
            assertNull(archive.nextEntry)
        }
        assertEquals(listOf(1, 2), progress)
    }

    @Test
    fun switchesCompressionBetweenImageTypesWithoutChangingBytes() = runBlocking {
        val sources = listOf(
            "portrait.JPG" to ByteArray(321_000) { (it * 37).toByte() },
            "image.bmp" to ByteArray(100_000) { 3 },
            "landscape.heic" to ByteArray(195_000) { (it * 53).toByte() }
        )
        val zip = ByteArrayOutputStream()
        ZipExporter.writeOriginals(zip, sources.map { (name, bytes) ->
            OriginalZipPhoto(name) { bytes.inputStream() }
        }) {}
        ZipInputStream(zip.toByteArray().inputStream()).use { archive ->
            sources.forEachIndexed { index, (name, bytes) ->
                assertEquals("${(index + 1).toString().padStart(4, '0')}_$name", archive.nextEntry.name)
                assertArrayEquals(bytes, archive.readBytes())
            }
            assertNull(archive.nextEntry)
        }
    }
}
