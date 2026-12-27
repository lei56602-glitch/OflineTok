package com.oflinetok.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.github.catvod.utils.DiagLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 查看、复制、分享应用自动捕获的错误日志（主进程 + :catalog 引擎进程）。 */
@Composable
fun ErrorLogDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("正在读取日志…") }
    LaunchedEffect(Unit) {
        val raw = withContext(Dispatchers.IO) { runCatching { DiagLog.readAll(context) }.getOrDefault("") }
        text = raw.ifBlank { "暂无错误日志。出现报错或闪退后，这里会自动保存。" }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("错误日志") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(text))
                Toast.makeText(context, "日志已复制", Toast.LENGTH_SHORT).show()
            }) { Text("复制") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text)
                        .putExtra(Intent.EXTRA_SUBJECT, "小李视频错误日志")
                    runCatching { context.startActivity(Intent.createChooser(intent, "分享错误日志")) }
                }) { Text("分享") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}