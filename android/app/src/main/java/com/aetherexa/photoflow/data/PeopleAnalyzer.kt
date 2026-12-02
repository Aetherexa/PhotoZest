package com.aetherexa.photoflow.data

import android.net.Uri
import com.aetherexa.photoflow.core.FaceCandidate

internal interface PeopleAnalyzer : AutoCloseable {
    /** Returns null when the photo cannot be read. An empty list means no face was suitable. */
    suspend fun readFaces(uri: Uri): List<FaceCandidate>?
}
