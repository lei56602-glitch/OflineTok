package com.oflinetok.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oflinetok.app.data.BackupManager
import java.text.DateFormat
import java.util.Date

/** Returns a function that opens the file picker and restores the chosen backup. */
@Composable
fun rememberRestoreLauncher(vm: AppViewModel): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restore(uri)
    }
    // Some file managers label .json files as plain text or binary.
    return { launcher.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
}

@Composable
fun BackupDialog(vm: AppViewModel, onRestore: () -> Unit, onDismiss: () -> Unit) {
    val status by vm.backupStatus.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("标签备份") },
        text = {
            Column {
                Text(
                    "每次修改后，标签、点赞及收藏将自动备份至：",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text(BackupManager.DISPLAY_PATH, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "即使卸载小李视频，此文件仍保留在手机中。" +
                        "将它复制到新手机即可迁移标签。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        status.lastSavedAt > 0 -> "上次备份：" +
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(status.lastSavedAt))
                        else -> "尚未备份，添加标签、点赞或收藏后将自动备份。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                status.error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "上次备份失败：$it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "重新安装后，点击恢复并选择备份文件。" +
                        "如有多个备份，请选择最新的文件。" +
                        "恢复只添加标签，不删除现有标签。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onRestore()
            }) { Text("恢复…") }
        },
        dismissButton = {
            TextButton(onClick = vm::exportNow) { Text("立即备份") }
        },
    )
}
