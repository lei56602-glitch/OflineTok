package com.oflinetok.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oflinetok.app.data.VideoRepository

/** Opens the system page where the user can turn on "所有文件访问权限" for OflineTok. */
fun openAllFilesAccessSettings(context: Context) {
    val pkg = Uri.fromParts("package", context.packageName, null)
    val intents = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
            // Some phones lack the per-app page and only have the list of all apps.
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
        )
    } else {
        listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
    }
    for (intent in intents) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        }
    }
}

/** Only Android 11+ needs the extra permission; older versions can already read all files. */
val allFilesAccessNeeded: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !VideoRepository.canScanAllFiles()

/** Card on the Me screen offering the storage scan. */
@Composable
fun MissingVideosCard(onAllow: () -> Unit, onHelp: () -> Unit, onHide: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text("有视频未显示？", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(
            "部分应用的视频可能不会出现在系统相册中。" +
                "授予所有文件访问权限后，小李视频将扫描可访问的存储空间。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onAllow) { Text("允许") }
            TextButton(onClick = onHelp) { Text("Telegram 帮助") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onHide) { Text("暂不") }
        }
    }
}

@Composable
fun MissingVideosHelpDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("为什么找不到视频？") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                HelpSection(
                    "Telegram",
                    "仅在 Telegram 聊天中观看的视频存于其私有目录。Android 不允许" +
                        "其他应用读取此目录，因此小李视频无法识别。\n\n" +
                        "解决方法：打开 Telegram 视频，点击更多并选择保存到相册。若要" +
                        "自动保存，请在 Telegram 设置 → 数据和存储 → 保存到相册中开启。",
                )
                HelpSection(
                    "隐藏文件夹",
                    "部分应用将文件夹标为相册不可见。开启所有文件访问权限后，" +
                        "小李视频会扫描可访问的存储空间及 SD 卡。" +
                        if (allFilesAccessNeeded) "" else "（已开启）",
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    HelpSection(
                        "仅授权选定视频",
                        "若仅授权部分视频，其余不会显示。请通过" +
                            "我的页面提示选择更多视频，或在系统设置允许全部视频。",
                    )
                }
                HelpSection(
                    "刚下载的视频",
                    "返回应用时会自动识别新视频，也可在我的页面点击刷新重新扫描。",
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("确定") } },
        dismissButton = if (allFilesAccessNeeded) {
            {
                TextButton(onClick = {
                    onDismiss()
                    openAllFilesAccessSettings(context)
                }) { Text("允许访问所有文件") }
            }
        } else {
            null
        },
    )
}

@Composable
private fun HelpSection(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(2.dp))
    Text(body, style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(12.dp))
}
