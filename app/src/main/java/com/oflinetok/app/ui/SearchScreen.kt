package com.oflinetok.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oflinetok.app.data.normalizeTag

@Composable
fun SearchScreen(vm: AppViewModel) {
    var smart by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(MediaBackground)
            .statusBarsPadding(),
    ) {
        Text("搜索",style=MaterialTheme.typography.headlineMedium,modifier=Modifier.padding(start=20.dp,top=8.dp))
        Row(
            Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = !smart, onClick = { smart = false }, label = { Text("# 标签") })
            FilterChip(
                selected = smart,
                onClick = { smart = true },
                label = { Text("智能搜索") },
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp), tint = TokCyan) },
            )
        }
        if (smart) SmartSearch(vm) else TagSearch(vm)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSearch(vm: AppViewModel) {
    val videos by vm.visibleVideos.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    val allAiTags by vm.allAiTags.collectAsStateWithLifecycle()
    val aiTags by vm.aiTags.collectAsStateWithLifecycle()
    val neverAi by vm.neverAiTags.collectAsStateWithLifecycle()
    // Searching covers both the user's tags and the AI's.
    fun tagsOf(v: com.oflinetok.app.data.VideoItem) = meta[v.id]?.tags.orEmpty() + aiTags[v.id].orEmpty()

    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(listOf<String>()) }
    var untagged by rememberSaveable { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    val restore = rememberRestoreLauncher(vm)

    val q = normalizeTag(query)
    val visibleTags = allTags.filter { q == null || it.tag.contains(q) || it.tag in selected }
    val visibleAiTags = allAiTags.filter { q == null || it.tag.contains(q) || it.tag in selected }

    // Selected tags must all match (AND). Typed text matches any tag containing it.
    val results = when {
        untagged -> videos.filter { meta[it.id]?.tags.isNullOrEmpty() }
        selected.isNotEmpty() -> videos.filter { v ->
            val tags = tagsOf(v)
            selected.all { it in tags } && (q == null || tags.any { it.contains(q) })
        }
        q != null -> videos.filter { v -> tagsOf(v).any { it.contains(q) } }
        else -> null
    }

    val resultTitle = when {
        untagged -> "未加标签"
        selected.isNotEmpty() -> selected.joinToString(" ") { "#$it" }
        else -> "#$q"
    }

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("按标签搜索") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "清除") }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )

        if (allTags.isEmpty() && allAiTags.isEmpty()) {
            EmptyMessage(
                "暂无标签",
                "点击播放页的 # 按钮添加标签，即可在这里搜索。",
            ) {
                TextButton(onClick = restore) { Text("从备份恢复标签") }
            }
            return@Column
        }

        if (results == null) SuggestionsBanner(vm)

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "标签",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (selected.isNotEmpty() || untagged) {
                TextButton(onClick = {
                    selected = emptyList()
                    untagged = false
                }) { Text("清除") }
            }
            TextButton(onClick = { managing = true }) { Text("管理") }
        }

        // When results are shown the tag cloud collapses to a scrollable row to make room.
        val chips: @Composable () -> Unit = {
            FilterChip(
                selected = untagged,
                onClick = {
                    untagged = !untagged
                    if (untagged) selected = emptyList()
                },
                label = { Text("未加标签") },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = TokCyan.copy(alpha = 0.3f)),
            )
            visibleTags.forEach { t ->
                FilterChip(
                    selected = t.tag in selected,
                    onClick = {
                        untagged = false
                        selected = if (t.tag in selected) selected - t.tag else selected + t.tag
                    },
                    label = { Text("#${t.tag}  ${t.count}") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = TokPink.copy(alpha = 0.35f)),
                )
            }
            if (visibleAiTags.isNotEmpty()) {
                // Full width, so in the tag cloud the AI's tags start on their own line.
                Text(
                    "\u2728 AI 标签",
                    style = MaterialTheme.typography.labelLarge,
                    color = TokCyan,
                    modifier = Modifier
                        .then(if (results == null) Modifier.fillMaxWidth() else Modifier)
                        .padding(top = 8.dp, bottom = 2.dp),
                )
            }
            visibleAiTags.forEach { t ->
                FilterChip(
                    selected = t.tag in selected,
                    onClick = {
                        untagged = false
                        selected = if (t.tag in selected) selected - t.tag else selected + t.tag
                    },
                    label = { Text("\u2728#${t.tag}  ${t.count}") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = TokCyan.copy(alpha = 0.35f)),
                )
            }
        }
        if (results == null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .verticalScroll(rememberScrollState()),
            ) { chips() }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
            ) { chips() }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${results.size} 个视频",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { vm.openFeed(resultTitle, results.shuffled(), 0) },
                    enabled = results.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("随机播放")
                }
            }

            if (results.isEmpty()) {
                EmptyMessage("未找到结果", "没有符合这些标签的视频。")
            } else {
                VideoGrid(
                    videos = results,
                    meta = meta,
                    onOpen = { index -> vm.openFeed(resultTitle, results, index) },
                )
            }
        }
    }

    if (managing) {
        ManageTagsDialog(
            tags = allTags,
            neverAi = neverAi,
            onAllowAi = { vm.setNeverAiTag(it, false) },
            onRename = { from, to ->
                vm.renameTag(from, to)
                selected = selected.map { if (it == from) normalizeTag(to) ?: it else it }.distinct()
            },
            onDelete = { tag ->
                vm.deleteTag(tag)
                selected = selected - tag
            },
            onDismiss = { managing = false },
        )
    }
}

@Composable
private fun ManageTagsDialog(
    tags: List<TagCount>,
    neverAi: Set<String>,
    onAllowAi: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        title = { Text("管理标签") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(tags, key = { it.tag }) { t ->
                    ListItem(
                        headlineContent = { Text("#${t.tag}") },
                        supportingContent = { Text("${t.count} 个视频") },
                        trailingContent = {
                            Row {
                                IconButton(onClick = { renaming = t.tag }) { Icon(Icons.Filled.Edit, "重命名") }
                                IconButton(onClick = { deleting = t.tag }) { Icon(Icons.Filled.Delete, "删除") }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
                // AI tags hidden with "Never suggest" can be brought back here.
                items(neverAi.sorted(), key = { "never-$it" }) { tag ->
                    ListItem(
                        headlineContent = { Text("\u2728 #$tag") },
                        supportingContent = { Text("已隐藏的 AI 标签") },
                        trailingContent = { TextButton(onClick = { onAllowAi(tag) }) { Text("允许") } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        },
    )

    renaming?.let { tag ->
        var text by remember(tag) { mutableStateOf(tag) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("重命名 #$tag") },
            text = {
                Column {
                    OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, prefix = { Text("#") })
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "若新名称已存在，将合并标签。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRename(tag, text)
                        renaming = null
                    },
                    enabled = normalizeTag(text) != null,
                ) { Text("重命名") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }

    deleting?.let { tag ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除 #$tag？") },
            text = { Text("将从所有视频移除此标签，不会删除视频文件。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(tag)
                    deleting = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}
