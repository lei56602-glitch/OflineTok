package com.oflinetok.app.ui

import android.app.Activity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.oflinetok.app.vault.LocalVaultImport
import com.oflinetok.app.vault.videoImportSource
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.text.selection.SelectionContainer
import com.oflinetok.app.data.videoAbsolutePath
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.os.Build
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.oflinetok.app.data.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

internal val LocalVideoFileActions = staticCompositionLocalOf<(VideoItem) -> Unit> { {} }

private data class FileOperation(val video: VideoItem, val name: String? = null)
internal sealed interface FileOutcome {
    data class Done(val name: String?) : FileOutcome
    data class Consent(val sender: IntentSender, val deletedBySystem: Boolean) : FileOutcome
    data class Failed(val message: String) : FileOutcome
}

private fun perform(context: Context, op: FileOperation, alreadyAuthorized: Boolean = false): FileOutcome =
    performMediaFile(context, op.video.uri, op.name, alreadyAuthorized)

/** Shared filesystem operation only; photos and videos keep separate models and collections. */
internal fun performMediaFile(context: Context, uri: Uri, name: String?, alreadyAuthorized: Boolean = false): FileOutcome {
    val resolver = context.contentResolver
    try {
        if (uri.scheme == "file") {
            val old = File(requireNotNull(uri.path))
            require(old.isFile) { "原文件不存在或无法访问" }
            if (name == null) {
                check(old.delete()) { "无法删除原文件，请检查存储权限" }
                MediaScannerConnection.scanFile(context, arrayOf(old.path), null, null)
            } else {
                val next = File(old.parentFile, name)
                require(!next.exists()) { "该目录已有同名文件" }
                Files.move(old.toPath(), next.toPath())
                MediaScannerConnection.scanFile(context, arrayOf(old.path, next.path), null, null)
            }
            return FileOutcome.Done(name)
        }
        require(uri.scheme == "content") { "不支持修改此文件来源" }
        if (name == null) {
            check(resolver.delete(uri, null, null) > 0) { "未能删除原文件" }
            return FileOutcome.Done(null)
        }
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
        check(resolver.update(uri, values, null, null) > 0) { "未能修改原文件名称" }
        val actual = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return FileOutcome.Done(actual ?: name)
    } catch (e: SecurityException) {
        if (alreadyAuthorized || uri.scheme != "content") return FileOutcome.Failed("没有权限修改此文件")
        return try {
            when {
                Build.VERSION.SDK_INT >= 30 -> {
                    val request = if (name == null) MediaStore.createDeleteRequest(resolver, listOf(uri))
                        else MediaStore.createWriteRequest(resolver, listOf(uri))
                    FileOutcome.Consent(request.intentSender, name == null)
                }
                Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException ->
                    FileOutcome.Consent(e.userAction.actionIntent.intentSender, false)
                else -> FileOutcome.Failed("请授予文件存储权限后重试")
            }
        } catch (failure: Exception) {
            FileOutcome.Failed("系统拒绝了文件操作：${failure.localizedMessage.orEmpty()}")
        }
    } catch (e: Exception) {
        return FileOutcome.Failed(e.localizedMessage ?: "文件操作失败")
    }
}

internal val LocalVideoSingleAction = staticCompositionLocalOf<(VideoItem,String)->Unit>{ {_,_->} }
internal val LocalBatchVideoRemoved = staticCompositionLocalOf<(VideoItem)->Unit>{ {} }
internal val LocalBatchVideoRefresh = staticCompositionLocalOf<()->Unit>{ {} }

@Composable
internal fun VideoFileActions(vm: AppViewModel, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val shortcut = LocalVaultImport.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<VideoItem?>(null) }
    var mode by remember { mutableStateOf("menu") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<FileOperation, Boolean>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun complete(op: FileOperation, outcome: FileOutcome) {
        when (outcome) {
            is FileOutcome.Done -> {
                vm.onVideoFileChanged(op.video, outcome.name)
                android.widget.Toast.makeText(context,if(outcome.name==null)"原视频已永久删除"else"原视频已重命名",android.widget.Toast.LENGTH_SHORT).show()
            }
            is FileOutcome.Failed -> message = outcome.message
            is FileOutcome.Consent -> message = "系统未完成授权，请重试"
        }
        busy = false
        selected = null
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val (op, systemDeleted) = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (result.resultCode != Activity.RESULT_OK) {
            busy = false
            selected = null
            message = "已取消，原视频未修改"
        } else if (systemDeleted) {
            complete(op, FileOutcome.Done(null))
        } else {
            scope.launch {
                val outcome = withContext(Dispatchers.IO) { perform(context, op, true) }
                complete(op, outcome)
            }
        }
    }
    fun start(op: FileOperation) {
        if (busy || op.video.externalReadOnly) return
        busy = true
        selected = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { perform(context, op) }
            if (outcome is FileOutcome.Consent) {
                pending = op to outcome.deletedBySystem
                try { launcher.launch(IntentSenderRequest.Builder(outcome.sender).build()) }
                catch (e: Exception) { pending = null; complete(op, FileOutcome.Failed("无法打开系统授权")) }
            } else complete(op, outcome)
        }
    }
    CompositionLocalProvider(LocalVideoFileActions provides { video ->
        if (!busy) {
            selected = video
            mode = "menu"
            input = video.fileName.substringBeforeLast('.')
        }
    }, LocalVideoSingleAction provides { video,requested ->
        if(!busy){selected=video;mode=requested;input=video.fileName.substringBeforeLast('.')}
    }, LocalBatchVideoRemoved provides { video -> vm.onVideoFileChanged(video,null) }, LocalBatchVideoRefresh provides { vm.load(forceScan = true) }) { content() }

    selected?.let { video ->
        var absolute by remember(video.uri, video.fileName) { mutableStateOf(video.absolutePath ?: if (video.uri.scheme == "file") video.uri.path else null) }
        LaunchedEffect(video.uri, video.fileName) {
            absolute = withContext(Dispatchers.IO) { videoAbsolutePath(context, video) }
        }
        val relative = video.path.trim('/').takeIf { it.isNotEmpty() }?.let { "$it/${video.fileName}" }
        val location = absolute ?: relative ?: video.uri.toString()
        fun copyLocation() {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("视频路径", location))
            message = "已复制文件位置"
        }
        when (mode) {
            "menu" -> AlertDialog(
                onDismissRequest = { selected = null },
                title = { Text("管理视频") },
                text = {
                    Column {
                        Text(video.fileName,modifier=Modifier.pointerInput(video.uri){detectTapGestures(onLongPress={if(!video.externalReadOnly){selected=null;shortcut(videoImportSource(video))}})})
                        TextButton(onClick = { mode = "path" }) { Text("查看详细路径") }
                        if (video.externalReadOnly) Text("外部文件仅获得播放授权，修改请在文件管理器中操作。")
                        else {
                            TextButton(onClick = { mode = "rename" }) { Text("重命名") }
                            TextButton(onClick = { mode = "delete" }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { selected = null }) { Text("关闭") } },
            )
            "path" -> AlertDialog(
                onDismissRequest = { mode = "menu" },
                title = { Text("视频详细路径") },
                text = {
                    Column {
                        Text("文件名称：${video.fileName}",modifier=Modifier.pointerInput(video.uri){detectTapGestures(onLongPress={if(!video.externalReadOnly){selected=null;shortcut(videoImportSource(video))}})})
                        Text(if (absolute != null) "完整存储路径：" else if (relative != null) "相对存储路径：" else "文件访问地址（URI）：")
                        SelectionContainer { Text(location) }
                        if (absolute == null) Text("Android 未提供此文件的完整物理路径。")
                    }
                },
                confirmButton = { TextButton(onClick = { copyLocation(); selected = null }) { Text("复制路径") } },
                dismissButton = { TextButton(onClick = { mode = "menu" }) { Text("返回") } },
            )
            "rename" -> {
                val suffix = video.fileName.substringAfterLast('.', "").takeIf { video.fileName.contains('.') && it.isNotEmpty() }
                val valid = input.trim().let { it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c in "\\/:*?\"<>|" || c.code < 32 } }
                val name = input.trim() + (suffix?.let { ".$it" } ?: "")
                AlertDialog(
                    onDismissRequest = { selected = null },
                    title = { Text("重命名原视频") },
                    text = {
                        Column {
                            OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true, label = { Text("文件名称") }, isError = !valid)
                            Text("保留原视频格式，不修改视频内容。")
                        }
                    },
                    confirmButton = { TextButton(enabled = valid && name != video.fileName, onClick = { start(FileOperation(video, name)) }) { Text("确认修改") } },
                    dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } },
                )
            }
            "delete" -> AlertDialog(
                onDismissRequest = { selected = null },
                title = { Text("确认彻底删除？") },
                text = { Text("将永久删除手机中的原视频：\n\n${video.fileName}\n\n此操作不可撤销，视频也将从列表、点赞和收藏中移除。") },
                confirmButton = { TextButton(onClick = { start(FileOperation(video)) }) { Text("确认删除", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } },
            )
        }
    }
    if (busy && pending == null) AlertDialog(
        onDismissRequest = {},
        title = { Text("正在处理文件…") },
        confirmButton = {},
    )
    message?.let {
        AlertDialog(onDismissRequest = { message = null }, title = { Text("操作结果") }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("确定") } })
    }
}
