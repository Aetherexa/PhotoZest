package com.aetherexa.photoflow.data

internal enum class SearchModelStatus { UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, READY }

internal interface GallerySearchModel : AutoCloseable {
    suspend fun status(): SearchModelStatus
    suspend fun download(): SearchModelStatus
    suspend fun rewrite(query: String): String?
}
