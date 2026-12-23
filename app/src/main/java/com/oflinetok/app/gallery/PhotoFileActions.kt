package com.oflinetok.app.gallery

import android.app.Activity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.oflinetok.app.vault.LocalVaultImport
import com.oflinetok.app.vault.ImportSource
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.oflinetok.app.ui.FileOutcome
import com.oflinetok.app.ui.performMediaFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PhotoOperation(val photo: GalleryPhoto, val newName: String? = null)

@Composable
internal fun PhotoFileActions(
    photo: GalleryPhoto?,
    onDismiss: () -> Unit,
    onChanged: (GalleryPhoto, String?) -> Unit,
    initialMode:String="menu",
) {
    val context = LocalContext.current
    val shortcut = LocalVaultImport.current
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val changed by rememberUpdatedState(onChanged)
    var mode by remember(photo?.uri,initialMode) { mutableStateOf(initialMode) }
    var input by remember(photo?.uri) { mutableStateOf(photo?.name?.substringBeforeLast('.') ?: "") }
    var pending by remember { mutableStateOf<Pair<PhotoOperation, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun finish(op: PhotoOperation, result: FileOutcome) {
        when (result) {
            is FileOutcome.Done -> {
                changed(op.photo, result.name)
                android.widget.Toast.makeText(context,if(result.name==null)"原图片已永久删除"else"原图片已重命名",android.widget.Toast.LENGTH_SHORT).show()
            }
            is FileOutcome.Failed -> message = result.message
            is FileOutcome.Consent -> message = "系统未完成授权，请重试"
        }
        busy = false
        dismiss()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val (op, systemDeleted) = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (result.resultCode != Activity.RESULT_OK) {
            busy = false
            dismiss()
            message = "已取消，原图片未修改"
        } else if (systemDeleted) finish(op, FileOutcome.Done(null))
        else scope.launch {
            finish(op, withContext(Dispatchers.IO) { performMediaFile(context, op.photo.uri, op.newName, true) })
        }
    }
    fun start(op: PhotoOperation) {
        if (busy) return
        busy = true
        dismiss()
        scope.launch {
            val result = withContext(Dispatchers.IO) { performMediaFile(context, op.photo.uri, op.newName) }
            if (result is FileOutcome.Consent) {
                pending = op to result.deletedBySystem
                try { launcher.launch(IntentSenderRequest.Builder(result.sender).build()) }
                catch (_: Exception) { pending = null; finish(op, FileOutcome.Failed("无法打开系统授权")) }
            } else finish(op, result)
        }
    }

    if (photo != null && !busy) {
        when (mode) {
            "menu" -> AlertDialog(
                onDismissRequest = dismiss,
                title = { Text("管理图片") }, text = { Column { Text(photo.name,modifier=Modifier.pointerInput(photo.uri){detectTapGestures(onLongPress={dismiss();shortcut(ImportSource(photo.uri,photo.name,photo.mimeType,size=photo.size,photoCacheKey="gallery-photo-thumb|${photo.uri}|${photo.dateModified}|${photo.size}"))})});TextButton(onClick={mode="path"}){Text("查看详细路径")} } },
                confirmButton = { TextButton(onClick = { mode = "rename" }) { Text("重命名") } },
                dismissButton = {
                    TextButton(onClick = { mode = "delete" }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = dismiss) { Text("取消") }
                },
            )
            "path" -> AlertDialog(onDismissRequest={mode="menu"},title={Text("图片详细路径")},text={Column{
                Text(photo.name,modifier=Modifier.pointerInput(photo.uri){detectTapGestures(onLongPress={dismiss();shortcut(ImportSource(photo.uri,photo.name,photo.mimeType,size=photo.size,photoCacheKey="gallery-photo-thumb|${photo.uri}|${photo.dateModified}|${photo.size}"))})})
                SelectionContainer{Text(photo.absolutePath?:photo.uri.toString())}
            }},
                confirmButton={TextButton(onClick={
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("图片位置",photo.absolutePath?:photo.uri.toString()))
                    mode="menu"
                }){Text("复制路径")}},dismissButton={TextButton(onClick={mode="menu"}){Text("返回")}})
            "rename" -> {
                val suffix = photo.name.substringAfterLast('.', "").takeIf { photo.name.contains('.') && it.isNotEmpty() }
                val name = input.trim() + (suffix?.let { ".$it" } ?: "")
                val valid = input.trim().let { it.isNotEmpty() && it != "." && it != ".." &&
                    it.none { c -> c in "\\/:*?\"<>|" || c.code < 32 } }
                AlertDialog(
                    onDismissRequest = dismiss, title = { Text("重命名原图片") },
                    text = { Column { OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true,
                        label = { Text("文件名称") }, isError = !valid); Text("保留原图片格式。") } },
                    confirmButton = { TextButton(enabled = valid && name != photo.name, onClick = { start(PhotoOperation(photo, name)) }) { Text("确认修改") } },
                    dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
                )
            }
            "delete" -> AlertDialog(
                onDismissRequest = dismiss, title = { Text("确认彻底删除？") },
                text = { Text("将永久删除手机中的原图片：\n\n${photo.name}\n\n此操作不可撤销。") },
                confirmButton = { TextButton(onClick = { start(PhotoOperation(photo)) }) { Text("确认删除", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
            )
        }
    }
    if (busy && pending == null) AlertDialog(onDismissRequest = {}, title = { Text("正在处理图片…") }, confirmButton = {})
    message?.let { AlertDialog(onDismissRequest = { message = null }, title = { Text("操作结果") },
        text = { Text(it) }, confirmButton = { TextButton(onClick = { message = null }) { Text("确定") } }) }
}
