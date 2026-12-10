package com.aetherexa.photoflow.data

import android.net.Uri
import android.graphics.Bitmap
import com.aetherexa.photoflow.core.FaceCandidate

internal interface PeopleAnalyzer : AutoCloseable {
    /** Returns null when the photo cannot be read. An empty list means no face was suitable. */
    suspend fun readFaces(uri: Uri): List<FaceCandidate>?
    /** Borrow an already decoded image. The caller retains ownership. */
    suspend fun readFaces(image: Bitmap): List<FaceCandidate>
}
