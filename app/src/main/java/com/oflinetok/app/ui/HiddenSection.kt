package com.oflinetok.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oflinetok.app.data.VideoItem

/** Me → Hidden: videos the user blocked, and duplicate copies hidden automatically. */
@Composable
fun HiddenSection(vm: AppViewModel) {
    val blocked by vm.blockedVideos.collectAsStateWithLifecycle()
    val duplicates by vm.duplicateCopies.collectAsStateWithLifecycle()
    val hideDuplicates by vm.hideDuplicates.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    var showDuplicates by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<VideoItem?>(null) }

    Column {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = !showDuplicates,
                onClick = { showDuplicates = false },
                label = { Text("已隐藏  ${blocked.size}") },
            )
            FilterChip(
                selected = showDuplicates,
                onClick = { showDuplicates = true },
                label = { Text("重复视频  ${duplicates.size}") },
            )
        }

        if (!showDuplicates) {
            if (blocked.isEmpty()) {
                EmptyMessage(
                    "暂无隐藏视频",
                    "通过更多 → 不再显示此视频隐藏的内容将出现在这里。",
                )
            } else {
                Hint("点击视频可恢复显示或播放。")
                VideoGrid(videos = blocked, meta = meta, onOpen = { selected = blocked[it] })
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("隐藏重复视频", modifier = Modifier.weight(1f))
                Switch(checked = hideDuplicates, onCheckedChange = vm::setHideDuplicates)
            }
            Hint(
                "同一视频文件保存多次时，" +
                    "仅播放其中一份，其余显示在此处。编辑或重新压缩后的" +
                    "文件视为不同视频，仍会显示。",
            )
            if (duplicates.isEmpty()) {
                EmptyMessage("未发现重复视频", "视频库中没有重复文件。")
            } else {
                val copies = duplicates.map { it.copy }
                VideoGrid(
                    videos = copies,
                    meta = meta,
                    onOpen = { index -> vm.openFeed("重复视频", copies, index, showHidden = true) },
                )
            }
        }
    }

    selected?.let { video ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("隐藏视频") },
            text = {
                Text(
                    listOfNotNull(video.name, video.folder?.let { "位于 $it" }).joinToString("\n"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setBlocked(video.id, false)
                    selected = null
                }) { Text("恢复显示") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        vm.openFeed("隐藏", blocked, blocked.indexOf(video).coerceAtLeast(0), showHidden = true)
                        selected = null
                    }) { Text("播放") }
                    TextButton(onClick = { selected = null }) { Text("取消") }
                }
            },
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}
