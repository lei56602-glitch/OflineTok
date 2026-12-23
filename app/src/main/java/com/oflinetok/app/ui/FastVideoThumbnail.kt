package com.oflinetok.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.oflinetok.app.data.VideoItem
import com.oflinetok.app.data.VideoThumbnails

@Composable
internal fun FastVideoThumbnail(
    video: VideoItem,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    val store = remember(context.applicationContext) { VideoThumbnails.get(context) }
    val cacheKey = remember(video) { store.key(video) }
    key(cacheKey) {
        val bitmap by produceState(initialValue = store.peek(cacheKey), cacheKey) {
            if (value == null) value = store.load(video)
        }
        val image = bitmap?.let { remember(it) { it.asImageBitmap() } }
        if (image != null) {
            Image(image, contentDescription = video.name, contentScale = contentScale, modifier = modifier)
        } else {
            Box(modifier.background(Color(0xFF202020)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = video.name, tint = Color.Gray, modifier = Modifier.size(26.dp))
            }
        }
    }
}
