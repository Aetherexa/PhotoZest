package com.aetherexa.photoflow.data

import android.content.ContentResolver
import android.content.res.AssetManager

@Suppress("UNUSED_PARAMETER")
internal fun openPeopleAnalyzer(resolver: ContentResolver, assets: AssetManager): PeopleAnalyzer =
    error("People grouping is disabled in this build")
