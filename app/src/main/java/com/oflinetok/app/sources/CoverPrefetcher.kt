package com.oflinetok.app.sources

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal object CoverPrefetcher {
    fun request(context: Context, address: String, sourceId:String=""): ImageRequest =
        ImageRequest.Builder(context)
            .data(address)
             .memoryCacheKey(if(sourceId.isBlank())address else "authorized-cover:"+sourceId+":"+address)
            .diskCacheKey(address)
            .apply{if(sourceId.isNotBlank()){setParameter("source-access-id",sourceId);diskCachePolicy(coil.request.CachePolicy.DISABLED)}}
            .setParameter(RemoteCoverFetcher.REQUEST_PARAMETER, true)
            .size(420, 630)
            .precision(Precision.INEXACT)
            .crossfade(120)
            .build()

    /** Warm the next few rows; visible requests keep priority over the speculative queue. */
    suspend fun prefetch(context: Context, addresses: List<String>) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val valid = addresses.map { SourceArtwork.resolve("", it) }.filter { it.isNotBlank() }.distinct()
        for (batch in valid.chunked(2)) coroutineScope {
            batch.map { url -> async { app.imageLoader.execute(request(app, url)) } }.awaitAll()
        }
        Unit
    }
}
