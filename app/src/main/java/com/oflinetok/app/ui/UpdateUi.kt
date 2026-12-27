package com.oflinetok.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oflinetok.app.data.UpdateChecker
import com.oflinetok.app.data.UpdateInfo

@Composable
fun UpdateDialog(updates: UpdateViewModel) {
    val context = LocalContext.current
    val state by updates.state.collectAsStateWithLifecycle()
    val current = updates.currentVersion

    // Open the installer as soon as the download finishes; the button below stays as a fallback.
    (state as? UpdateState.ReadyToInstall)?.let { ready ->
        LaunchedEffect(ready.apk) { updates.install(context, ready.apk) }
    }

    AlertDialog(
        onDismissRequest = updates::later,
        title = {
            Text(
                when (val s = state) {
                    is UpdateState.Available -> "发现新版本"
                    is UpdateState.Downloading -> "正在下载 ${s.info.version}"
                    is UpdateState.ReadyToInstall -> "等待安装"
                    is UpdateState.UpToDate -> "已是最新版本"
                    is UpdateState.Failed -> "更新异常"
                    else -> "正在检查更新"
                },
            )
        },
        text = {
            when (val s = state) {
                is UpdateState.Available -> AvailableBody(s.info, current)
                is UpdateState.Downloading -> Column {
                    if (s.progress == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "可以继续使用应用，下载将在后台进行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is UpdateState.ReadyToInstall -> Text(
                    "点击安装并在系统安装器中确认，标签和点赞会保留。\n\n" +
                        "如系统提示，请允许小李视频安装应用。",
                )
                is UpdateState.UpToDate -> Text("小李视频 $current 已是最新版本。")
                is UpdateState.Failed -> Text(s.message)
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("正在查询 GitHub…")
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                is UpdateState.Available -> TextButton(onClick = { updates.download(s.info) }) { Text("更新") }
                is UpdateState.ReadyToInstall -> TextButton(onClick = { updates.install(context, s.apk) }) {
                    Text("安装")
                }
                is UpdateState.Failed -> TextButton(onClick = {
                    s.info?.let(updates::download) ?: updates.checkNow()
                }) { Text("重试") }
                is UpdateState.Downloading -> TextButton(onClick = updates::later) { Text("隐藏") }
                else -> TextButton(onClick = updates::later) { Text("确定") }
            }
        },
        dismissButton = {
            when (val s = state) {
                is UpdateState.Available -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { updates.skip(s.info) }) { Text("跳过此版本") }
                    TextButton(onClick = updates::later) { Text("稍后") }
                }
                is UpdateState.ReadyToInstall, is UpdateState.Failed ->
                    TextButton(onClick = updates::later) { Text("稍后") }
                else -> {}
            }
        },
    )
}

@Composable
private fun AvailableBody(info: UpdateInfo, current: String) {
    Column(
        Modifier
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Text("新版本 ${info.version} 已发布，当前版本为 $current。")
        if (info.apkSize > 0) {
            Text(
                "下载大小：%.1f MB".format(info.apkSize / 1_000_000.0),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (info.notes.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text("更新内容", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            Text(info.notes, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun AboutDialog(updates: UpdateViewModel, onMissingVideos: () -> Unit, onDismiss: () -> Unit, onHiddenVideos: () -> Unit = {}, onErrorLog: () -> Unit = {}) {
    val context = LocalContext.current
    val autoCheck by updates.autoCheck.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("小李视频 ${updates.currentVersion}") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "自动检查更新",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = autoCheck, onCheckedChange = updates::setAutoCheck)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "小李视频每天检查一次 GitHub 是否有新版本。" +
                        "更新需经确认才会安装。检查和下载更新" +
                        "需要联网，视频和标签仍保存在本地。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.REPO_URL))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }) { Text("查看 GitHub 项目") }
                TextButton(onClick = onMissingVideos) { Text("找不到视频？") }
                TextButton(onClick = onHiddenVideos) { Text("隐藏与重复视频") }
                TextButton(onClick = onErrorLog) { Text("错误日志（闪退/报错时查看）") }
                Spacer(Modifier.height(8.dp))
                SmartFeaturesRow()
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                updates.checkNow()
            }) { Text("立即检查") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
