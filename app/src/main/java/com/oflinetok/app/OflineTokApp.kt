package com.oflinetok.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.oflinetok.app.sources.RemoteCoverFetcher
import com.github.catvod.Runtime
import com.github.catvod.utils.DiagLog

class OflineTokApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Runtime.set(this)
        DiagLog.install(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
                add(SvgDecoder.Factory())
                add(RemoteCoverFetcher.Factory())
            }
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("cover_cache")).maxSizeBytes(150L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
}
