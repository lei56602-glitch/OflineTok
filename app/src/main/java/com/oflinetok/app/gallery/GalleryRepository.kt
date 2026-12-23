/*
 * Copyright 2024 Zakir Sheikh
 *
 * Created by Zakir Sheikh on 11-07-2024.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/*
 * Adapted from Gallery's MediaFile model for 小李视频.
 * Changes: image-only fields, actual volume URI, separate photo permission and query.
 */
package com.oflinetok.app.gallery

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat

internal data class GalleryPhoto(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val albumId: String,
    val album: String,
    val dateAdded: Long,
    val dateModified: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val absolutePath: String? = null,
)

internal val photoPermissions: Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    Build.VERSION.SDK_INT <= 28 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

internal fun hasPhotoPermission(context: Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED ||
        hasPartialPhotoAccess(context)
}

internal fun hasPartialPhotoAccess(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 34 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

/** Intentionally never queries MediaStore.Video or MediaStore.Files. */
internal object GalleryRepository {
    val collection: Uri get() = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun photos(context: Context): List<GalleryPhoto> {
        val source = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else collection
        val projection = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT, MediaStore.MediaColumns.DATA,
        ) + if (Build.VERSION.SDK_INT >= 29) arrayOf(MediaStore.MediaColumns.VOLUME_NAME) else emptyArray<String>()
        val photos = mutableListOf<GalleryPhoto>()
        context.contentResolver.query(source, projection,
            "${MediaStore.Images.Media.MIME_TYPE} LIKE ?", arrayOf("image/%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val mime = cursor.getString(2).orEmpty()
                if (!mime.startsWith("image/", ignoreCase = true)) continue
                val id = cursor.getLong(0)
                val volume = if (Build.VERSION.SDK_INT >= 29) cursor.getString(11) else null
                val volumeUri = if (Build.VERSION.SDK_INT >= 29 && !volume.isNullOrBlank())
                    MediaStore.Images.Media.getContentUri(volume) else source
                photos += GalleryPhoto(
                    id = id, uri = ContentUris.withAppendedId(volumeUri, id),
                    name = cursor.getString(1) ?: "图片 $id", mimeType = mime,
                    albumId = (volume ?: "") + ":" + cursor.getString(3).orEmpty(),
                    album = cursor.getString(4)?.takeIf { it.isNotBlank() } ?: "其他图片",
                    dateAdded = cursor.getLong(5), dateModified = cursor.getLong(6),
                    size = cursor.getLong(7), width = cursor.getInt(8), height = cursor.getInt(9), absolutePath = cursor.getString(10),
                )
            }
        }
        return photos
    }
}
