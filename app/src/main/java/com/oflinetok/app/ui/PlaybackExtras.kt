package com.oflinetok.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import com.oflinetok.app.data.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.io.File

internal class ScreenControls(context: Context) {
    private val activity = generateSequence(context) { c ->
        (c as? ContextWrapper)?.baseContext?.takeUnless { it === c }
    }.filterIsInstance<Activity>().firstOrNull()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    fun brightness(): Float = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: .5f
    fun volume(): Float = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
    fun setBrightness(value: Float) {
        activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = value.coerceIn(.02f, 1f) } }
    }
    fun setVolume(value: Float) {
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * maxVolume + .5f).toInt().coerceIn(0,maxVolume), 0) }
    }
}

private fun surfaceOf(view: View?): SurfaceView? {
    if (view is SurfaceView) return view.takeIf { it.holder.surface.isValid && it.width > 0 && it.height > 0 }
    if (view is ViewGroup) for (i in 0 until view.childCount) surfaceOf(view.getChildAt(i))?.let { return it }
    return null
}
private suspend fun copySurface(surface: SurfaceView): Bitmap? = suspendCancellableCoroutine { continuation ->
    val ratio = minOf(1f, 4096f / maxOf(surface.width, surface.height))
    val bitmap = Bitmap.createBitmap((surface.width * ratio).toInt().coerceAtLeast(1), (surface.height * ratio).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    try {
        PixelCopy.request(surface, bitmap, { status ->
            if (!continuation.isActive) bitmap.recycle()
            else if (status == PixelCopy.SUCCESS) continuation.resume(bitmap)
            else { bitmap.recycle(); continuation.resume(null) }
        }, Handler(Looper.getMainLooper()))
    } catch (_: Exception) { bitmap.recycle(); if (continuation.isActive) continuation.resume(null) }
}
internal suspend fun captureVideoFrame(context: Context, root: View?, item: VideoItem, position: Long): Boolean {
    val captured = surfaceOf(root)?.let { copySurface(it) }
    return withContext(Dispatchers.IO) {
        val bitmap = captured ?: runCatching {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(context, item.uri)
                if (Build.VERSION.SDK_INT >= 27) reader.getScaledFrameAtTime(position.coerceAtLeast(0L)*1000L, MediaMetadataRetriever.OPTION_CLOSEST, 1920, 1080)
                else reader.getFrameAtTime(position.coerceAtLeast(0L)*1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            } finally { reader.release() }
        }.getOrNull() ?: return@withContext false
        try {
            val name = "视频截帧_" + System.currentTimeMillis() + ".jpg"
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/小李视频")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
                try {
                    check(resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) } == true)
                    check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) > 0)
                } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "小李视频")
                dir.mkdirs()
                val file = File(dir, name)
                try { check(file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }) }
                catch (e: Exception) { file.delete(); throw e }
                MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf("image/jpeg"), null)
            }
            true
        } catch (_: Exception) { false } finally { bitmap.recycle() }
    }
}
