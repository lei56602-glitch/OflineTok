package com.oflinetok.app.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/** Shared local thumbnail cache; no network, never changes source videos. */
internal class VideoThumbnails private constructor(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.cacheDir, "video-covers-v1")
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val failed = LruCache<String, Long>(256)
    private val locks = Array(32) { Mutex() }
    private val decodeSlots = Semaphore(2)
    private val prefetchSlot = Semaphore(1)
    private val writes = AtomicInteger()
    private val cleanup = Mutex()

    fun key(video: VideoItem): String =
        "${video.uri}|${video.size}|${video.dateModified}|${video.fileName}"
    fun peek(key: String): Bitmap? = memory.get(key)
    suspend fun evict(video:VideoItem) {
        val cacheKey=key(video)
        withContext(Dispatchers.IO){
            locks[(cacheKey.hashCode() and Int.MAX_VALUE)%locks.size].withLock{
                memory.remove(cacheKey);failed.remove(cacheKey)
                File(directory,digest(cacheKey)+".jpg").delete()
                File(directory,digest(cacheKey)+".jpg.tmp").delete()
            }
        }
    }

    suspend fun load(video: VideoItem, prefetch: Boolean = false): Bitmap? {
        val key = key(video)
        peek(key)?.let { return it }
        val lastFailure = failed.get(key)
        if (lastFailure != null && SystemClock.elapsedRealtime() - lastFailure < 30_000) return null
        return withContext(Dispatchers.IO) {
            val action: suspend () -> Bitmap? = {
                locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
                    peek(key)?.let { return@withLock it }
                    val file = File(directory, digest(key) + ".jpg")
                    val cached = if (file.isFile) BitmapFactory.decodeFile(file.path) else null
                    if (cached != null) {
                        memory.put(key, cached)
                        return@withLock cached
                    }
                    currentCoroutineContext().ensureActive()
                    val bitmap = decodeSlots.withPermit {
                        currentCoroutineContext().ensureActive()
                        decode(video)
                    }
                    if (bitmap == null) {
                        failed.put(key, SystemClock.elapsedRealtime())
                        return@withLock null
                    }
                    memory.put(key, bitmap)
                    write(file, bitmap)
                    if (writes.getAndIncrement() % 32 == 0) {
                        cleanup.withLock { trimDisk() }
                    }
                    bitmap
                }
            }
            if (prefetch) prefetchSlot.withPermit { action() } else action()
        }
    }

    private fun digest(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Suppress("DEPRECATION")
    private fun decode(video: VideoItem): Bitmap? {
        // MediaStore's system thumbnail cache is the fastest path for gallery videos.
        if (video.uri.scheme == "content") {
            val system = runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    app.contentResolver.loadThumbnail(video.uri, Size(320, 480), null)
                } else {
                    MediaStore.Video.Thumbnails.getThumbnail(
                        app.contentResolver, ContentUris.parseId(video.uri),
                        MediaStore.Video.Thumbnails.MINI_KIND, null,
                    )
                }
            }.getOrNull()
            if (system != null) return bounded(system)
        }
        // Decode only a small keyframe for files that are not in the gallery index.
        val retriever = MediaMetadataRetriever()
        return try {
            if (video.uri.scheme == "file") retriever.setDataSource(requireNotNull(video.uri.path))
            else retriever.setDataSource(app, video.uri)
            val frame = if (Build.VERSION.SDK_INT >= 27)
                retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 480)
            else retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            frame?.let(::bounded)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun bounded(bitmap: Bitmap): Bitmap {
        val ratio = minOf(1f, 320f / bitmap.width, 480f / bitmap.height)
        if (ratio >= 1f) return bitmap
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun write(file: File, bitmap: Bitmap) {
        val temp = File(file.path + ".tmp")
        runCatching {
            directory.mkdirs()
            val ok = temp.outputStream().buffered().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            if (ok) temp.renameTo(file)
        }
        if (temp.exists()) temp.delete()
    }

    private fun trimDisk() {
        val files = directory.listFiles()?.filter { it.extension == "jpg" }?.sortedBy { it.lastModified() } ?: return
        var bytes = files.sumOf { it.length() }
        var count = files.size
        for (file in files) {
            if (bytes <= 96L * 1024 * 1024 && count <= 3000) break
            val length = file.length()
            if (file.delete()) { bytes -= length; count-- }
        }
    }

    companion object {
        @Volatile private var instance: VideoThumbnails? = null
        fun get(context: Context): VideoThumbnails = instance ?: synchronized(this) {
            instance ?: VideoThumbnails(context).also { instance = it }
        }
    }
}
