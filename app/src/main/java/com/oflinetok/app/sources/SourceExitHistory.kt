package com.oflinetok.app.sources

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ExitRow(
    val time: String, val process: String, val reason: String,
    val details: String, val nativeSummary: String
)

private data class History(val rows: List<ExitRow> = emptyList(), val notice: String = "")

@Composable
internal fun SourceExitHistoryDialog(onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext
    var history by remember { mutableStateOf(History(notice = "正在读取系统记录…")) }
    LaunchedEffect(app) {
        history = if (Build.VERSION.SDK_INT < 30) {
            History(notice = "Android 11 及以上系统支持查看退出记录。")
        } else {
            try {
                readHistory(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                History(notice = "系统未能返回退出记录。无需清除应用数据。")
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("闪退记录") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text("仅在本机查看小李视频的退出原因。按时间从新到旧排列，可能包含更新和手动关闭。")
                }
                if (history.notice.isNotEmpty()) {
                    item { Text(history.notice, color = MaterialTheme.colorScheme.primary) }
                }
                items(history.rows) { row ->
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    Text(row.time, style = MaterialTheme.typography.labelMedium)
                    Text(row.process + " · " + row.reason, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary)
                    Text(row.details, style = MaterialTheme.typography.bodySmall)
                    if (row.nativeSummary.isNotEmpty()) {
                        Text(row.nativeSummary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}

@RequiresApi(30)
private suspend fun readHistory(app: Context): History = withContext(Dispatchers.IO) {
    val service = checkNotNull(app.getSystemService(ActivityManager::class.java))
    val pkg = app.packageName
    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    val processes = mapOf(pkg to "主进程", "$pkg:catalog" to "目录引擎", "$pkg:nodejs" to "Node.js 引擎")
    val records = service.getHistoricalProcessExitReasons(pkg, 0, 0)
        .filter { it.processName.orEmpty() in processes.keys }
        .sortedByDescending { it.timestamp }
    var budget = 5
    val rows = records.map { info ->
        ensureActive()
        val native = if (Build.VERSION.SDK_INT >= 31 &&
            info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && budget > 0) {
            budget--
            try {
                info.traceInputStream?.use { NativeExitSummary.read(it, info.pid) }.orEmpty()
            } catch (_: IOException) {
                ""
            } catch (_: RuntimeException) {
                ""
            }
        } else ""
        val status = when (info.reason) {
            ApplicationExitInfo.REASON_SIGNALED -> "信号 ${info.status}"
            ApplicationExitInfo.REASON_EXIT_SELF -> "退出码 ${info.status}"
            else -> "状态 ${info.status}"
        }
        ExitRow(time.format(Date(info.timestamp)), processes.getValue(info.processName.orEmpty()),
            exitReason(info), "PID ${info.pid} · 原因 ${info.reason} · $status", native)
    }
    if (rows.isEmpty()) History(notice = "系统没有保留本应用的退出记录。空记录不能排除之前发生过闪退。")
    else History(rows)
}

@RequiresApi(30)
private fun exitReason(info: ApplicationExitInfo): String = when (info.reason) {
    ApplicationExitInfo.REASON_EXIT_SELF -> "进程自行退出"
    ApplicationExitInfo.REASON_SIGNALED -> "收到终止信号"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "系统内存不足"
    ApplicationExitInfo.REASON_CRASH -> "Java / Kotlin 崩溃"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "原生代码崩溃"
    ApplicationExitInfo.REASON_ANR -> "应用无响应"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "进程启动失败"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变更"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "资源使用过多"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "用户操作或应用变更"
    ApplicationExitInfo.REASON_USER_STOPPED -> "系统用户已停止"
    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> {
        // A time coincidence alone is insufficient. Never expose an unfiltered system description.
        val description = info.description.orEmpty()
        if (description.contains("com.oflinetok.runtime.CatalogProvider") ||
            description.contains("com.oflinetok.app:catalog")) "目录服务退出导致联动退出"
        else "依赖进程退出"
    }
    ApplicationExitInfo.REASON_OTHER -> "其他系统原因"
    ApplicationExitInfo.REASON_FREEZER -> "冻结期间被终止"
    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "应用状态变化"
    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "应用更新"
    17 -> "系统内存限制"
    18 -> "系统检测到异常"
    else -> "系统未标明原因"
}
