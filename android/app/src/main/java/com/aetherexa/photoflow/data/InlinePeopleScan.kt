package com.aetherexa.photoflow.data

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import com.aetherexa.photoflow.core.PeopleGrouper
import com.aetherexa.photoflow.core.PersonGroup

/** One serial model session per import. A failure in People must not discard sorted photos. */
internal class InlinePeopleScan(private val open: () -> PeopleAnalyzer) : AutoCloseable {
    private var analyzer: PeopleAnalyzer? = null
    private var grouper: PeopleGrouper? = PeopleGrouper()
    val available: Boolean get() = grouper != null

    suspend fun add(photoId: String, image: Bitmap) {
        val groups = grouper ?: return
        try {
            val model = analyzer ?: open().also { analyzer = it }
            groups.addPhoto(photoId, model.readFaces(image))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            fail()
        } catch (_: LinkageError) {
            fail()
        }
    }

    fun finish(checkActive: () -> Unit): List<PersonGroup>? =
        grouper?.groups(checkActive)

    private fun fail() {
        grouper = null
        close()
    }

    override fun close() {
        val model = analyzer
        analyzer = null
        // Resource-release failure must not invalidate the completed classification pass.
        try {
            model?.close()
        } catch (_: Exception) {
            grouper = null
        } catch (_: LinkageError) {
            grouper = null
        }
    }
}
