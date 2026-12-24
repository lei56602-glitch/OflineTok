/*
 * Copyright 2025 sheik
 *
 * Created by sheik on 08-04-2025.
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
 * Adapted from Gallery's MediaFile thumbnail cell.
 * Changes: image-only, Coil 2, simplified Chinese, host Material 3, no video badges.
 */
package com.oflinetok.app.gallery

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.runtime.Composable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import com.oflinetok.app.ui.MediaSelectionMark
import com.oflinetok.app.ui.MediaSurface
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import android.net.Uri
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PhotoGrid(
    photos: List<GalleryPhoto>,
    onOpen: (GalleryPhoto) -> Unit,
    onManage: (GalleryPhoto) -> Unit,
    modifier: Modifier = Modifier,
    selected: Set<Uri>? = null,
    onToggle: (Uri)->Unit = {},
    state:LazyGridState=rememberLazyGridState(),
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding=PaddingValues(6.dp),
        state = state,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier,
    ) {
        items(photos, key = { it.uri.toString() }) { value ->
            val context = LocalContext.current
            val request = remember(value.uri, value.dateModified, value.size) {
                val key = photoThumbKey(value)
                ImageRequest.Builder(context)
                    .data(value.uri)
                    .size(320, 320)
                    .memoryCacheKey(key)
                    .diskCacheKey(key)
                    .crossfade(false)
                    .build()
            }
            val checked=selected?.contains(value.uri)==true
            val scale by animateFloatAsState(if(checked).94f else 1f,spring(),label="selectedPhoto")
            Box(Modifier.aspectRatio(1f).graphicsLayer{scaleX=scale;scaleY=scale}.clip(RoundedCornerShape(10.dp)).background(MediaSurface)
                .combinedClickable(onClick = { if(selected!=null) onToggle(value.uri) else onOpen(value) }, onLongClick = { onToggle(value.uri) })) {
                AsyncImage(
                    model = request, contentDescription = value.name,
                    contentScale = ContentScale.Crop,
                    error = rememberVectorPainter(Icons.Filled.Image),
                    modifier = Modifier.fillMaxSize(),
                )
                if(selected!=null) MediaSelectionMark(checked,Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
    }
}
