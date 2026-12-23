package com.oflinetok.app.vault

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import coil.imageLoader
import android.provider.MediaStore
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oflinetok.app.data.VideoItem
import com.oflinetok.app.gallery.GalleryRepository
import com.oflinetok.app.gallery.hasPhotoPermission
import com.oflinetok.app.gallery.photoPermissions
import com.oflinetok.app.ui.AppViewModel
import com.oflinetok.app.ui.MediaAccessSheet
import com.oflinetok.app.ui.MediaRoundAction
import com.oflinetok.app.ui.FileOutcome
import com.oflinetok.app.ui.performMediaFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

internal data class ImportSource(val uri:Uri,val name:String,val mime:String,val video:VideoItem?=null,val size:Long=video?.size?:0L,val photoCacheKey:String?=null)
internal val LocalVaultImport = staticCompositionLocalOf<(ImportSource)->Unit>{ {} }
internal fun videoImportSource(video:VideoItem):ImportSource{
    val ext=video.fileName.substringAfterLast('.',"").lowercase()
    val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.takeIf{it.startsWith("video/")} ?: "video/x-"+ext.ifBlank{"unknown"}
    return ImportSource(video.uri,video.fileName,mime,video)
}

@Composable
internal fun VaultHost(vm:AppViewModel,visible:Boolean,onClose:()->Unit,initial:ImportSource?=null){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var pending by remember{mutableStateOf<CompletableDeferred<Boolean>?>(null)}
    var removing by remember{mutableStateOf(false)}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){result->
        pending?.complete(result.resultCode==Activity.RESULT_OK)
    }
    suspend fun authorize(sender:IntentSender):Boolean{
        val result=CompletableDeferred<Boolean>();pending=result
        return try{launcher.launch(IntentSenderRequest.Builder(sender).build());result.await()}
        catch(_:Exception){false}finally{pending=null}
    }
    fun moveOriginals(sources:List<ImportSource>,failedImports:Int,onFinished:(Set<Uri>)->Unit){
        if(removing)return
        removing=true
        scope.launch{
            val done=mutableSetOf<Uri>()
            val consent=mutableListOf<Pair<ImportSource,FileOutcome.Consent>>()
            try{
                for(source in sources){
                    when(val result=withContext(Dispatchers.IO){performMediaFile(context,source.uri,null)}){
                        is FileOutcome.Done->done.add(source.uri)
                        is FileOutcome.Consent->consent.add(source to result)
                        is FileOutcome.Failed->Unit
                    }
                }
                if(consent.isNotEmpty()&&Build.VERSION.SDK_INT>=30&&consent.all{it.second.deletedBySystem&&it.first.uri.authority=="media"}){
                    for(group in consent.chunked(150)){
                        val sender=withContext(Dispatchers.IO){runCatching{MediaStore.createDeleteRequest(context.contentResolver,group.map{it.first.uri}).intentSender}.getOrNull()}
                        if(sender!=null&&authorize(sender))done.addAll(group.map{it.first.uri})
                        // Cancellation deliberately retains original files.
                    }
                }else{
                    for((source,request)in consent){
                        if(authorize(request.sender)){
                            if(request.deletedBySystem||withContext(Dispatchers.IO){performMediaFile(context,source.uri,null,true)} is FileOutcome.Done)done.add(source.uri)
                        }
                    }
                }
                for(source in sources.filter{it.uri in done})source.video?.let{vm.onVideoFileChanged(it,null,rescan=false)}
                if(sources.any{it.uri in done&&it.video!=null})vm.refreshAfterFileOperations()
                withContext(Dispatchers.IO){
                    for(source in sources.filter{it.uri in done}){
                        source.video?.let{runCatching{com.oflinetok.app.data.VideoThumbnails.get(context).evict(it)}}
                        source.photoCacheKey?.let{runCatching{context.imageLoader.diskCache?.remove(it)}}
                    }
                    if(done.isNotEmpty())context.imageLoader.memoryCache?.clear()
                }
                val retained=sources.size-done.size
                Toast.makeText(context,"已移入 ${done.size} 项"+if(retained>0||failedImports>0)"；${retained} 项原件保留，${failedImports} 项导入失败"else"",Toast.LENGTH_LONG).show()
            }finally{removing=false;onFinished(done)}
        }
    }
    if(visible)VaultScreen(vm,onClose,initial,removing,onRemoveOriginal={sources,failed,finished->moveOriginals(sources,failed,finished)})
}

private val VaultAccent=Color(0xFF65D8FF)
private val VaultBg=Color(0xFF101216)
private val VaultPanel=Color(0xFF20242A)
private enum class VaultAction{Import,Move,Delete,Rename,Details}
private fun readableSize(size:Long):String=when{
    size>=1024L*1024*1024->String.format(java.util.Locale.CHINA,"%.2f GB",size/1073741824.0)
    size>=1024L*1024->String.format(java.util.Locale.CHINA,"%.1f MB",size/1048576.0)
    else->"${size/1024} KB"
}

@Composable
private fun PasswordField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean){
    var visible by remember{mutableStateOf(false)}
    OutlinedTextField(value,onChange,modifier=Modifier.fillMaxWidth(),label={Text(label)},singleLine=true,enabled=enabled,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),
        visualTransformation=if(visible)VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon={IconButton(onClick={visible=!visible}){Icon(if(visible)Icons.Filled.VisibilityOff else Icons.Filled.Visibility,if(visible)"隐藏密码"else"显示密码")}})
}
@Composable
private fun VaultScreen(vm:AppViewModel,onClose:()->Unit,initial:ImportSource?,removing:Boolean,
    onRemoveOriginal:(List<ImportSource>,Int,(Set<Uri>)->Unit)->Unit){
    val context=LocalContext.current
    val store=remember{VaultStore(context)}
    val biometric=remember{VaultBiometrics(context)}
    val cache=remember{VaultThumbCache()}
    val scope=rememberCoroutineScope()
    val activity=remember(context){generateSequence(context){c->(c as? ContextWrapper)?.baseContext?.takeUnless{it===c}}.filterIsInstance<Activity>().firstOrNull()}
    var secret by remember{mutableStateOf<ByteArray?>(null)}
    var configured by remember{mutableStateOf(store.configured)}
    var biometricEnrolled by remember{mutableStateOf(biometric.enrolled)}
    var bioSignal by remember{mutableStateOf<CancellationSignal?>(null)}
    var bioMaster by remember{mutableStateOf<ByteArray?>(null)}
    var password by remember{mutableStateOf("")}
    var repeat by remember{mutableStateOf("")}
    var message by remember{mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    var progress by remember{mutableStateOf("")}
    var revision by remember{mutableIntStateOf(0)}
    var listing by remember{mutableStateOf(VaultListing(emptyList(),0))}
    var photos by remember{mutableStateOf(true)}
    var importing by remember{mutableStateOf(false)}
    var sources by remember{mutableStateOf<List<ImportSource>>(emptyList())}
    var sourceLoading by remember{mutableStateOf(false)}
    var photoAllowed by remember{mutableStateOf(hasPhotoPermission(context))}
    var accessSheet by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<Set<String>?>(null)}
    var importSelected by remember{mutableStateOf<Set<String>>(emptySet())}
    var initialHandled by remember{mutableStateOf(false)}
    var preview by remember{mutableStateOf<String?>(null)}
    var previewStart by remember{mutableStateOf<String?>(null)}
    var menu by remember{mutableStateOf(false)}
    var action by remember{mutableStateOf<VaultAction?>(null)}
    var actionEntries by remember{mutableStateOf<List<VaultEntry>>(emptyList())}
    var actionSources by remember{mutableStateOf<List<ImportSource>>(emptyList())}
    var rename by remember{mutableStateOf("")}
    val videos by vm.videos.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onClose)
    val blocked=busy||removing
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        accessSheet=false;photoAllowed=hasPhotoPermission(context);revision++
    }
    fun lock(){
        bioSignal?.cancel();bioSignal=null;bioMaster?.fill(0);bioMaster=null
        secret?.fill(0);secret=null;password="";repeat="";cache.clear();listing=VaultListing(emptyList(),0)
        preview=null;selected=null;importSelected=emptySet();sources=emptyList();close()
    }
    DisposableEffect(activity){
        val window=activity?.window
        val alreadySecure=window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE)!=0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose{bioSignal?.cancel();bioMaster?.fill(0);secret?.fill(0);cache.clear();if(!alreadySecure)window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){lock()}
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME){photoAllowed=hasPhotoPermission(context)}
    fun back(){
        if(blocked)return
        when{
            preview!=null->{preview=null;previewStart=null}
            importing->{importing=false;importSelected=emptySet()}
            selected!=null->selected=null
            else->lock()
        }
    }
    BackHandler{back()}
    fun authenticate(enabling:Boolean){
        val host=activity?:return
        if(bioSignal!=null||blocked)return
        val signal=CancellationSignal();val master=if(enabling)secret?.copyOf()?:return else null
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
        if(key!=null&&initial!=null&&!initialHandled){initialHandled=true;photos=initial.mime.startsWith("image/");actionSources=listOf(initial);action=VaultAction.Import}
    }
    LaunchedEffect(key,revision){
        if(key!=null){
            val copy=key.copyOf()
            listing=withContext(Dispatchers.IO){try{store.list(copy)}finally{copy.fill(0)}}
        }
    }
    LaunchedEffect(key,importing,photos,videos,photoAllowed,revision){
        if(key!=null&&importing){
            sourceLoading=true
            sources=if(photos)withContext(Dispatchers.IO){
                if(!photoAllowed)emptyList()
                else runCatching{GalleryRepository.photos(context).map{ImportSource(it.uri,it.name,it.mimeType,size=it.size,photoCacheKey="gallery-photo-thumb|${it.uri}|${it.dateModified}|${it.size}")}}.getOrDefault(emptyList())
            }else videos.filterNot{it.externalReadOnly}.map(::videoImportSource)
            sourceLoading=false
        }
    }
    val shown=remember(listing,photos){listing.entries.filter{it.photo==photos}}
    val tiles=remember(shown){shown.map{VaultTile("vault:"+it.id,it.name,it.photo,entry=it)}}
    val sourceTiles=remember(sources){sources.map{VaultTile("src:"+it.uri,it.name,it.mime.startsWith("image/"),source=it)}}
    fun toggle(id:String){selected=selected?.let{if(id in it)it-id else it+id}?:setOf(id)}
    fun toggleSource(id:String){importSelected=if(id in importSelected)importSelected-id else importSelected+id}
    fun startAction(which:VaultAction,entries:List<VaultEntry>){
        if(entries.isEmpty())return
        actionEntries=entries;action=which;menu=false
        if(which==VaultAction.Rename)rename=entries.first().name.substringBeforeLast('.')
    }
    fun importFiles(targets:List<ImportSource>){
        val master=secret?.copyOf()?:return
        busy=true;action=null
        scope.launch{
            val completed=mutableListOf<ImportSource>();var failures=0
            try{
                for((index,source)in targets.withIndex()){
                    progress="正在加密 ${index+1}/${targets.size}\n"+source.name
                    val thumb=cache.get("src:"+source.uri)
                    val result=withContext(Dispatchers.IO){
                        runCatching{
                            var lastUpdate=0L
                            store.importMedia(master,source.uri,source.name,source.mime,onProgress={bytes->
                                val now=android.os.SystemClock.elapsedRealtime()
                                if(now-lastUpdate>=250){lastUpdate=now;val label="正在加密 ${index+1}/${targets.size} · "+readableSize(bytes)+(if(source.size>0)" / "+readableSize(source.size)else"");scope.launch{progress=label}}
                            }).also{entry->
                                if(thumb!=null)runCatching{
                                    val encoded=ByteArrayOutputStream().use{out->thumb.compress(android.graphics.Bitmap.CompressFormat.JPEG,83,out);out.toByteArray()}
                                    try{store.writeThumbnail(master,entry,encoded)}finally{encoded.fill(0)}
                                }
                            }
                        }
                    }
                    if(result.isSuccess){
                        completed.add(source)
                        val entry=result.getOrThrow();listing=listing.copy(entries=listOf(entry)+listing.entries)
                    }else failures++
                }
            }finally{master.fill(0);busy=false;revision++}
            if(completed.isNotEmpty()){
                progress="正在移除已验证的原文件"
                onRemoveOriginal(completed,failures){done->
                    sources=sources.filterNot{it.uri in done};importSelected=emptySet();revision++
                    importing=false
                }
            }else message="导入失败，原文件保持不变"
        }
    }
    fun handlePrivate(which:VaultAction,targets:List<VaultEntry>){
        val master=secret?.copyOf()?:return
        busy=true;action=null;preview=null;previewStart=null
        scope.launch{
            var ok=0
            try{
                for((index,entry)in targets.withIndex()){
                    progress="正在处理 ${index+1}/${targets.size}\n"+entry.name
                    val success=withContext(Dispatchers.IO){runCatching{
                        when(which){
                            VaultAction.Move->store.moveOut(master,entry)
                            VaultAction.Delete->store.delete(entry)
                            VaultAction.Rename->{
                                val suffix=entry.name.substringAfterLast('.',"").takeIf{entry.name.contains('.')&&!it.isBlank()}
                                store.rename(master,entry,rename.trim()+(suffix?.let{".$it"}?:""))
                            }
                            else->Unit
                        }
                    }.isSuccess}
                    if(success){ok++;if(which!=VaultAction.Rename)listing=listing.copy(entries=listing.entries.filterNot{it.id==entry.id})}
                }
            }finally{master.fill(0);busy=false;selected=null;revision++}
            message="成功 ${ok} 项，未完成 ${targets.size-ok} 项"
            if(which==VaultAction.Move)vm.load(forceScan=true)
        }
    }
    Column(Modifier.fillMaxSize().background(VaultBg).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(onClick={back()},enabled=!blocked){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
            Column(Modifier.weight(1f)){
                Text(when{key==null->"私密空间";preview!=null->shown.firstOrNull{it.id==preview}?.name?:"私密预览";importing->"导入"+if(photos)"图片"else"视频";selected!=null->"已选 ${selected?.size?:0} 项";else->"私密空间"},style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(key!=null&&preview==null)Text(if(importing)"${importSelected.size} 项"else "${shown.size} 项",style=MaterialTheme.typography.labelSmall,color=Color(0xFF9CA4AF))
            }
            if(key!=null&&importing){
                TextButton(enabled=!blocked,onClick={importSelected=sourceTiles.map{it.id}.toSet()}){Text("全选")}
            }else if(key!=null){
                Box{
                    IconButton(onClick={menu=true},enabled=!blocked){Icon(Icons.Filled.MoreVert,"更多")}
                    DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                        val picked=if(preview!=null)shown.filter{it.id==preview}else shown.filter{"vault:"+it.id in selected.orEmpty()}
                        if(picked.isNotEmpty()){
                            DropdownMenuItem(text={Text("移出私密空间")},onClick={startAction(VaultAction.Move,picked)})
                            DropdownMenuItem(text={Text("重命名")},enabled=picked.size==1,onClick={startAction(VaultAction.Rename,picked)})
                            DropdownMenuItem(text={Text("详细信息")},onClick={startAction(VaultAction.Details,picked)})
                            DropdownMenuItem(text={Text("彻底删除",color=MaterialTheme.colorScheme.error)},onClick={startAction(VaultAction.Delete,picked)})
                        }else{
                            DropdownMenuItem(text={Text("多选")},onClick={menu=false;selected=emptySet()})
                            if(biometric.available())DropdownMenuItem(text={Text(if(biometricEnrolled)"关闭生物识别"else"启用生物识别")},onClick={
                                menu=false
                                if(biometricEnrolled){biometric.disable();biometricEnrolled=false}else authenticate(true)
                            })
                        }
                        DropdownMenuItem(text={Text("锁定")},onClick={menu=false;lock()})
                    }
                }
            }
        }
        if(key==null){
            Column(Modifier.fillMaxWidth().weight(1f).padding(28.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
                Box(Modifier.size(72.dp).background(VaultPanel,RoundedCornerShape(24.dp)),contentAlignment=Alignment.Center){Icon(Icons.Filled.Lock,null,tint=VaultAccent,modifier=Modifier.size(32.dp))}
                Spacer(Modifier.height(20.dp));Text(if(configured)"验证身份"else"设置独立密码",style=MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(16.dp));PasswordField(password,{password=it},"密码",!blocked)
                if(!configured){Spacer(Modifier.height(8.dp));PasswordField(repeat,{repeat=it},"再次输入密码",!blocked)}
                if(!configured&&repeat.isNotEmpty()&&password!=repeat)Text("两次密码不一致",color=MaterialTheme.colorScheme.error)
                Text("至少6个字符。请妥善记住密码。",style=MaterialTheme.typography.bodySmall,color=Color(0xFFB0B6BD),modifier=Modifier.padding(vertical=12.dp))
                Button(enabled=!blocked&&password.length>=6&&(configured||password==repeat),modifier=Modifier.fillMaxWidth(),onClick={
                    busy=true;val chars=password.toCharArray();password="";repeat=""
                    scope.launch{
                        val result=withContext(Dispatchers.IO){try{runCatching{if(configured)store.unlock(chars)else store.create(chars)}}finally{chars.fill('\u0000')}}
                        if(result.isSuccess){secret=result.getOrThrow();configured=true}else{delay(1000);message="密码错误或私密空间无法读取"}
                        busy=false
                    }
                }){Text(if(busy)"处理中…"else if(configured)"解锁"else"创建")}
                if(configured&&biometricEnrolled&&biometric.available())TextButton(enabled=!blocked&&bioSignal==null,onClick={authenticate(false)}){Text("指纹／生物识别解锁")}
            }
        }else if(preview!=null&&shown.isNotEmpty()){
            VaultPager(shown,previewStart?:preview!!,store,key,cache,onPage={preview=it.id},modifier=Modifier.weight(1f).fillMaxWidth())
        }else{
            Row(Modifier.fillMaxWidth().padding(8.dp).background(VaultPanel,RoundedCornerShape(18.dp)).padding(4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                listOf(true,false).forEach{photo->
                    val active=photo==photos
                    val bg by animateColorAsState(if(active)Color(0xFF31505D)else Color.Transparent,tween(180),label="tab")
                    Row(Modifier.weight(1f).background(bg,RoundedCornerShape(14.dp)).clickable(enabled=!blocked){
                        if(photos!=photo){photos=photo;selected=null;importSelected=emptySet();sources=emptyList()}
                    }.padding(vertical=12.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                        Icon(if(photo)Icons.Filled.Image else Icons.Filled.PlayCircle,null,tint=if(active)VaultAccent else Color.LightGray,modifier=Modifier.size(19.dp))
                        Spacer(Modifier.width(7.dp));Text(if(photo)"图片"else"视频",color=if(active)VaultAccent else Color.LightGray)
                    }
                }
            }
            AnimatedVisibility(selected!=null&&!importing,enter=fadeIn(tween(160)),exit=fadeOut(tween(120))){
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={selected=tiles.map{it.id}.toSet()},enabled=!blocked){Text("全选")}
                    TextButton(onClick={selected=null},enabled=!blocked){Text("取消")}
                    Spacer(Modifier.weight(1f))
                    Text("${selected?.size?:0} 项",color=VaultAccent)
                }
            }
            if(importing){
                if(photos&&photoAllowed&&com.oflinetok.app.gallery.hasPartialPhotoAccess(context))Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),horizontalArrangement=Arrangement.End){
                    MediaRoundAction(Icons.Filled.LockOpen,"授权更多图片",{accessSheet=true},enabled=!blocked)
                }
                if(photos&&!photoAllowed)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                    MediaRoundAction(Icons.Filled.PhotoLibrary,"授权图片",{accessSheet=true},enabled=!blocked)
                }else if(sourceLoading)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
                else if(sourceTiles.isEmpty())Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text("没有可导入的文件")}
                else VaultGrid(sourceTiles,store,key,cache,importSelected,{toggleSource(it.id)},{toggleSource(it.id)},Modifier.weight(1f).fillMaxWidth())
                Button(enabled=!blocked&&importSelected.isNotEmpty(),onClick={
                    actionSources=sourceTiles.filter{it.id in importSelected}.mapNotNull{it.source};action=VaultAction.Import
                },modifier=Modifier.fillMaxWidth().padding(12.dp)){Text("移入私密空间（${importSelected.size}）")}
            }else{
                if(listing.damaged>0)Text("发现 ${listing.damaged} 项无法读取",modifier=Modifier.padding(8.dp),color=MaterialTheme.colorScheme.error)
                if(tiles.isEmpty())Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                    Column(horizontalAlignment=Alignment.CenterHorizontally){Icon(if(photos)Icons.Filled.Image else Icons.Filled.PlayCircle,null,tint=Color(0xFF646D78),modifier=Modifier.size(48.dp));Spacer(Modifier.height(12.dp));Text(if(photos)"暂无私密图片"else"暂无私密视频")}
                }else VaultGrid(tiles,store,key,cache,selected,onClick={tile->
                    if(selected!=null)toggle(tile.id)else tile.entry?.let{preview=it.id;previewStart=it.id}
                },onLongClick={toggle(it.id)},modifier=Modifier.weight(1f).fillMaxWidth())
                Button(enabled=!blocked,onClick={selected=null;importing=true;importSelected=emptySet();if(photos&&!photoAllowed)accessSheet=true},modifier=Modifier.fillMaxWidth().padding(12.dp)){
                    Icon(Icons.Filled.Add,null);Spacer(Modifier.width(8.dp));Text(if(photos)"导入图片"else"导入视频")
                }
            }
        }
    }
    if(accessSheet)MediaAccessSheet(photo=true,onDismiss={accessSheet=false},onRequest={accessSheet=false;permission.launch(photoPermissions)})
    action?.let{which->
        when(which){
            VaultAction.Import->AlertDialog(onDismissRequest={action=null},title={Text("移入私密空间？")},text={Text("已选 ${actionSources.size} 项。加密并完整校验成功后自动请求移除原件；系统可能要求你确认。失败或取消授权时保留原文件。")},
                confirmButton={TextButton(onClick={importFiles(actionSources)}){Text("确认移入")}},dismissButton={TextButton(onClick={action=null}){Text("取消")}})
            VaultAction.Move,VaultAction.Delete->AlertDialog(onDismissRequest={action=null},title={Text(if(which==VaultAction.Move)"移出私密空间？"else"永久删除？")},
                text={Text(if(which==VaultAction.Move)"将 ${actionEntries.size} 项恢复到普通相册，验证写入成功后移除私密副本。"else"永久删除 ${actionEntries.size} 项私密文件，无法撤销。")},
                confirmButton={TextButton(onClick={handlePrivate(which,actionEntries)}){Text("确认",color=if(which==VaultAction.Delete)MaterialTheme.colorScheme.error else VaultAccent)}},dismissButton={TextButton(onClick={action=null}){Text("取消")}})
            VaultAction.Rename->AlertDialog(onDismissRequest={action=null},title={Text("重命名")},text={OutlinedTextField(rename,{rename=it},singleLine=true,label={Text("文件名（保留原格式）")})},
                confirmButton={TextButton(enabled=rename.isNotBlank()&&rename.length<=180&&rename.none{it=='/'||it=='\\'||it.code<32},onClick={handlePrivate(which,actionEntries)}){Text("确定")}},dismissButton={TextButton(onClick={action=null}){Text("取消")}})
            VaultAction.Details->AlertDialog(onDismissRequest={action=null},title={Text("详细信息")},text={Column{
                Text("文件数：${actionEntries.size}");Text("大小："+readableSize(actionEntries.sumOf{it.size}))
                if(actionEntries.size==1){val item=actionEntries.first();Text("文件名：${item.name}");Text("类型：${item.mime}");Text("位置：应用独立加密存储");Text("导入时间："+java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(item.added)))}
            }},confirmButton={TextButton(onClick={action=null}){Text("确定")}})
        }
    }
    if(busy&&key!=null)AlertDialog(onDismissRequest={},title={Text("正在处理")},text={Column{LinearProgressIndicator(Modifier.fillMaxWidth());Spacer(Modifier.height(12.dp));Text(progress)}},confirmButton={})
    message?.let{AlertDialog(onDismissRequest={message=null},title={Text("提示")},text={Text(it)},confirmButton={TextButton(onClick={message=null}){Text("确定")}})}
}
