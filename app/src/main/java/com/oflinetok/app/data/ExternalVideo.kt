package com.oflinetok.app.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File

data class ExternalVideoRequest(val uri: Uri, val mime: String?, val sequence: Long)

private val legacyVideoMimeTypes = setOf(
    "application/x-matroska", "application/vnd.rn-realmedia", "application/vnd.rn-realmedia-vbr",
    "application/x-shockwave-flash", "application/mp4", "application/mxf",
)

/** Resolve only the user-selected local file. Do not enumerate the provider or ask for gallery access. */
@Suppress("DEPRECATION")
fun readExternalVideo(context: Context, request: ExternalVideoRequest): VideoItem? {
    val uri = request.uri
    if (uri.scheme != "content" && uri.scheme != "file") return null
    val resolver = context.contentResolver
    var name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
    var size = 0L
    var absolute: String? = null
    var relative = ""
    var duration = 0L
    if (uri.scheme == "file") {
        val file = uri.path?.let(::File) ?: return null
        if (!file.isFile || !file.canRead()) return null
        name = file.name
        size = file.length()
        absolute = file.absolutePath
    } else {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)?.takeIf { it.isNotBlank() } ?: name
                    size = c.getLong(1)
                }
            }
        }
        if (uri.authority == "media") {
            runCatching {
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA, MediaStore.Video.Media.DURATION), null, null, null)?.use { c ->
                    if (c.moveToFirst()) { absolute = c.getString(0); duration = c.getLong(1) }
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                    if (c.moveToFirst()) relative = c.getString(0).orEmpty()
                }
            }
        }
        if (!runCatching { resolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)) return null
    }
    val mime = (runCatching { resolver.getType(uri) }.getOrNull() ?: request.mime).orEmpty().lowercase()
    val extension = name.substringAfterLast('.', "").lowercase()
    if (mime.startsWith("image/") || mime.startsWith("audio/")) return null
    if (!mime.startsWith("video/") && mime !in legacyVideoMimeTypes && extension !in StorageScanner.VIDEO_EXTENSIONS) return null
    if (name.isBlank()) name = "外部视频"
    return VideoItem(
        id = VideoRepository.stableId("external:$uri"),
        uri = uri, name = name.substringBeforeLast('.'), durationMs = duration,
        dateAdded = 0L, folder = absolute?.let { File(it).parentFile?.name },
        fileName = name, path = relative, size = size, absolutePath = absolute,
        externalReadOnly = true,
    )
}

/** Returns the actual absolute path if Android exposes it; never invent a storage root. */
@Suppress("DEPRECATION")
fun videoAbsolutePath(context: Context, video: VideoItem): String? {
    if (video.uri.scheme == "file") return video.uri.path
    if (video.uri.authority == "media") {
        val current = runCatching {
            context.contentResolver.query(video.uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        if (!current.isNullOrBlank() && current.startsWith('/')) return current
    }
    return video.absolutePath?.takeIf { it.startsWith('/') }
}
