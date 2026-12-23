package com.oflinetok.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import com.oflinetok.app.data.VideoThumbnails
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.oflinetok.app.data.VideoItem
import com.oflinetok.app.data.VideoMeta

/** Three-column grid of 9:16 thumbnails, like a TikTok profile. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoGrid(
    videos: List<VideoItem>,
    meta: Map<Long, VideoMeta>,
    onOpen: (index: Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val singleAction = LocalVideoSingleAction.current
    val context = LocalContext.current
    val state = rememberLazyGridState()
    LaunchedEffect(state, videos) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged().collectLatest { last ->
                if (last >= 0) {
                    delay(180) // Do not queue old pages while the user scrolls rapidly.
                    for (index in (last + 1)..minOf(last + 6, videos.lastIndex)) {
                        VideoThumbnails.get(context).load(videos[index], prefetch = true)
                    }
                }
            }
    }
    val batchRemoved = LocalBatchVideoRemoved.current
    val batchRefresh = LocalBatchVideoRefresh.current
    BatchMediaPanel(videos.filterNot { it.externalReadOnly }.map { BatchMedia(it.uri,it.fileName,"video/"+it.fileName.substringAfterLast('.',"mp4").lowercase()) },
        onRemoved = { uri -> videos.firstOrNull { it.uri == uri }?.let(batchRemoved) }, onRefresh = batchRefresh, modifier = modifier.fillMaxSize(), onSingleAction = {uri,mode -> videos.firstOrNull{it.uri==uri}?.let{singleAction(it,mode)} }) { selected, toggle, gridModifier ->
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        contentPadding = PaddingValues(start=6.dp,end=6.dp,top=6.dp,bottom=8.dp),
        modifier = gridModifier.fillMaxWidth(),
    ) {
        items(videos.size, key = { videos[it].id }) { index ->
            val video = videos[index]
            val m = meta[video.id]
            val checked=selected?.contains(video.uri)==true
            val scale by animateFloatAsState(if(checked).94f else 1f,spring(),label="selectedVideo")
            Box(
                Modifier
                    .aspectRatio(9f / 16f)
                    .graphicsLayer { scaleX=scale;scaleY=scale }
                    .clip(RoundedCornerShape(10.dp))
                    .background(MediaSurface)
                    .combinedClickable(onClick = { if(selected != null) { if(!video.externalReadOnly) toggle(video.uri) } else onOpen(index) }, onLongClick = { if(!video.externalReadOnly) toggle(video.uri) }),
            ) {
                FastVideoThumbnail(video, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if(selected != null && !video.externalReadOnly) MediaSelectionMark(checked,Modifier.align(Alignment.TopEnd).padding(6.dp))
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Column {
                    // Keep the cover clean; the filename remains available in the viewer and details.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (video.durationMs > 0) {
                            Text(formatDuration(video.durationMs), color = Color.White, fontSize = 11.sp)
                        }
                        if (m?.liked == true) {
                            Icon(Icons.Filled.Favorite, null, tint = TokPink, modifier = Modifier.size(12.dp))
                        }
                        if (m?.favorite == true) {
                            Icon(Icons.Filled.Star, null, tint = TokGold, modifier = Modifier.size(12.dp))
                        }
                    }
                    }
                }
            }
        }
    }
    }
}

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
