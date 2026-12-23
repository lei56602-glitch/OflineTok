package com.oflinetok.app.vault

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.CancellationSignal
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oflinetok.app.data.VideoItem
import com.oflinetok.app.gallery.GalleryRepository
import com.oflinetok.app.gallery.hasPhotoPermission
import com.oflinetok.app.ui.AppViewModel
import com.oflinetok.app.ui.FileOutcome
import com.oflinetok.app.ui.performMediaFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ImportSource(val uri:Uri,val name:String,val mime:String,val video:VideoItem?=null)

internal val LocalVaultImport = staticCompositionLocalOf<(ImportSource)->Unit> { {} }
internal fun videoImportSource(video:VideoItem):ImportSource {
    val ext=video.fileName.substringAfterLast('.',"").lowercase()
    val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.takeIf{it.startsWith("video/")} ?: "video/x-"+ext.ifBlank{"unknown"}
    return ImportSource(video.uri,video.fileName,mime,video)
}

@Composable
internal fun VaultHost(vm:AppViewModel,visible:Boolean,onClose:()->Unit,initial:ImportSource?=null){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var pending by remember{mutableStateOf<Pair<ImportSource,Boolean>?>(null)}
    fun finish(source:ImportSource,result:FileOutcome){
        if(result is FileOutcome.Done){
            source.video?.let{vm.onVideoFileChanged(it,null)}
            Toast.makeText(context,"已移入私密空间，原文件已删除",Toast.LENGTH_SHORT).show()
        }else Toast.makeText(context,"加密副本已保留，原文件未确认删除",Toast.LENGTH_LONG).show()
    }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){result->
        val (source,deleted)=pending?:return@rememberLauncherForActivityResult
        pending=null
        if(result.resultCode!=Activity.RESULT_OK)Toast.makeText(context,"已保留原文件和加密副本",Toast.LENGTH_LONG).show()
        else if(deleted)finish(source,FileOutcome.Done(null))
        else scope.launch{finish(source,withContext(Dispatchers.IO){performMediaFile(context,source.uri,null,true)})}
    }
    if(visible)VaultScreen(vm,onClose,initial){source->
        if(pending==null)scope.launch{
            val outcome=withContext(Dispatchers.IO){performMediaFile(context,source.uri,null)}
            if(outcome is FileOutcome.Consent){
                pending=source to outcome.deletedBySystem
                try{launcher.launch(IntentSenderRequest.Builder(outcome.sender).build())}
                catch(_:Exception){pending=null;finish(source,FileOutcome.Failed("系统授权失败"))}
            }else finish(source,outcome)
        }
    }
}

@Composable
private fun VaultScreen(vm:AppViewModel,onClose:()->Unit,initial:ImportSource?,onRemoveOriginal:(ImportSource)->Unit){
    val context=LocalContext.current
    val store=remember{VaultStore(context)}
    val biometric=remember{VaultBiometrics(context)}
    var biometricEnrolled by remember{mutableStateOf(biometric.enrolled)}
    var bioSignal by remember{mutableStateOf<CancellationSignal?>(null)}
    var bioMaster by remember{mutableStateOf<ByteArray?>(null)}
    val scope=rememberCoroutineScope()
    val activity=remember(context){generateSequence(context){c->(c as? ContextWrapper)?.baseContext?.takeUnless{it===c}}.filterIsInstance<Activity>().firstOrNull()}
    var secret by remember{mutableStateOf<ByteArray?>(null)}
    var configured by remember{mutableStateOf(store.configured)}
    var password by remember{mutableStateOf("")}
    var repeat by remember{mutableStateOf("")}
    var message by remember{mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    var revision by remember{mutableIntStateOf(0)}
    var listing by remember{mutableStateOf(VaultListing(emptyList(),0))}
    var photos by remember{mutableStateOf(true)}
    var importing by remember{mutableStateOf(false)}
    var sources by remember{mutableStateOf<List<ImportSource>>(emptyList())}
    var selected by remember{mutableStateOf<ImportSource?>(null)}
    var initialHandled by remember{mutableStateOf(false)}
    var verified by remember{mutableStateOf<ImportSource?>(null)}
    var preview by remember{mutableStateOf<VaultEntry?>(null)}
    var delete by remember{mutableStateOf<VaultEntry?>(null)}
    val videos by vm.videos.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onClose)
    fun lock(){
        bioSignal?.cancel();bioSignal=null;bioMaster?.fill(0);bioMaster=null
        secret?.fill(0);secret=null;password="";repeat="";listing=VaultListing(emptyList(),0)
        preview=null;selected=null;verified=null;close()
    }
    DisposableEffect(activity){
        val window=activity?.window
        val alreadySecure=window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE)!=0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose{bioSignal?.cancel();bioMaster?.fill(0);secret?.fill(0);if(!alreadySecure)window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){lock()}
    BackHandler{
        if(preview!=null)preview=null else if(importing){importing=false;selected=null}else lock()
    }
    fun authenticate(enabling:Boolean){
        val host=activity?:return
        if(bioSignal!=null||busy)return
        val signal=CancellationSignal()
        val master=if(enabling)secret?.copyOf()?:return else null
        bioSignal=signal;bioMaster=master
        biometric.authenticate(host,signal,master,onUnlocked={value->
            if(bioSignal===signal&&!signal.isCanceled){secret=value;configured=true}else value.fill(0)
        },onComplete={ok,info->
            master?.fill(0)
            if(bioSignal===signal){bioSignal=null;bioMaster=null;biometricEnrolled=biometric.enrolled;if(!ok||enabling)message=info}
        })
    }
    val key=secret
    LaunchedEffect(key,initial){
        if(key!=null&&initial!=null&&!initialHandled){initialHandled=true;photos=initial.mime.startsWith("image/");selected=initial}
    }
    LaunchedEffect(key,revision){
        if(key!=null){
            val copy=key.copyOf()
            listing=withContext(Dispatchers.IO){try{store.list(copy)}finally{copy.fill(0)}}
        }
    }
    LaunchedEffect(key,importing,photos,videos){
        if(key!=null&&importing){
            sources=if(photos)withContext(Dispatchers.IO){
                if(!hasPhotoPermission(context))emptyList()
                else runCatching{GalleryRepository.photos(context).map{ImportSource(it.uri,it.name,it.mimeType)}}.getOrDefault(emptyList())
            }else videos.map{v->
                val ext=v.fileName.substringAfterLast('.',"").lowercase()
                val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.takeIf{it.startsWith("video/")} ?: "video/x-"+ext.ifBlank{"unknown"}
                ImportSource(v.uri,v.fileName,mime,v)
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().padding(12.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={if(preview!=null)preview=null else if(importing)importing=false else lock()}){Text("返回")}
            Text("私密空间",modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
            TextButton(onClick={lock()}){Text("锁定")}
        }
        if(key==null){
            Column(Modifier.fillMaxWidth().weight(1f).padding(20.dp),verticalArrangement=Arrangement.Center){
                Text(if(configured)"输入独立密码解锁"else"首次设置私密密码")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(password,{password=it},label={Text("密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=!busy)
                if(!configured)OutlinedTextField(repeat,{repeat=it},label={Text("再次输入密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=!busy)
                Text("至少6个字符。遗忘密码将无法恢复加密文件。",style=MaterialTheme.typography.bodySmall)
                Button(enabled=!busy&&password.length>=6&&(configured||password==repeat),onClick={
                    busy=true;val chars=password.toCharArray();password="";repeat=""
                    scope.launch{
                        val result=withContext(Dispatchers.IO){try{runCatching{if(configured)store.unlock(chars)else store.create(chars)}}finally{chars.fill('\u0000')}}
                        if(result.isSuccess){secret=result.getOrThrow();configured=true}
                        else {delay(1000);message="密码错误或私密空间无法读取"}
                        busy=false
                    }
                }){Text(if(busy)"处理中…"else if(configured)"解锁"else"创建")}
                if(configured&&biometricEnrolled&&biometric.available())TextButton(enabled=!busy&&bioSignal==null,onClick={authenticate(false)}){Text("指纹／生物识别解锁")}
            }
        }else if(preview!=null){
            val item=preview!!
            Text(item.name)
            VaultPreview(store,key,item,Modifier.fillMaxWidth().weight(1f))
            Row{
                TextButton(enabled=!busy,onClick={
                    busy=true;val copy=key.copyOf()
                    scope.launch{
                        val ok=withContext(Dispatchers.IO){try{runCatching{store.restore(copy,item)}.isSuccess}finally{copy.fill(0)}}
                        busy=false;message=if(ok)"已恢复到普通相册，私密副本仍保留"else"恢复失败，私密原件未删除"
                    }
                }){Text("恢复副本")}
                TextButton(enabled=!busy,onClick={delete=item}){Text("删除私密文件",color=MaterialTheme.colorScheme.error)}
            }
        }else{
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(selected=photos,onClick={photos=true;sources=emptyList()},label={Text("图片")})
                FilterChip(selected=!photos,onClick={photos=false;sources=emptyList()},label={Text("视频")})
                TextButton(enabled=!busy,onClick={importing=!importing;sources=emptyList()}){Text(if(importing)"返回私密列表"else"导入")}
            }
            if(!importing&&biometric.available())TextButton(enabled=!busy&&bioSignal==null,onClick={
                if(biometricEnrolled){biometric.disable();biometricEnrolled=false;message="已关闭生物识别解锁"}else authenticate(true)
            }){Text(if(biometricEnrolled)"关闭生物识别解锁"else"启用生物识别解锁")}
            if(importing){
                Text("仅导入当前分类。先加密校验，再确认是否移除原件。",style=MaterialTheme.typography.bodySmall)
                if(photos&&!hasPhotoPermission(context))Text("请先在普通图片模块授权图片访问。")
                LazyColumn(Modifier.weight(1f)){
                    items(sources,key={it.uri.toString()}){source->
                        ListItem(headlineContent={Text(source.name)},modifier=Modifier.clickable(enabled=!busy){selected=source})
                    }
                }
            }else{
                if(listing.damaged>0)Text("发现 ${listing.damaged} 个损坏或无法读取的加密文件。")
                val shown=listing.entries.filter{it.photo==photos}
                if(shown.isEmpty())Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text("暂无私密文件")}
                else LazyColumn(Modifier.weight(1f)){
                    items(shown,key={it.id}){item->
                        ListItem(headlineContent={Text(item.name)},supportingContent={Text("${item.size/1024} KB")},modifier=Modifier.clickable(enabled=!busy){preview=item})
                    }
                }
            }
        }
    }
    selected?.let{source->
        AlertDialog(onDismissRequest={selected=null},title={Text("导入私密空间？")},text={Text(source.name+"\n先创建并校验加密副本，原文件暂不修改。")},
            confirmButton={TextButton(onClick={
                selected=null;busy=true
                val copy=secret?.copyOf()?:return@TextButton
                scope.launch{
                    val ok=withContext(Dispatchers.IO){try{runCatching{store.importMedia(copy,source.uri,source.name,source.mime)}.isSuccess}finally{copy.fill(0)}}
                    busy=false
                    if(ok){revision++;verified=source}else message="加密或校验失败，原文件保持不变"
                }
            }){Text("确认导入")}},dismissButton={TextButton(onClick={selected=null}){Text("取消")}})
    }
    verified?.let{source->
        AlertDialog(onDismissRequest={verified=null},title={Text("加密校验成功")},text={Text("是否永久删除普通相册中的原文件？取消则保留两个副本。\n"+source.name)},
            confirmButton={TextButton(onClick={verified=null;onRemoveOriginal(source);lock()}){Text("确认移除原件",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={verified=null}){Text("保留原件")}})
    }
    delete?.let{item->
        AlertDialog(onDismissRequest={delete=null},title={Text("永久删除私密文件？")},text={Text(item.name+"\n此操作不可撤销。")},
            confirmButton={TextButton(onClick={
                delete=null;preview=null;busy=true
                scope.launch{val ok=withContext(Dispatchers.IO){runCatching{store.delete(item)}.isSuccess};busy=false;revision++;if(!ok)message="删除未完全完成"}
            }){Text("确认删除",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={delete=null}){Text("取消")}})
    }
    if(busy&&key!=null)AlertDialog(onDismissRequest={},title={Text("正在安全处理文件…")},confirmButton={})
    message?.let{AlertDialog(onDismissRequest={message=null},title={Text("提示")},text={Text(it)},confirmButton={TextButton(onClick={message=null}){Text("确定")}})}
}
