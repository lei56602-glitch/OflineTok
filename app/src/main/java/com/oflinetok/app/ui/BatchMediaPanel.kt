package com.oflinetok.app.ui

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

internal data class BatchMedia(val uri:Uri,val name:String,val mime:String)
private enum class BatchOperation(val label:String){Delete("彻底删除"),Copy("复制"),Move("移动")}

private fun copyVerified(context:Context,media:BatchMedia,tree:Uri){
    val resolver=context.contentResolver
    val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
    val name=media.name.substringAfterLast('/').substringAfterLast('\\').ifBlank{"媒体文件"}
    val destination=checkNotNull(DocumentsContract.createDocument(resolver,parent,media.mime,name))
    // Providers must create a separate document, never return the source itself.
    require(destination!=media.uri){"目标与原文件相同"}
    fun source()=if(media.uri.scheme=="file")FileInputStream(requireNotNull(media.uri.path))else checkNotNull(resolver.openInputStream(media.uri))
    fun digest(uri:Uri):ByteArray{
        val sha=MessageDigest.getInstance("SHA-256")
        checkNotNull(resolver.openInputStream(uri)).use{src->
            val b=ByteArray(128*1024)
            while(true){val n=src.read(b);if(n<0)break;sha.update(b,0,n)}
        }
        return sha.digest()
    }
    try{
        val sha=MessageDigest.getInstance("SHA-256")
        var total=0L
        source().use{src->checkNotNull(resolver.openOutputStream(destination,"w")).use{out->
            val b=ByteArray(128*1024)
            while(true){val n=src.read(b);if(n<0)break;out.write(b,0,n);sha.update(b,0,n);total+=n}
        }}
        val expected=sha.digest()
        check(total>0&&MessageDigest.isEqual(expected,digest(destination))){"复制文件校验失败"}
        // Re-read source to catch changes before a move can remove it.
        val current=MessageDigest.getInstance("SHA-256")
        source().use{src->val b=ByteArray(128*1024);while(true){val n=src.read(b);if(n<0)break;current.update(b,0,n)}}
        check(MessageDigest.isEqual(expected,current.digest())){"源文件已变化"}
    }catch(t:Throwable){runCatching{DocumentsContract.deleteDocument(resolver,destination)};throw t}
}

/** Long press selects immediately; file actions remain behind the overflow menu. */
@Composable
internal fun BatchMediaPanel(
    items:List<BatchMedia>,
    onRemoved:(Uri)->Unit,
    onRefresh:()->Unit,
    modifier:Modifier=Modifier,
    onSingleAction:((Uri,String)->Unit)?=null,
    content:@Composable (selected:Set<Uri>?,toggle:(Uri)->Unit,modifier:Modifier)->Unit,
){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val removed by rememberUpdatedState(onRemoved)
    val refresh by rememberUpdatedState(onRefresh)
    var selected by remember{mutableStateOf<Set<Uri>?>(null)}
    var operation by remember{mutableStateOf<BatchOperation?>(null)}
    var menuOpen by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var progress by remember{mutableStateOf("")}
    var message by remember{mutableStateOf<String?>(null)}
    var authorization by remember{mutableStateOf<CompletableDeferred<Boolean>?>(null)}
    val auth=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){result->
        authorization?.complete(result.resultCode==Activity.RESULT_OK);authorization=null
    }
    var queued by remember{mutableStateOf<Pair<BatchOperation,List<BatchMedia>>?>(null)}
    suspend fun remove(item:BatchMedia):Boolean{
        return when(val first=withContext(Dispatchers.IO){performMediaFile(context,item.uri,null)}){
            is FileOutcome.Done->true
            is FileOutcome.Failed->false
            is FileOutcome.Consent->{
                val result=CompletableDeferred<Boolean>();authorization=result
                try{
                    auth.launch(IntentSenderRequest.Builder(first.sender).build())
                    if(!result.await())false
                    else if(first.deletedBySystem)true
                    else withContext(Dispatchers.IO){performMediaFile(context,item.uri,null,true)} is FileOutcome.Done
                }catch(e:Exception){false}finally{authorization=null}
            }
        }
    }
    fun run(op:BatchOperation,targets:List<BatchMedia>,tree:Uri?){
        if(busy)return
        busy=true;operation=null
        scope.launch{
            var success=0;var failed=0;var retained=0
            try{
                for((index,item)in targets.withIndex()){
                    progress="${index+1}/${targets.size}  ${item.name}"
                    val copied=if(op==BatchOperation.Delete)true else withContext(Dispatchers.IO){
                        runCatching{copyVerified(context,item,requireNotNull(tree))}.isSuccess
                    }
                    if(!copied){failed++;continue}
                    if(op==BatchOperation.Copy){success++;continue}
                    if(remove(item)){success++;removed(item.uri)}else if(op==BatchOperation.Move)retained++ else failed++
                }
                message="成功 ${success} 个；未完成 ${failed} 个"+if(retained>0)"；${retained} 个已复制但保留原件"else""
            }finally{busy=false;selected=null;refresh()}
        }
    }
    val folderPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){tree->
        val request=queued;queued=null
        if(tree!=null&&request!=null)run(request.first,request.second,tree)
    }
    BackHandler(enabled=selected!=null&&!busy){selected=null}
    Column(modifier){
        AnimatedVisibility(visible=selected!=null,enter=expandVertically()+fadeIn(),exit=shrinkVertically()+fadeOut()){
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp).background(MediaSurface,RoundedCornerShape(20.dp)).padding(horizontal=4.dp),
                verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={selected=null},enabled=!busy){Icon(Icons.Filled.Close,"取消选择")}
                Text("${selected?.size?:0} 项",modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                MediaRoundAction(Icons.Filled.SelectAll,"全选",{selected=items.map{it.uri}.toSet()},enabled=!busy,active=selected?.size==items.size)
                Box{
                    MediaRoundAction(Icons.Filled.MoreVert,"更多操作",{menuOpen=true},enabled=!busy&&!selected.isNullOrEmpty())
                    DropdownMenu(expanded=menuOpen,onDismissRequest={menuOpen=false}){
                        val single=selected?.singleOrNull()
                        if(single!=null&&onSingleAction!=null){
                            DropdownMenuItem(text={Text("重命名")},leadingIcon={Icon(Icons.Filled.Edit,null)},onClick={menuOpen=false;selected=null;onSingleAction(single,"rename")})
                            DropdownMenuItem(text={Text("详细路径")},leadingIcon={Icon(Icons.Filled.Info,null)},onClick={menuOpen=false;selected=null;onSingleAction(single,"path")})
                            HorizontalDivider()
                        }
                        BatchOperation.entries.forEach{op->
                            DropdownMenuItem(text={Text(op.label,color=if(op==BatchOperation.Delete)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)},
                                leadingIcon={Icon(when(op){BatchOperation.Delete->Icons.Filled.Delete;BatchOperation.Copy->Icons.Filled.ContentCopy;BatchOperation.Move->Icons.Filled.DriveFileMove},null)},
                                onClick={menuOpen=false;operation=op})
                        }
                    }
                }
            }
        }
        content(selected,{uri->
            if(!busy)selected=selected?.let{if(uri in it)it-uri else it+uri}?:setOf(uri)
        },Modifier.weight(1f))
    }
    operation?.let{op->
        val targets=items.filter{it.uri in selected.orEmpty()}.distinctBy{it.uri}
        AlertDialog(onDismissRequest={operation=null},title={Text("确认批量${op.label}？")},
            text={Text(if(op==BatchOperation.Delete)"将永久删除 ${targets.size} 个原文件，无法撤销。"
                else if(op==BatchOperation.Move)"选择目标文件夹。逐个复制、校验成功后才请求删除原件。"
                else"选择目标文件夹，复制 ${targets.size} 个文件，保留原件。")},
            confirmButton={TextButton(enabled=targets.isNotEmpty(),onClick={
                operation=null
                if(op==BatchOperation.Delete)run(op,targets,null)else{
                    queued=op to targets
                    runCatching{folderPicker.launch(null)}.onFailure{queued=null;message="无法打开文件夹选择器"}
                }
            }){Text("确认")}},dismissButton={TextButton(onClick={operation=null}){Text("取消")}})
    }
    if(busy&&authorization==null)AlertDialog(onDismissRequest={},title={Text("正在处理文件")},text={Text(progress)},confirmButton={})
    message?.let{AlertDialog(onDismissRequest={message=null},title={Text("批量操作结果")},text={Text(it)},confirmButton={TextButton(onClick={message=null}){Text("确定")}})}
}
