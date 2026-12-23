package com.oflinetok.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.oflinetok.app.ai.ModelFiles
import com.oflinetok.app.data.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val MODEL_MB = (ModelFiles.TOTAL_BYTES / 1_000_000).toInt()

/** Search → ✨ Smart: find videos by describing them. Sets up the model first if needed. */
@Composable
fun SmartSearch(vm: AppViewModel, ai: AiViewModel = viewModel()) {
    val state by ai.state.collectAsStateWithLifecycle()
    val videos by vm.visibleVideos.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var searchedFor by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VideoItem>?>(null) }
    var searching by remember { mutableStateOf(false) }

    val ready = state as? AiState.Ready
    if (ready == null) {
        SmartSetup(state, ai)
        return
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        focus.clearFocus()
        searching = true
        scope.launch {
            results = runCatching { ai.search(q, videos) }.getOrDefault(emptyList())
            searchedFor = q
            searching = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("用英文描述视频，如 cat on a sofa") },
            leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, tint = TokCyan) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = {
                        query = ""
                        results = null
                    }) { Icon(Icons.Filled.Clear, "清除") }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        AiProgressLine(ready)

        val found = results
        when {
            searching -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("搜索中…")
            }
            found == null -> EmptyMessage(
                "按视频内容搜索",
                "请输入英文描述，如 dog on the beach、night city 或 people dancing，" +
                    "然后搜索。无需标签，所有处理均在手机本地完成。",
            )
            found.isEmpty() -> EmptyMessage(
                "无明显匹配",
                "请尝试其他英文描述。" +
                    if (ready.indexing) " 尚未分析完成的视频暂不参与搜索。" else "",
            )
            else -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${found.size} 个结果，按匹配度排序",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { vm.openFeed("✨ $searchedFor", found, 0) },
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("播放")
                    }
                }
                VideoGrid(
                    videos = found,
                    meta = meta,
                    onOpen = { index -> vm.openFeed("✨ $searchedFor", found, index) },
                )
            }
        }
    }
}

/** "Analyzing videos 120 / 800" while the background analysis runs. */
@Composable
fun AiProgressLine(ready: AiState.Ready) {
    if (!ready.indexing || ready.total == 0) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            "正在分析视频：${ready.indexed}/${ready.total}，" +
                "仅在应用打开时运行。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { ready.indexed.toFloat() / ready.total },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SmartSetup(state: AiState, ai: AiViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.AutoAwesome, null, tint = TokCyan, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("智能搜索与标签推荐", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        Text(
            "• 通过英文描述查找视频。\n" +
                "• AI 自动添加标签，并与" +
                "手动标签分开显示，可根据已有标签学习。" +
                "通过正确或错误反馈帮助它学习。\n\n" +
                "需首次下载 AI 模型（$MODEL_MB MB，建议使用 Wi-Fi）。" +
                "之后在手机本地运行，不上传视频。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        when (state) {
            is AiState.Downloading -> {
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(
                    "下载中… ${(state.progress * MODEL_MB).toInt()}/$MODEL_MB MB，请保持应用打开；" +
                        "中断后可继续下载。",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = ai::cancelInstall) { Text("取消") }
            }
            is AiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                Button(onClick = ai::install) { Text("重试") }
            }
            else -> Button(onClick = ai::install) { Text("下载（$MODEL_MB MB）") }
        }
    }
}

/**
 * Banner on the Search screen: "AI tagged 12 videos you haven't tagged". Opens them in a feed,
 * where tapping a \u2728 tag lets the user say Right or Wrong.
 */
@Composable
fun SuggestionsBanner(vm: AppViewModel) {
    val videos by vm.visibleVideos.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val aiTags by vm.aiTags.collectAsStateWithLifecycle()
    val toCheck = remember(videos, meta, aiTags) {
        videos.filter { meta[it.id]?.tags.isNullOrEmpty() && !aiTags[it.id].isNullOrEmpty() }
    }
    if (toCheck.isEmpty()) return

    Row(
        Modifier
            .fillMaxWidth()
            .clickable { vm.openFeed("\u2728 AI 已标记", toCheck, 0) }
            .background(TokCyan.copy(alpha = 0.15f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.AutoAwesome, null, tint = TokCyan)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "AI 已标记 ${toCheck.size} 个尚未手动标记的视频",
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "播放视频并点击 AI 标签，反馈正确或错误。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Row in Me → ⓘ: model status and a button to free the space. */
@Composable
fun SmartFeaturesRow(ai: AiViewModel = viewModel()) {
    val state by ai.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    Column {
        Text("智能功能（AI）", fontWeight = FontWeight.SemiBold)
        Text(
            when (val s = state) {
                is AiState.Ready -> "已安装（$MODEL_MB MB），已分析 ${s.indexed}/${s.total} 个视频。"
                is AiState.Downloading -> "下载中…"
                is AiState.Failed -> "下载失败，请在搜索 → 智能搜索中重新设置。"
                AiState.Off -> "未安装，请在搜索 → 智能搜索中设置。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state is AiState.Ready) {
            OutlinedButton(onClick = { confirm = true }) { Text("删除 AI 模型") }
        }
    }
    if (confirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("删除 AI 模型？") },
            text = { Text("释放 $MODEL_MB MB 空间，重新下载前智能搜索与标签推荐将不可用。已有标签会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    ai.remove()
                    confirm = false
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
    }
}
