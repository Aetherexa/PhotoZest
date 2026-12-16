package com.aetherexa.photoflow.data

import com.aetherexa.photoflow.core.GALLERY_QUERY_LIMIT
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun createGallerySearchModel(): GallerySearchModel = NanoGallerySearchModel()

private class NanoGallerySearchModel : GallerySearchModel {
    private val client = lazy { Generation.getClient() }

    override suspend fun status(): SearchModelStatus = withContext(Dispatchers.Default) {
        when (client.value.checkStatus()) {
            FeatureStatus.AVAILABLE -> SearchModelStatus.READY
            FeatureStatus.DOWNLOADABLE -> SearchModelStatus.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> SearchModelStatus.DOWNLOADING
            else -> SearchModelStatus.UNAVAILABLE
        }
    }

    override suspend fun download(): SearchModelStatus {
        if (status() == SearchModelStatus.DOWNLOADABLE) {
            client.value.download().collect { /* The status is checked after the flow completes. */ }
        }
        return status()
    }

    override suspend fun rewrite(query: String): String? = withContext(Dispatchers.Default) {
        if (status() != SearchModelStatus.READY) return@withContext null
        // Supply the request text only. People groups, photos, and metadata stay in the local retriever.
        val input = JSONObject().put("request", query.take(GALLERY_QUERY_LIMIT))
        val prompt = """
            Rewrite the photo search request as one short English search phrase.
            Return only a JSON object with a string field named "query".
            Keep any requested names, places, albums, dates, AND/OR, and exclusions.
            Translate Hinglish to English where possible and keep the search subject.
            Use concrete scene words and categories like group photos, portraits, landscapes, or screenshots.
            Do not infer names, dates, locations, photo IDs or facts. Do not answer the request.
            Example input: {"request":"pichle mahine ki group wali tasveeren"}
            Example output: {"query":"group photos from last month"}
            Input: $input
        """.trimIndent()
        val request = generateContentRequest(TextPart(prompt)) {
            temperature = 0f
            maxOutputTokens = 96
        }
        val response = client.value.generateContent(request).candidates.firstOrNull()?.text?.trim()
        if (response.isNullOrEmpty() || response.length > 1024) return@withContext null
        val json = runCatching { JSONObject(response) }.getOrNull() ?: return@withContext null
        if (json.length() != 1 || json.opt("query") !is String) return@withContext null
        json.getString("query").trim().takeIf { it.isNotEmpty() && it.length <= GALLERY_QUERY_LIMIT }
    }

    override fun close() {
        if (client.isInitialized()) client.value.close()
    }
}
