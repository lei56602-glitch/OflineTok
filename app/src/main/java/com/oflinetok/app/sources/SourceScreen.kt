package com.oflinetok.app.sources

import android.content.Context
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oflinetok.app.ui.*
import com.oflinetok.app.vault.VaultStore
import com.oflinetok.app.vault.VaultBiometrics
import com.github.catvod.utils.DiagLog
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SourceDraft(val original:MediaSource?=null,val name:String="",val url:String="",val kind:SourceKind?=null,val file:Uri?=null,val fileFormat:SourceFormat.Type=SourceFormat.Type.UNKNOWN,val connectEngine:Boolean=false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourceScreen(onViewerOpen:(Boolean)->Unit,onOpenSecurity:()->Unit={}){
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("source_ui",Context.MODE_PRIVATE)}
    val accessStore=remember{SourceAccessStore(context)}
    val scope=rememberCoroutineScope()
    var sources by remember{mutableStateOf<List<MediaSource>>(emptyList())}
    var hiddenIds by remember{mutableStateOf(prefs.getStringSet("hidden_sources",emptySet()).orEmpty().toSet())}
    var revealHidden by remember{mutableStateOf(false)}
    var authSignal by remember{mutableStateOf<CancellationSignal?>(null)}
    val vault=remember{VaultStore(context)}
    val biometrics=remember{VaultBiometrics(context)}
    val securityPrefs=remember{context.getSharedPreferences("vault_security_preferences",Context.MODE_PRIVATE)}
    var privateIntro by remember{mutableStateOf(false)}
    var passwordPrompt by remember{mutableStateOf(false)}
    var passwordChecking by remember{mutableStateOf(false)}
    var authError by remember{mutableStateOf<String?>(null)}
    var biometricError by remember{mutableStateOf<String?>(null)}
    var authEpoch by remember{mutableIntStateOf(0)}
    val activity=remember(context){HiddenSourceAuth.activity(context)}
    val visibleSources=remember(sources,hiddenIds,revealHidden){
        sources.filter{SourceVisibility.belongs(it.id,hiddenIds,revealHidden)}
    }
    var loaded by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var lazyBusy by remember{mutableStateOf(false)}
    var backgroundLoadingId by remember{mutableStateOf<String?>(null)}
    var pythonBusy by remember{mutableStateOf(false)}
    var pythonStatus by remember{mutableStateOf("")}
    var showLog by remember{mutableStateOf(false)}
    var nodeBusy by remember{mutableStateOf(false)}
    var draft by remember{mutableStateOf<SourceDraft?>(null)}
    var message by remember{mutableStateOf<String?>(null)}
    var manage by remember{mutableStateOf(false)}
    var remove by remember{mutableStateOf<MediaSource?>(null)}
    var mode by remember{mutableStateOf(SourceKind.parse(prefs.getString("kind",null)))}
    var selectedProject by remember{mutableStateOf<SourceProject?>(null)}
    var browseEpoch by remember{mutableIntStateOf(0)}
    var group by remember{mutableStateOf("")}
    var sourceFilter by remember{mutableStateOf<String?>(null)}
    var search by remember{mutableStateOf("")}
    var favoritesOnly by remember{mutableStateOf(false)}
    var favorites by remember{mutableStateOf(prefs.getStringSet("favorites",emptySet()).orEmpty().toSet())}
    var play by remember{mutableStateOf<NetworkPlayRequest?>(null)}
    var details by remember{mutableStateOf<NetworkItem?>(null)}
    var alternativeSearching by remember{mutableStateOf(false)}
    var alternativeLoading by remember{mutableStateOf(false)}
    var filters by remember{mutableStateOf(false)}
    var searchOpen by remember{mutableStateOf(false)}
    var remoteRows by remember{mutableStateOf<Map<String,MediaSource>>(emptyMap())}
    var liveCoverFallbacks by remember{mutableStateOf<Map<String,Map<String,String>>>(emptyMap())}
    var pageBusy by remember{mutableStateOf(false)}
    var pageError by remember{mutableStateOf<String?>(null)}
    val viewerCallback by rememberUpdatedState(onViewerOpen)
    fun saveHidden(next:Set<String>){
        // Persist only IDs, not credentials. A fresh session never restores the reveal state.
        hiddenIds=next.toSet();prefs.edit().putStringSet("hidden_sources",hiddenIds).apply()
    }
    fun clearCinema(){
        browseEpoch++;selectedProject=null;mode=null
        play=null;details=null;draft=null;remove=null;manage=false;filters=false;message=null;alternativeSearching=false;alternativeLoading=false
        search="";group="";sourceFilter=null;remoteRows=emptyMap();liveCoverFallbacks=emptyMap()
        favoritesOnly=false;pageError=null
    }
    fun cancelPrivateAuth(){
        authEpoch++;val pending=authSignal;authSignal=null;pending?.cancel()
        passwordPrompt=false;privateIntro=false;passwordChecking=false;authError=null;biometricError=null
    }
    fun lockHidden(){
        cancelPrivateAuth()
        revealHidden=false;clearCinema()
    }
    fun enterPrivate(){
        clearCinema();passwordPrompt=false;privateIntro=false;authError=null;biometricError=null;revealHidden=true
    }
    fun toggleHidden(){
        if(revealHidden)return
        if(authSignal!=null||passwordPrompt||privateIntro||passwordChecking||biometricError!=null)return
        if(!vault.configured){
            if(!prefs.getBoolean("private_cinema_intro",false))privateIntro=true else enterPrivate()
            return
        }
        val host=activity
        if(host!=null&&biometrics.enrolled&&biometrics.available()&&securityPrefs.getBoolean("biometricDefault",true)){
            val signal=CancellationSignal();authSignal=signal
            biometrics.authenticate(host,signal,null,onUnlocked={key->
                key.fill(0)
                if(authSignal===signal&&!signal.isCanceled){authSignal=null;enterPrivate()}
            },onComplete={ok,info->
                if(authSignal===signal){authSignal=null;if(!ok)biometricError=info}
            },onUsePassword={
                if(authSignal===signal){authSignal=null;passwordPrompt=true}
            },onCanceled={
                if(authSignal===signal){authSignal=null}
            })
        }else passwordPrompt=true
    }
    fun markHidden(source:MediaSource,hidden:Boolean){
        if(!SourceVisibility.belongs(source.id,hiddenIds,revealHidden))return
        saveHidden(if(hidden)hiddenIds+source.id else hiddenIds-source.id)
        clearCinema()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){
        if(revealHidden)lockHidden()else if(authSignal!=null||passwordPrompt||privateIntro||passwordChecking||biometricError!=null)cancelPrivateAuth()
    }
    DisposableEffect(activity,revealHidden){
        val window=activity?.window
        val protectedSession=revealHidden
        val wasSecure=window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE)!=0
        if(protectedSession)window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose{if(protectedSession&&!wasSecure)window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
    }
    DisposableEffect(Unit){onDispose{authSignal?.cancel()}}

    LaunchedEffect(Unit){sources=withContext(Dispatchers.IO){SourceCatalog.restore(context)};loaded=true}
    LaunchedEffect(play!=null){viewerCallback(play!=null)}
    DisposableEffect(Unit){onDispose{viewerCallback(false)}}
    fun persist(next:List<MediaSource>){
        scope.launch{
            val removed=sources.map{it.id}.toSet()-next.map{it.id}.toSet()
            val ok=withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next);removed.forEach{accessStore.remove(it)};val keep=next.map{it.runtimeId}.toSet();sources.filter{it.id in removed&&it.runtimeId.isNotBlank()&&it.runtimeId !in keep}.forEach{SourceRuntimeClient.remove(context,it.runtimeId)}}}
            if(ok.isSuccess){sources=next;saveHidden(hiddenIds.intersect(next.map{it.id}.toSet()))} else message="无法保存播放源： "+ok.exceptionOrNull()?.localizedMessage.orEmpty()
        }
    }
    fun favorite(item:NetworkItem){
        favorites=if(item.key in favorites)favorites-item.key else favorites+item.key
        prefs.edit().putStringSet("favorites",favorites).apply()
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            val title=runCatching{context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null}}.getOrNull()
            draft=SourceDraft(name=title?.substringBeforeLast('.')?:"导入播放源",file=uri,fileFormat=SourceFormat.byName(title?:uri.lastPathSegment.orEmpty()))
        }
    }
    fun connectRuntime(targets:List<MediaSource>){
        if(busy)return
        val eligible=targets.filter{SourceVisibility.belongs(it.id,hiddenIds,revealHidden)}
        if(eligible.isEmpty())return
        busy=true;manage=false
        val epoch=browseEpoch
        val snapshot=sources
        scope.launch{
            val results=withContext(Dispatchers.IO){
                // Fetch each configuration once and keep the original station identity and cinema.
                val refreshed=mutableMapOf<String,Result<List<MediaSource>>>()
                eligible.map{target->
                    target.id to runCatching{
                        if(target.runtimeId.isNotBlank()&&target.runtimeVersion==2)SourceRuntimeClient.refresh(context,target)
                        else if(target.engine==SourceEngine.Playlist&&target.kind==SourceKind.Live&&target.url.isNotBlank())
                            SourceCatalog.reloadPending(target,accessStore.get(target.id),context)
                        else{
                            val origin=target.origin.ifBlank{target.url}
                            require(SourceCatalog.allowed(origin)){"此站源缺少原始配置，请重新导入"}
                            val feeds=refreshed.getOrPut(origin){runCatching{SourceCatalog.loadSources("",origin,null,context=context)}}.getOrThrow()
                            val matches=if(target.stationKey.isNotBlank())feeds.filter{it.stationKey==target.stationKey}
                                else feeds.filter{it.name==target.name}
                            val feed=matches.singleOrNull()?:feeds.singleOrNull()?.takeIf{target.stationKey.isBlank()&&it.stationKey.isBlank()&&target.origin.isBlank()}
                                ?:error("未匹配到此站源，请重新导入")
                            require(feed.state==SourceImportState.Ready) {feed.notice.ifBlank{"此站源仍需兼容引擎"}}
                            feed.copy(id=target.id,name=target.name,origin=target.origin.ifBlank{origin},stationKey=target.stationKey.ifBlank{feed.stationKey})
                        }
                    }
                }
            }
            if(epoch==browseEpoch){
                val mapped=results.mapNotNull{(id,result)->result.getOrNull()?.takeIf{SourceVisibility.belongs(id,hiddenIds,revealHidden)}?.let{id to it}}.toMap()
                if(mapped.isNotEmpty()){
                    val next=snapshot.map{mapped[it.id]?:it}
                    val saved=withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next);mapped.keys.forEach{accessStore.remove(it)}}}
                    if(saved.isSuccess){
                        sources=next;remoteRows=emptyMap();group="";search="";pageError=null
                        if(epoch==browseEpoch){
                            val connected=mapped.values.first();val kind=connected.items.firstOrNull()?.kind?:connected.kind?:SourceKind.Film
                            mode=kind;selectedProject=SourceProject.of(kind);sourceFilter=connected.id;browseEpoch++
                            message="已识别并连接 "+mapped.size+" 个站源，读取 "+mapped.values.sumOf{it.items.size}+" 项目录"+(if(mapped.size<eligible.size)"；其余站源暂不可用" else "")
                        }
                    }else message="无法保存引擎站源"
                }else message=results.firstOrNull()?.second?.exceptionOrNull()?.localizedMessage?:"内置引擎没有返回可用目录"
            }
            busy=false
        }
    }
    fun submit(d:SourceDraft,prepared:PreparedSource?=null,newAccess:SourceAccess?=null){
        if(busy)return
        busy=true;draft=null
        val snapshot=sources
        val hiddenSnapshot=hiddenIds
        val privateSnapshot=revealHidden
        DiagLog.log(context,"import","点击确认 name="+d.name+" file="+(d.file!=null)+" hasPrepared="+(prepared!=null)+" url="+d.url.take(120))
        scope.launch{
            val result=withContext(Dispatchers.IO){
                runCatching{
                    val existing=d.original
                    val id=existing?.id?:java.util.UUID.randomUUID().toString()
                    val access=newAccess?:existing?.let{accessStore.get(it.id)}?:SourceAccess()
                    DiagLog.step(context,"import","开始导入 name="+d.name+" id="+id)
                    val detected=when{
                        prepared!=null->{
                            DiagLog.step(context,"import","执行 prepared.complete")
                            val rows=prepared.complete()
                            DiagLog.step(context,"import","prepared.complete 完成 count="+rows.size+" ready="+rows.count{it.state==SourceImportState.Ready}+" failed="+rows.count{it.state==SourceImportState.Failed})
                            rows
                        }
                        existing!=null&&existing.url.isBlank()&&d.url.isBlank()->listOf(existing.copy(name=d.name.ifBlank{existing.name}))
                        else->SourceCatalog.loadSources(d.name,d.url.trim(),d.kind,id,access,context)
                    }
                    require(detected.isNotEmpty()){"没有可以保存的播放源"}
                    val mapped=detected.any{it.bridgeTarget!=null}
                    if(mapped)require(existing==null){"请从播放源管理导入批量兼容映射"}
                    val bridge=if(mapped)SourceBridgeMerge.connect(snapshot,detected,hiddenSnapshot,privateSnapshot)else null
                    val imported=when{
                        bridge!=null->bridge.connected
                        d.connectEngine->{
                            val old=requireNotNull(existing)
                            val feed=detected.singleOrNull()?:error("请提供一个站源的目录接口，批量接口使用兼容映射")
                            require(feed.state==SourceImportState.Ready&&feed.items.any{SourceBrowsePolicy.itemAvailable(it)}){"兼容接口没有返回可用媒体目录"}
                            require(feed.url.startsWith("https://",true)){"兼容接口需要 HTTPS"}
                            listOf(feed.copy(id=old.id,name=d.name.ifBlank{old.name},origin=old.origin,stationKey=old.stationKey,engine=SourceEngine.Bridge))
                        }
                        else->detected.map{feed->if(existing!=null&&feed.id==existing.id)feed.copy(origin=feed.origin.ifBlank{existing.origin},stationKey=feed.stationKey.ifBlank{existing.stationKey},engine=if(feed.engine==SourceEngine.Unknown)existing.engine else feed.engine)else feed}
                    }
                    val importedIds=imported.map{it.id}.toSet()
                    val replaceOrigin=d.original==null&&d.url.isNotBlank()&&!mapped
                    val next=bridge?.sources?:snapshot.filterNot{it.id==id||it.id in importedIds||(replaceOrigin&&it.id !in hiddenSnapshot&&SourceAddress.sameEndpoint(it.origin,d.url.trim()))}+imported
                    imported.forEach{source->
                        if(mapped||d.connectEngine){
                            // Never retransmit credentials from the original configuration to a new provider.
                            if(access.hasConfiguration&&access.matches(source.url))accessStore.save(source.id,access)else accessStore.remove(source.id)
                        }else if(newAccess!=null||access.hasConfiguration)accessStore.save(source.id,access)
                    }
                    SourceCatalog.save(context,next)
                    (snapshot.map{it.id}.toSet()-next.map{it.id}.toSet()).forEach{accessStore.remove(it)}
                    DiagLog.step(context,"import","保存完成 total="+next.size+" imported="+imported.size)
                    next to imported
                }
            }
            busy=false
            result.onSuccess{(next,imported)->
                DiagLog.log(context,"import","界面应用结果 imported="+imported.size+" kinds="+imported.map{it.kind?.name}.distinct())
                saveHidden(SourceVisibility.afterImport(hiddenIds,d.original?.id,imported.map{it.id}.toSet()).intersect(next.map{it.id}.toSet()))
                if(d.original==null&&revealHidden)lockHidden()
                sources=next;remoteRows=emptyMap();pageError=null
                val importedKinds=imported.filter{SourceVisibility.belongs(it.id,hiddenIds,revealHidden)}.flatMap{source->source.items.map{it.kind}.ifEmpty{listOfNotNull(source.kind)}}.distinct()
                val first=listOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video,SourceKind.Live,SourceKind.Library,SourceKind.Web,SourceKind.Plugin).firstOrNull{it in importedKinds}
                if(first!=null){mode=first;selectedProject=SourceProject.of(first);browseEpoch++}
                if(mode!=null&&!revealHidden)prefs.edit().putString("kind",mode?.name).apply()
                group="";sourceFilter=null;search=""
                if(importedKinds.isNotEmpty()) message=sourceImportMessage(imported)
                DiagLog.log(context,"import","结果弹窗生成完成 messageLen="+(message?.length?:0))
            }.onFailure{
                DiagLog.logError(context,"import","导入异常 name="+d.name,it)
                if(d.original==null||SourceVisibility.belongs(d.original.id,hiddenIds,revealHidden)){message=SourceImportErrors.message(it);draft=d}
            }
        }
    }
    val availableKinds=remember(visibleSources){SourceKind.entries.filter{k->visibleSources.any{s->SourceBrowsePolicy.stationAvailable(s,k)}}}
    val project=selectedProject?:mode?.let{SourceProject.of(it)}?:SourceProject.OnDemand
    val kinds=project.kinds.filter{it!=SourceKind.Plugin}
    val currentKind=mode?.takeIf{it in kinds}?:availableKinds.firstOrNull{it in kinds}?:kinds.first()
    val stations=remember(visibleSources,currentKind){visibleSources.filter{SourceBrowsePolicy.stationAvailable(it,currentKind)}}
    val effectiveSource=SourceBrowsePolicy.selectedStation(stations,sourceFilter)
    val activeSources=remember(stations,effectiveSource){stations.filter{effectiveSource==null||it.id==effectiveSource}}
    val lazyTarget=if(effectiveSource!=null&&activeSources.size==1)activeSources.firstOrNull{it.pendingCatalogLoad&&it.id!=backgroundLoadingId}else null
    LaunchedEffect(effectiveSource,lazyTarget?.id,lazyTarget?.runtimeId,lazyTarget?.url,lazyTarget?.notice,browseEpoch){
        val target=lazyTarget
        if(target==null){lazyBusy=false;return@LaunchedEffect}
        val epoch=browseEpoch
        lazyBusy=true
        DiagLog.log(context,"lazy","开始加载站源 name="+target.name+" runtime="+target.runtimeId+" url="+target.url.take(120))
        val result=withContext(Dispatchers.IO){runCatching{SourceCatalog.reloadPending(target,accessStore.get(target.id),context)}}
        try{
            if(epoch==browseEpoch){
                result.onSuccess{loaded->
                    DiagLog.log(context,"lazy","站源加载成功 name="+target.name+" items="+loaded.items.size+" categories="+loaded.categories.size)
                    val next=sources.map{old->if(old.id==target.id)loaded.copy(id=old.id,name=old.name,origin=old.origin.ifBlank{loaded.origin},stationKey=old.stationKey.ifBlank{loaded.stationKey},engine=if(loaded.engine==SourceEngine.Unknown)old.engine else loaded.engine)else old}
                    sources=next
                    remoteRows=remoteRows-target.id
                    if(group.isNotBlank()&&group !in loaded.categories.keys&&loaded.items.none{it.category==group})group=""
                    withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next)}}
                }.onFailure{error->
                    DiagLog.logError(context,"lazy","站源加载失败 name="+target.name+" runtime="+target.runtimeId,error)
                    val reason=SourceImportErrors.message(error)
                    val next=sources.map{old->if(old.id==target.id)old.copy(notice=reason)else old}
                    sources=next
                    withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next)}}
                    message="“${target.name.take(24)}”加载失败：$reason\n可以在上方“当前站源”切换其他站源，或在“管理播放源”里重试。"
                }
            }
        }finally{if(epoch==browseEpoch)lazyBusy=false}
    }
    val currentEffectiveId by rememberUpdatedState(effectiveSource)
    // Load the selected station first (above), then preload the remaining configured sites
    // strictly one at a time with a pause. Never run a whole configuration in parallel.
    LaunchedEffect(loaded){
        if(!loaded)return@LaunchedEffect
        while(true){
            delay(1500)
            if(busy||lazyBusy||pageBusy||backgroundLoadingId!=null)continue
            val target=sources.firstOrNull{s->s.id !in hiddenIds&&s.kind!=SourceKind.Plugin&&s.pendingCatalogLoad&&s.id!=currentEffectiveId}?:continue
            backgroundLoadingId=target.id
            DiagLog.log(context,"prefetch","后台开始加载 name="+target.name+" runtime="+target.runtimeId+" url="+target.url.take(120))
            val result=withContext(Dispatchers.IO){runCatching{SourceCatalog.reloadPending(target,accessStore.get(target.id),context)}}
            try{
                val current=sources.firstOrNull{it.id==target.id}
                if(current!=null&&current.pendingCatalogLoad){
                    result.onSuccess{loadedSource->
                        DiagLog.log(context,"prefetch","后台加载成功 name="+target.name+" items="+loadedSource.items.size+" categories="+loadedSource.categories.size)
                        val next=sources.map{old->if(old.id==target.id)loadedSource.copy(id=old.id,name=old.name,origin=old.origin.ifBlank{loadedSource.origin},stationKey=old.stationKey.ifBlank{loadedSource.stationKey},engine=if(loadedSource.engine==SourceEngine.Unknown)old.engine else loadedSource.engine)else old}
                        sources=next
                        remoteRows=remoteRows-target.id
                        withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next)}}
                    }.onFailure{error->
                        DiagLog.logError(context,"prefetch","后台加载失败 name="+target.name+" runtime="+target.runtimeId,error)
                        val reason=SourceImportErrors.message(error)
                        val next=sources.map{old->if(old.id==target.id)old.copy(notice=reason)else old}
                        sources=next
                        withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next)}}
                    }
                }
            }finally{if(backgroundLoadingId==target.id)backgroundLoadingId=null}
        }
    }
    val unavailableCount=remember(visibleSources,project){visibleSources.count{s->s.state!=SourceImportState.Ready&&project.kinds.any{SourceProject.hasKind(s,it)}}}
    fun switchProject(next:SourceProject){
        if(project==next)return
        browseEpoch++;selectedProject=next
        mode=next.kinds.firstOrNull{it in availableKinds}?:next.kinds.first()
        if(!revealHidden)prefs.edit().putString("kind",mode?.name).apply()
        group="";sourceFilter=null;search="";favoritesOnly=false;filters=false
        details=null;remoteRows=emptyMap();liveCoverFallbacks=emptyMap();pageError=null
    }
    fun switchKind(next:SourceKind){
        if(currentKind==next)return
        browseEpoch++;mode=next;selectedProject=SourceProject.of(next)
        if(!revealHidden)prefs.edit().putString("kind",next.name).apply()
        group="";sourceFilter=null;search="";favoritesOnly=false;filters=false
        details=null;remoteRows=emptyMap();liveCoverFallbacks=emptyMap();pageError=null
    }
    LaunchedEffect(activeSources,currentKind,remoteRows){
        if(currentKind==SourceKind.Live){
            for(source in activeSources){
                val current=remoteRows[source.id]?:source
                val logos=withContext(Dispatchers.IO){SourceCatalog.liveLogoFallbacks(current)}
                if(liveCoverFallbacks[source.id]!=logos)liveCoverFallbacks=liveCoverFallbacks+(source.id to logos)
            }
        }
    }
    val categoryItems=remember(activeSources,remoteRows,currentKind,liveCoverFallbacks){
        activeSources.flatMap{s->(remoteRows[s.id]?.items?:s.items).filter{it.kind==currentKind&&SourceBrowsePolicy.itemAvailable(it)}.map{
            NetworkItem(s.id,it,s.epg,liveCoverFallbacks[s.id]?.get(it.id).orEmpty(),s.state,s.notice,s.name)
        }}
    }
    val groups=remember(activeSources,remoteRows,currentKind){
        activeSources.flatMap{s->
            val scopedItems=(remoteRows[s.id]?.items?:s.items).filter{it.kind==currentKind}
            val sourceGroups=if(s.cms&&s.kind==SourceKind.Film)(s.categoryNames+s.categories.keys).filter{SourceImportRules.categoryKind(it)==currentKind} else if(s.items.all{it.kind==currentKind})s.categoryNames+s.categories.keys else emptyList()
            sourceGroups+scopedItems.map{it.category}
        }.filter{it.isNotBlank()}.distinct()
    }
    LaunchedEffect(currentKind,activeSources){
        if(currentKind in listOf(SourceKind.Drama,SourceKind.Video)&&categoryItems.isEmpty()&&group.isBlank()){
            activeSources.flatMap{it.categories.keys}.firstOrNull{SourceImportRules.categoryKind(it)==currentKind}?.let{group=it}
        }
    }
    val shown=remember(categoryItems,group,search,favoritesOnly,favorites,remoteRows){
        categoryItems.filter{row->(group.isBlank()||row.item.category==group||(remoteRows.containsKey(row.sourceId)&&activeSources.any{it.id==row.sourceId&&it.cms&&group in it.categories}))&&row.item.title.contains(search.trim(),true)&&(!favoritesOnly||row.key in favorites)}
    }
    val pageScope=remember(activeSources,project,currentKind,revealHidden,group,search){Any()}
    var pagingRequest by remember(pageScope){mutableIntStateOf(0)}
    LaunchedEffect(pageScope){
        remoteRows=emptyMap();pageError=null
        if(group.isBlank()&&search.isBlank())return@LaunchedEffect
        delay(350)
        pageBusy=true
        try{
            val rows=withContext(Dispatchers.IO){
                activeSources.filter{it.cms&&(group.isBlank()||group in it.categories||search.isNotBlank())}.mapNotNull{s->
                    runCatching{SourceCatalog.page(s,1,group,search.trim(),accessStore.get(s.id),context)}.getOrNull()?.let{s.id to it}
                }.toMap()
            }
            remoteRows=rows
        }finally{pageBusy=false}
    }
    LaunchedEffect(pageScope,pagingRequest){
        if(pagingRequest==0)return@LaunchedEffect
        pageBusy=true;pageError=null
        try{
            val snapshot=remoteRows
            val result=withContext(Dispatchers.IO){
                activeSources.filter{it.cms&&(group.isBlank()||group in it.categories||search.isNotBlank())}.mapNotNull{s->
                    val current=snapshot[s.id]?:s
                    if(current.page>=current.pageCount)null else {
                        val next=SourceCatalog.page(current,current.page+1,group,search.trim(),accessStore.get(s.id),context)
                        s.id to next.copy(items=(current.items+next.items).distinctBy{it.id})
                    }
                }.toMap()
            }
            remoteRows=snapshot+result
        }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){pageError=e.localizedMessage?:"下一页加载失败"}finally{pageBusy=false}
    }
    val hasNext=activeSources.any{s->s.cms&&(group.isBlank()||group in s.categories||search.isNotBlank())&&(remoteRows[s.id]?:s).let{it.page<it.pageCount}}
    fun localAlternatives(row:NetworkItem):List<NetworkItem> = visibleSources.filter{s->s.id!=row.sourceId&&SourceBrowsePolicy.stationAvailable(s,row.item.kind)}.mapNotNull{s->
        s.items.firstOrNull{SourceBrowsePolicy.itemAvailable(it)&&SourceBrowsePolicy.sameTitle(row.item,it)}?.let{NetworkItem(s.id,it,s.epg,state=s.state,sourceName=s.name)}
    }
    fun open(item:NetworkItem){
        if(busy||!SourceVisibility.belongs(item.sourceId,hiddenIds,revealHidden))return
        if(item.state==SourceImportState.Unsupported||item.state==SourceImportState.Failed){message=item.notice.ifBlank{item.item.description};return}
        if(item.item.kind==SourceKind.Plugin){message=item.item.description;return}
        if(item.item.kind==SourceKind.Web){
            val address=item.item.externalUrl
            if(!SourceCatalog.allowed(address)){message="无效的网页链接";return}
            runCatching{
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,Uri.parse(address)).addCategory(android.content.Intent.CATEGORY_BROWSABLE))
            }.onFailure{message="未找到可打开链接的浏览器"}
            return
        }
        if(item.item.kind==SourceKind.Film||item.item.kind==SourceKind.Drama||item.item.episodes.isEmpty()&&item.item.remoteId.isNotBlank()){
            val source=sources.firstOrNull{it.id==item.sourceId}?:return
            busy=true
            val requestEpoch=browseEpoch
            scope.launch{
                val resolved=withContext(Dispatchers.IO){runCatching{SourceCatalog.detail(source,item.item,accessStore.get(source.id),context)}}
                busy=false
                if(requestEpoch==browseEpoch&&SourceVisibility.belongs(item.sourceId,hiddenIds,revealHidden)){
                    resolved.onSuccess{resolvedItem->
                        val row=item.copy(item=resolvedItem,sourceName=source.name)
                        play=if(item.item.kind==SourceKind.Video)NetworkPlayRequest(listOf(row))else NetworkPlayRequest(listOf(row),episodes=true,alternatives=localAlternatives(row))
                    }.onFailure{message=SourceImportErrors.message(it)}
                }
            }
        }else{
            val playable=(if(item.item.kind==SourceKind.Live)categoryItems else shown).filter{it.item.episodes.any{ep->ep.lines.isNotEmpty()}}
            val index=playable.indexOfFirst{it.key==item.key}
            if(index>=0)play=NetworkPlayRequest(playable,index)else message="没有可播放地址"
        }
    }
    val playingKey=play?.takeIf{it.episodes}?.items?.firstOrNull()?.key
    LaunchedEffect(playingKey,revealHidden){
        if(playingKey==null){alternativeSearching=false;return@LaunchedEffect}
        val original=play?.items?.firstOrNull()?:return@LaunchedEffect
        val cached=localAlternatives(original)
        val remote=visibleSources.filter{s->s.id!=original.sourceId&&s.cms&&SourceBrowsePolicy.stationAvailable(s,original.item.kind)&&cached.none{it.sourceId==s.id}}.take(6)
        if(remote.isEmpty())return@LaunchedEffect
        alternativeSearching=true
        try{
            val found=withContext(Dispatchers.IO){
                remote.chunked(3).flatMap{batch->coroutineScope{
                    batch.map{s->async{
                        runCatching{SourceCatalog.page(s,1,"",original.item.title,accessStore.get(s.id),context).items.firstOrNull{SourceBrowsePolicy.sameTitle(original.item,it)&&SourceBrowsePolicy.itemAvailable(it)}
                            ?.let{NetworkItem(s.id,it,s.epg,state=s.state,sourceName=s.name)}}.getOrNull()
                    }}.awaitAll().filterNotNull()
                }}
            }
            if(play?.items?.firstOrNull()?.key==playingKey&&SourceVisibility.belongs(original.sourceId,hiddenIds,revealHidden)){
                play=play?.copy(alternatives=(cached+found).filter{SourceVisibility.belongs(it.sourceId,hiddenIds,revealHidden)}.distinctBy{it.sourceId})
            }
        }finally{alternativeSearching=false}
    }
    fun openAlternative(alternative:NetworkItem){
        if(alternativeLoading||!SourceVisibility.belongs(alternative.sourceId,hiddenIds,revealHidden))return
        val current=play?.items?.firstOrNull()?.key?:return
        val source=visibleSources.firstOrNull{it.id==alternative.sourceId}?:return
        val epoch=browseEpoch
        alternativeLoading=true
        scope.launch{
            val resolved=withContext(Dispatchers.IO){runCatching{SourceCatalog.detail(source,alternative.item,accessStore.get(source.id),context)}}
            alternativeLoading=false
            if(epoch==browseEpoch&&play?.items?.firstOrNull()?.key==current&&SourceVisibility.belongs(source.id,hiddenIds,revealHidden)){
                resolved.onSuccess{item->val row=alternative.copy(item=item,sourceName=source.name);play=NetworkPlayRequest(listOf(row),episodes=true,alternatives=localAlternatives(row))}
                    .onFailure{message=SourceImportErrors.message(it)}
            }
        }
    }
    if(play!=null){
        NetworkPlayer(play!!,onBack={play=null;message=null;alternativeLoading=false},onFavorite=::favorite,isFavorite={it.key in favorites},onAlternative=::openAlternative,alternativesLoading=alternativeSearching||alternativeLoading)
        message?.let{AlertDialog(onDismissRequest={message=null},title={Text("播放源")},text={Text(it)},confirmButton={TextButton(onClick={message=null}){Text("确定")}})}
        return
    }
    val configuration=LocalConfiguration.current
    val wide=configuration.orientation==Configuration.ORIENTATION_LANDSCAPE&&configuration.screenWidthDp>=500
    Column(Modifier.fillMaxSize().background(MediaBackground).statusBarsPadding()){
        if(wide){
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                Text("播放源",color=Color.White,fontSize=20.sp,fontWeight=FontWeight.SemiBold)
                SourceCinemaTabs(revealHidden,loaded,Modifier.weight(1f),{if(revealHidden)lockHidden()else cancelPrivateAuth()},::toggleHidden)
                SourceProjectTabs(project,availableKinds.any{it in SourceProject.Other.kinds},Modifier.weight(1f),::switchProject)
                IconButton(onClick={searchOpen=!searchOpen;if(!searchOpen)search=""},modifier=Modifier.size(38.dp)){Icon(Icons.Filled.Search,"搜索",tint=MediaAccent)}
                IconButton(onClick={if(!openFongMiTv(context))message=NO_FONGMI_TV},modifier=Modifier.size(38.dp)){Icon(Icons.Filled.LiveTv,"影视TV",tint=MediaAccent)}
                IconButton(onClick={manage=true},enabled=loaded,modifier=Modifier.size(38.dp)){Icon(Icons.Filled.Settings,"管理",tint=MediaAccent)}
            }
        }else{
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                Text("播放源",color=Color.White,fontSize=26.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                IconButton(onClick={searchOpen=!searchOpen;if(!searchOpen)search=""}){Icon(Icons.Filled.Search,"搜索",tint=if(searchOpen)MediaAccent else Color.White)}
                TextButton(onClick={if(!openFongMiTv(context))message=NO_FONGMI_TV}){Icon(Icons.Filled.LiveTv,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(4.dp));Text("影视TV",color=MediaAccent)}
                TextButton(onClick={manage=true},enabled=loaded){Icon(Icons.Filled.Settings,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(5.dp));Text("管理",color=MediaAccent)}
            }
            SourceCinemaTabs(revealHidden,loaded,Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=3.dp),{if(revealHidden)lockHidden()else cancelPrivateAuth()},::toggleHidden)
            SourceProjectTabs(project,availableKinds.any{it in SourceProject.Other.kinds},Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=3.dp),::switchProject)
        }
        AnimatedVisibility(visible=searchOpen){
            Box(Modifier.padding(horizontal=14.dp,vertical=4.dp)){
                MediaSearch(search,{search=it},Modifier.fillMaxWidth(),when(project){SourceProject.OnDemand->"搜索影视、短剧或视频";SourceProject.Live->"搜索频道";SourceProject.Other->"搜索其他来源"})
            }
        }
        if(loaded&&stations.isNotEmpty()){
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                Box(Modifier.weight(1f)){
                    Row(Modifier.fillMaxWidth().height(43.dp).clip(RoundedCornerShape(12.dp)).background(MediaSurface).clickable{filters=true}.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                        Text("当前站源",color=MediaMuted,style=MaterialTheme.typography.labelMedium,maxLines=1)
                        Text(stations.firstOrNull{it.id==effectiveSource}?.name?:"全部站源",color=Color.White,modifier=Modifier.weight(1f),fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                        Icon(Icons.Filled.KeyboardArrowDown,"切换站源",tint=MediaAccent)
                    }
                    DropdownMenu(expanded=filters,onDismissRequest={filters=false},modifier=Modifier.heightIn(max=400.dp)){
                        DropdownMenuItem(text={Text("全部站源")},leadingIcon={Icon(if(effectiveSource==null)Icons.Filled.CheckCircle else Icons.Filled.Dns,null,tint=MediaAccent)},onClick={sourceFilter=SourceBrowsePolicy.ALL_STATIONS;filters=false;group="";remoteRows=emptyMap();browseEpoch++})
                        stations.forEach{s->DropdownMenuItem(text={Text(s.name,maxLines=2)},leadingIcon={Icon(if(effectiveSource==s.id)Icons.Filled.CheckCircle else Icons.Filled.Dns,null,tint=MediaAccent)},onClick={sourceFilter=s.id;filters=false;group="";remoteRows=emptyMap();browseEpoch++})}
                    }
                }
                Box(Modifier.height(43.dp).clip(RoundedCornerShape(12.dp)).background(if(favoritesOnly)Color(0xFF294651)else MediaSurface).clickable{favoritesOnly=!favoritesOnly}.padding(horizontal=11.dp),contentAlignment=Alignment.Center){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        Icon(if(favoritesOnly)Icons.Filled.Star else Icons.Filled.StarBorder,"收藏",tint=if(favoritesOnly)MediaAccent else Color.White,modifier=Modifier.size(20.dp));Text("收藏",color=if(favoritesOnly)MediaAccent else Color.White,style=MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        if(loaded&&project!=SourceProject.Live){
            LazyRow(contentPadding=PaddingValues(horizontal=12.dp,vertical=2.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items(kinds){k->SourceCompactChip(if(k==SourceKind.Film)"影视"else k.label,currentKind==k){switchKind(k)}}
            }
        }
        if(loaded&&stations.isNotEmpty()){
            LazyRow(contentPadding=PaddingValues(horizontal=12.dp,vertical=3.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                item{SourceCategoryTab(if(currentKind==SourceKind.Film)"推荐"else"全部",group.isBlank()){group=""}}
                items(groups.filter{it!="待适配"&&it!="接口不可用"}){g->SourceCategoryTab(g,group==g){group=g}}
            }
        }
        if(busy||pageBusy||lazyBusy||(backgroundLoadingId!=null&&backgroundLoadingId==effectiveSource))LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=14.dp),color=MediaAccent)
        if(!loaded){
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){CircularProgressIndicator(color=MediaAccent)}
        }else if(stations.isEmpty()){
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal=24.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
                Icon(if(project==SourceProject.Live)Icons.Filled.LiveTv else Icons.Filled.Movie,null,tint=MediaMuted,modifier=Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(if(project==SourceProject.Live)"暂无可用直播频道"else if(project==SourceProject.Other)"暂无可用媒体库或网页"else"暂无可用影视目录",color=Color.White,style=MaterialTheme.typography.titleMedium)
                if(unavailableCount>0)Text("有 "+unavailableCount+" 个未适配或不可用站源，已保留在管理中。",color=MediaMuted,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(top=8.dp))
                Spacer(Modifier.height(18.dp))
                if(visibleSources.isEmpty()&&!revealHidden)SourceImportEntry(Modifier.fillMaxWidth(),busy,{draft=SourceDraft()},{picker.launch(arrayOf("*/*"))})
                else FilledTonalButton(onClick={manage=true},colors=ButtonDefaults.filledTonalButtonColors(containerColor=MediaSurface,contentColor=MediaAccent)){Text("管理播放源")}
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick={if(!openFongMiTv(context))message=NO_FONGMI_TV},colors=ButtonDefaults.outlinedButtonColors(contentColor=MediaAccent)){Icon(Icons.Filled.LiveTv,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("用影视TV打开全部播放源")}
            }
        }else if(shown.isEmpty()&&!hasNext){
            val selectedStation=stations.firstOrNull{it.id==effectiveSource}
            val failedNotice=selectedStation?.let{s->s.notice.takeIf{it.isNotBlank()&&s.items.isEmpty()&&s.categories.isEmpty()}}.orEmpty()
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                Column(horizontalAlignment=Alignment.CenterHorizontally){
                    Text(if(pageBusy||busy||lazyBusy||backgroundLoadingId==effectiveSource)"正在加载"else if(failedNotice.isNotBlank())"加载失败：$failedNotice"else"当前站源没有匹配内容",color=MediaMuted,textAlign=TextAlign.Center,modifier=Modifier.padding(horizontal=24.dp))
                    if(failedNotice.isNotBlank()&&selectedStation!=null)TextButton(enabled=!busy&&!pageBusy&&!lazyBusy,onClick={
                        val sid=selectedStation.id
                        val next=sources.map{ if(it.id==sid) it.copy(notice="") else it }
                        sources=next
                        scope.launch{withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next)}}}
                    }){Text("重试")}
                }
            }
        }else key(revealHidden,project,currentKind,group,search,effectiveSource){
            val scrollKey="grid:"+revealHidden+":"+currentKind.name+":"+effectiveSource.orEmpty()
            val state=rememberLazyGridState(initialFirstVisibleItemIndex=prefs.getInt(scrollKey,0).coerceIn(0,shown.lastIndex.coerceAtLeast(0)))
            DisposableEffect(state,scrollKey){onDispose{prefs.edit().putInt(scrollKey,state.firstVisibleItemIndex).apply()}}
            val columns=SourceBrowsePolicy.columns(configuration.screenWidthDp,wide)
            LazyVerticalGrid(columns=GridCells.Fixed(columns),state=state,modifier=Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp),
                horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                items(shown,key={it.key}){item->SourceCard(item,item.key in favorites){open(item)}}
                if(hasNext||pageError!=null)item(span={GridItemSpan(maxLineSpan)}){
                    TextButton(onClick={if(!pageBusy)pagingRequest++},enabled=!pageBusy,modifier=Modifier.fillMaxWidth()){
                        Text(if(pageBusy)"正在加载"else if(pageError!=null)"加载失败，重试"else"加载更多")
                    }
                }
            }
            LaunchedEffect(state,shown){
                snapshotFlow{state.layoutInfo.visibleItemsInfo.lastOrNull()?.index?:-1}.distinctUntilChanged().collectLatest{last->
                    val upcoming=shown.drop((last+1).coerceAtLeast(0)).take(12)
                    // Authorized covers use the source-scoped fetcher on demand, never the public cache.
                    val public=withContext(Dispatchers.IO){upcoming.filter{row->val url=row.item.cover.ifBlank{row.fallbackCover};accessStore.get(row.sourceId).headers(url).isEmpty()}.map{it.item.cover.ifBlank{it.fallbackCover}}}
                    CoverPrefetcher.prefetch(context,public)
                }
            }
            LaunchedEffect(state,shown.size,hasNext,pageBusy,pageError){
                if(hasNext&&!pageBusy&&pageError==null&&shown.isNotEmpty()){
                    snapshotFlow{state.layoutInfo.visibleItemsInfo.lastOrNull()?.index?:-1}.distinctUntilChanged().collectLatest{last->if(last>=shown.size-4)pagingRequest++}
                }
            }
        }
    }
    if(privateIntro){
        AlertDialog(onDismissRequest={privateIntro=false},title={Text("私人影院")},text={Text("当前尚未设置隐私空间密码。可直接进入；设置后将使用相同的密码或已启用的生物识别验证。前往「我的」，连续点击小李视频三次即可设置。")},
            confirmButton={TextButton(onClick={privateIntro=false;prefs.edit().putBoolean("private_cinema_intro",true).apply();onOpenSecurity()}){Text("前往设置")}},
            dismissButton={TextButton(onClick={prefs.edit().putBoolean("private_cinema_intro",true).apply();enterPrivate()}){Text("暂不设置，直接进入")}})
    }
    biometricError?.let{error->
        AlertDialog(onDismissRequest={biometricError=null},title={Text("生物识别不可用")},text={Text(error)},
            confirmButton={TextButton(onClick={biometricError=null;passwordPrompt=true}){Text("使用密码")}},
            dismissButton={TextButton(onClick={biometricError=null}){Text("取消")}})
    }
    if(passwordPrompt){
        var password by remember{mutableStateOf("")}
        AlertDialog(onDismissRequest={if(!passwordChecking){password="";cancelPrivateAuth()}},title={Text("验证隐私空间密码")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(password,{password=it;authError=null},label={Text("密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!passwordChecking)
                authError?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                TextButton(onClick={password="";lockHidden();onOpenSecurity()},enabled=!passwordChecking){Text("忘记密码？前往隐私空间")}
            }},
            confirmButton={TextButton(enabled=password.isNotEmpty()&&!passwordChecking,onClick={
                val entered=password.toCharArray();password="";passwordChecking=true;authError=null
                val epoch=authEpoch
                scope.launch{
                    val ok=withContext(Dispatchers.IO){try{vault.unlock(entered).fill(0);true}catch(_:Exception){false}finally{entered.fill(0.toChar())}}
                    if(epoch==authEpoch){passwordChecking=false;if(ok)enterPrivate()else authError="密码错误，请重试"}
                }
            }){Text(if(passwordChecking)"验证中…"else"进入私人影院")}},
            dismissButton={TextButton(onClick={password="";cancelPrivateAuth()},enabled=!passwordChecking){Text("取消")}})
    }
    draft?.let{d->
        val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
        var name by remember(d){mutableStateOf(d.name)}
        var url by remember(d){mutableStateOf(d.url)}
        var advanced by remember(d){mutableStateOf(false)}
        var protocol by remember(d){mutableStateOf("")}
        var token by remember(d){mutableStateOf("")}
        var allowLanHttp by remember(d){mutableStateOf(false)}
        var username by remember(d){mutableStateOf("")}
        var secret by remember(d){mutableStateOf("")}
        var authorization by remember(d){mutableStateOf("")}
        var cookie by remember(d){mutableStateOf("")}
        var key by remember(d){mutableStateOf("")}
        var iv by remember(d){mutableStateOf("")}
        var algorithm by remember(d){mutableStateOf("")}
        var approvedAccess by remember(d){mutableStateOf<SourceAccess?>(null)}
        var accessLoaded by remember(d){mutableStateOf(d.original==null)}
        var prepared by remember(d){mutableStateOf<PreparedSource?>(null)}
        var checking by remember(d){mutableStateOf(false)}
        var probeError by remember(d){mutableStateOf<String?>(null)}
        var showError by remember(d){mutableStateOf(false)}
        var retry by remember(d){mutableIntStateOf(0)}
        val renameOnly=d.original!=null&&d.original.url.isBlank()&&d.file==null&&!d.connectEngine
        LaunchedEffect(d){
            if(d.original!=null&&!d.connectEngine){
                val saved=withContext(Dispatchers.IO){accessStore.get(d.original.id)}
                authorization=saved.authorization;cookie=saved.cookie;key=saved.key;iv=saved.iv;algorithm=saved.algorithm
                protocol=saved.protocol;token=saved.token;username=saved.username;secret=saved.password;allowLanHttp=saved.allowLanHttp
                advanced=saved.hasConfiguration;accessLoaded=true
            }else accessLoaded=true
        }
        val rawAccess=SourceAccess(SourceAccess.originOf(url.trim()),authorization.trim(),cookie.trim(),key=key.trim(),algorithm=algorithm.trim(),iv=iv.trim(),protocol=protocol,token=token.trim(),username=username.trim(),password=secret,allowLanHttp=allowLanHttp)
        val access=runCatching{rawAccess.configured(url.trim(),protocol)}.getOrDefault(rawAccess)
        val requiresConnect=access.protocol.isNotBlank()&&access.hasSecrets&&access!=approvedAccess
        LaunchedEffect(d,url,name,access,accessLoaded,retry,requiresConnect){
            prepared=null;probeError=null;showError=false;checking=false
            if(!accessLoaded||renameOnly||requiresConnect||d.file==null&&url.isBlank())return@LaunchedEffect
            if(d.connectEngine&&!url.trim().startsWith("https://",true)){probeError="兼容接口必须使用 HTTPS";return@LaunchedEffect}
            delay(550)
            checking=true
            try{
                val result=withContext(Dispatchers.IO){
                    val id=d.original?.id?:java.util.UUID.randomUUID().toString()
                    if(d.file!=null)SourceCatalog.prepareFile(context,d.file,name,d.fileFormat,d.kind,id,access)
                    else SourceCatalog.prepareNetwork(name,url.trim(),d.kind?.takeUnless{d.connectEngine&&it==SourceKind.Plugin},id,access,context)
                }
                prepared=result
            }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){
                probeError=SourceImportErrors.message(e)
                showError=url.contains("://")||d.file!=null||SourceLocalPath.looksLike(url)
            }finally{checking=false}
        }
        ModalBottomSheet(onDismissRequest={draft=null},sheetState=sheet,containerColor=MediaSurface){
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(if(d.connectEngine)"连接可信兼容引擎"else if(d.original!=null)"编辑播放源"else"导入播放源",style=MaterialTheme.typography.titleLarge,color=Color.White)
                if(d.connectEngine)Text("输入已授权的 HTTPS 媒体目录接口（CMS、媒体 JSON 或播放列表）。不会下载运行原站点的 JAR 或脚本。",color=MediaMuted,style=MaterialTheme.typography.bodySmall)
                if(!renameOnly)OutlinedTextField(
                    value=if(d.file!=null)d.name else url,
                    onValueChange={url=it;prepared=null;probeError=null},
                    readOnly=d.file!=null,singleLine=true,label={Text(if(d.file!=null)"已选择文件"else"粘贴播放源地址")},
                    placeholder={Text("https://… 或本地文件路径")},modifier=Modifier.fillMaxWidth(),
                    trailingIcon={if(!d.connectEngine)IconButton(onClick={picker.launch(arrayOf("*/*"))}){Icon(Icons.Filled.FolderOpen,"选择播放源文件",tint=Color(0xFFFFCA55))}},
                    isError=probeError!=null)
                OutlinedTextField(name,{name=it;prepared=null},label={Text("名称（可选）")},singleLine=true,modifier=Modifier.fillMaxWidth())
                if(!renameOnly){
                    TextButton(onClick={advanced=!advanced},modifier=Modifier.align(Alignment.End)){Text(if(advanced)"收起授权参数"else"高级授权参数")}
                    if(advanced){
                        Text("仅填写你有权访问的接口参数；默认仅在同源 HTTPS 发送授权。",color=MediaMuted,style=MaterialTheme.typography.bodySmall)
                        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            item{SourcePill("自动协议",protocol.isBlank()){protocol="";prepared=null}}
                            items(LibraryProtocol.entries){entry->SourcePill(entry.label,protocol==entry.name){protocol=entry.name;prepared=null}}
                        }
                        if(access.protocol.isNotBlank()&&access.protocol!=LibraryProtocol.XPath.name){
                            Text("当前协议： "+access.protocol,color=MediaAccent,style=MaterialTheme.typography.labelMedium)
                            if(SourceAccess.isLanHttp(access.endpoint)&&access.protocol!=LibraryProtocol.Xtream.name){
                                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked=allowLanHttp,onCheckedChange={allowLanHttp=it;prepared=null});Text("允许可信局域网 HTTP（凭证未加密传输）",color=MediaMuted,style=MaterialTheme.typography.bodySmall)}
                            }
                            OutlinedTextField(username,{username=it;prepared=null},label={Text("账号 / 域\\账号（可选）")},singleLine=true,modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(secret,{secret=it;prepared=null},label={Text("服务密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(token,{token=it;prepared=null},label={Text("媒体库 API 令牌")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                        }
                        OutlinedTextField(authorization,{authorization=it;prepared=null},label={Text("Authorization（可选）")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(cookie,{cookie=it;prepared=null},label={Text("Cookie（可选）")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            items(listOf("" to "自动识别","AES-GCM" to "AES-GCM","AES-CBC" to "AES-CBC")){option->
                                SourcePill(option.second,algorithm==option.first){algorithm=option.first;prepared=null}
                            }
                        }
                        OutlinedTextField(key,{key=it;prepared=null},label={Text("授权密钥（Base64 / hex:）")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(iv,{iv=it;prepared=null},label={Text("IV / Nonce（可选）")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                    }
                    if(requiresConnect)Button(onClick={approvedAccess=access;retry++},modifier=Modifier.fillMaxWidth()){Text("连接并识别授权媒体库")}
                    if(checking)LinearProgressIndicator(Modifier.fillMaxWidth(),color=MediaAccent)
                    Text(when{requiresConnect->"等待连接授权媒体库";checking->"正在识别源类型…";probeError!=null->"识别失败";prepared!=null->"识别结果 · 确认后分流";else->"导入前自动识别"},color=MediaMuted,style=MaterialTheme.typography.labelLarge)
                    SourceImportPreview(prepared?.rows.orEmpty())
                    probeError?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
                    if(probeError!=null)TextButton(onClick={retry++}){Text("重新识别")}
                }
                Button(enabled=!busy&&!checking&&(renameOnly||prepared!=null||probeError!=null),onClick={
                    if(probeError!=null)showError=true
                    else if(renameOnly||prepared!=null)submit(d.copy(name=name.trim(),url=url.trim()),prepared,access)
                },modifier=Modifier.fillMaxWidth().height(52.dp)){
                    Text(if(d.connectEngine)"验证并连接"else if(d.original!=null)"保存"else"确认导入")
                }
            }
        }
        if(showError&&probeError!=null)AlertDialog(onDismissRequest={showError=false},title={Text("无法识别播放源")},text={Text(probeError.orEmpty())},confirmButton={TextButton(onClick={showError=false}){Text("重新输入")}})
    }
    if(manage){
        val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
        ModalBottomSheet(onDismissRequest={manage=false},sheetState=sheet,containerColor=MediaSurface){
            LaunchedEffect(manage,pythonBusy){if(manage)pythonStatus=withContext(Dispatchers.IO){PythonModuleInstaller.status(context)}}
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically){
                Text("管理播放源",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f),color=Color.White)
                Text(if(revealHidden)"私人影院"else"公开影院",color=MediaMuted)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                SourceImportEntry(Modifier.fillMaxWidth(),busy,{manage=false;draft=SourceDraft()},{manage=false;picker.launch(arrayOf("*/*"))})
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                    Text("内置播放源引擎",color=MediaMuted)
                    TextButton(enabled=!busy,onClick={showLog=true}){Text("错误日志")}
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(enabled=!pythonBusy&&!busy,onClick={
                        pythonBusy=true
                        scope.launch{
                            val result=withContext(Dispatchers.IO){runCatching{PythonModuleInstaller.download(context)}}
                            pythonBusy=false
                            result.onSuccess{
                                DiagLog.log(context,"python","下载完成，打开安装器")
                                PythonModuleInstaller.install(context,it)
                                message="请在系统安装界面完成安装；若提示签名冲突，先点「卸载Python引擎」再重装"
                            }.onFailure{message="Python 引擎下载失败："+(it.localizedMessage?:"未知错误")}
                        }
                    }){Text(when{pythonBusy->"正在下载Python引擎…";else->"安装/重装Python引擎"})}
                    if(PythonModuleInstaller.isInstalled(context))TextButton(enabled=!busy,onClick={PythonModuleInstaller.uninstall(context)}){Text("卸载Python引擎")}
                }
                if(pythonStatus.isNotBlank())Text("Python引擎："+pythonStatus,color=MediaMuted,style=MaterialTheme.typography.labelSmall)
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(enabled=!nodeBusy&&!busy,onClick={
                        if(NodeModuleInstaller.isInstalled(context))message="Node.js 运行模块已安装，可点「重新识别」恢复 Node.js 站源"
                        else{
                            nodeBusy=true
                            scope.launch{
                                val result=withContext(Dispatchers.IO){runCatching{NodeModuleInstaller.download(context)}}
                                nodeBusy=false
                                result.onSuccess{NodeModuleInstaller.install(context,it)}
                                    .onFailure{message="Node.js 引擎下载失败："+(it.localizedMessage?:"未知错误")}
                            }
                        }
                    }){Text(when{nodeBusy->"正在下载Node.js引擎…";NodeModuleInstaller.isInstalled(context)->"Node.js引擎已安装";else->"安装Node.js引擎"})}
                    TextButton(enabled=!busy&&visibleSources.any{it.state!=SourceImportState.Ready},onClick={connectRuntime(visibleSources.filter{it.state!=SourceImportState.Ready})}){Text("重新识别")}
                }
            }
            if(revealHidden)Text("新导入的源默认公开；兼容映射只连接当前影院已有站源。",color=MediaMuted,modifier=Modifier.padding(horizontal=20.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
            if(visibleSources.any{it.state==SourceImportState.Unsupported||it.state==SourceImportState.Failed})Text("待连接站源可在更多中连接授权目录；批量映射文件通过上方导入。",color=MediaMuted,modifier=Modifier.padding(horizontal=20.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=420.dp)){
                items(visibleSources,key={it.id}){s->
                    val hidden=s.id in hiddenIds
                    var actions by remember(s.id){mutableStateOf(false)}
                    ListItem(headlineContent={Text(s.name,maxLines=1,overflow=TextOverflow.Ellipsis)},
                        supportingContent={Column{Text((if(hidden)"私人 · "else"")+when{s.id==backgroundLoadingId->"后台加载中…";s.pendingCatalogLoad->"首次打开时加载";s.state==SourceImportState.Unsupported->if(s.engine.needsProvider)"待连接 · "+s.engine.label else "待适配";s.state==SourceImportState.Failed->"接口不可用";s.state==SourceImportState.Unverified->"待验证";else->s.items.count{SourceBrowsePolicy.itemAvailable(it)}.toString()+" 项 · "+s.items.map{it.kind.label}.distinct().joinToString("、")},color=if(s.state==SourceImportState.Ready)MediaMuted else Color(0xFFFFCA80));if(s.notice.isNotBlank())Text(s.notice,color=MediaMuted,maxLines=3,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall)}},
                        leadingContent={Icon(if(hidden)Icons.Filled.Lock else Icons.Filled.Dns,null,tint=MediaAccent)},
                        trailingContent={Box{
                            IconButton(enabled=!busy,onClick={actions=true}){Icon(Icons.Filled.MoreVert,"播放源操作")}
                            DropdownMenu(expanded=actions,onDismissRequest={actions=false}){
                                if(s.state!=SourceImportState.Ready||s.lazyCatalogSource)DropdownMenuItem(text={Text(if(s.pendingCatalogLoad)"立即加载此站源"else if(s.runtimeId.isBlank())"重新识别此站源"else "刷新内置引擎目录")},leadingIcon={Icon(Icons.Filled.Link,null)},onClick={actions=false;connectRuntime(listOf(s))})
                                if(s.state!=SourceImportState.Ready)DropdownMenuItem(text={Text("连接可信兼容引擎")},leadingIcon={Icon(Icons.Filled.Link,null)},onClick={actions=false;manage=false;draft=SourceDraft(s,s.name,"",s.kind,connectEngine=true)})
                                if(s.url.isNotBlank())DropdownMenuItem(text={Text("更新播放源")},leadingIcon={Icon(Icons.Filled.Refresh,null)},onClick={actions=false;manage=false;submit(SourceDraft(s,s.name,s.url,s.kind))})
                                DropdownMenuItem(text={Text("编辑播放源")},leadingIcon={Icon(Icons.Filled.Edit,null)},onClick={actions=false;manage=false;draft=SourceDraft(s,s.name,s.url,s.kind)})
                                DropdownMenuItem(text={Text(if(hidden)"移回公开影院"else"移入私人影院")},leadingIcon={Icon(if(hidden)Icons.Filled.LockOpen else Icons.Filled.Lock,null)},onClick={actions=false;markHidden(s,!hidden)})
                                DropdownMenuItem(text={Text("删除播放源",color=MaterialTheme.colorScheme.error)},leadingIcon={Icon(Icons.Filled.Delete,null)},onClick={actions=false;manage=false;remove=s})
                            }
                        }})
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(12.dp))
        }
    }
    remove?.let{s->AlertDialog(onDismissRequest={remove=null},title={Text("删除播放源？")},text={Text(s.name)},confirmButton={TextButton(onClick={remove=null;persist(sources.filterNot{it.id==s.id});sourceFilter=null;group=""}){Text("删除",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={remove=null}){Text("取消")}})}
    message?.let{AlertDialog(onDismissRequest={message=null},title={Text("播放源")},text={Text(it)},confirmButton={TextButton(onClick={message=null}){Text("确定")}})}
    if(showLog)ErrorLogDialog(onDismiss={showLog=false})
}

@Composable
private fun SourceCompactChip(label:String,selected:Boolean,onClick:()->Unit){
    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(if(selected)Color(0xFF294651)else MediaSurface).clickable(onClick=onClick).padding(horizontal=13.dp,vertical=8.dp),contentAlignment=Alignment.Center){
        Text(label,color=if(selected)MediaAccent else Color(0xFFD7DCE2),fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,style=MaterialTheme.typography.labelMedium,maxLines=1)
    }
}
@Composable
private fun SourceCategoryTab(label:String,selected:Boolean,onClick:()->Unit){
    Column(Modifier.clickable(onClick=onClick).padding(horizontal=10.dp,vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text(label,color=if(selected)MediaAccent else Color(0xFFD7DCE2),style=MaterialTheme.typography.titleSmall,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,maxLines=1)
        Box(Modifier.width(24.dp).height(2.dp).clip(CircleShape).background(if(selected)MediaAccent else Color.Transparent))
    }
}
@Composable
private fun SourceCinemaTabs(privateSelected:Boolean,enabled:Boolean,modifier:Modifier,onPublic:()->Unit,onPrivate:()->Unit){
    Row(modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(MediaSurface).padding(3.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)){
        listOf(false,true).forEach{privateTab->
            val selected=privateSelected==privateTab
            Row(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(if(selected)MediaAccent else Color.Transparent).clickable(enabled=!privateTab||enabled,onClick=if(privateTab)onPrivate else onPublic),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                val tint=if(selected)Color(0xFF11252D)else Color(0xFFD7DCE2)
                Text(if(privateTab)"私人影院"else"公开影院",color=tint,fontWeight=FontWeight.Medium,style=MaterialTheme.typography.labelLarge,maxLines=1)
                if(privateTab){Spacer(Modifier.width(4.dp));Icon(Icons.Filled.Lock,null,tint=tint,modifier=Modifier.size(12.dp))}
            }
        }
    }
}
@Composable
private fun SourceProjectTabs(project:SourceProject,showOther:Boolean,modifier:Modifier,onSelect:(SourceProject)->Unit){
    val entries=if(showOther||project==SourceProject.Other)SourceProject.entries else listOf(SourceProject.OnDemand,SourceProject.Live)
    Row(modifier.height(37.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        entries.forEach{entry->
            val selected=entry==project
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(if(selected)Color(0xFF294651)else MediaSurface).clickable{onSelect(entry)},contentAlignment=Alignment.Center){
                Text(when(entry){SourceProject.OnDemand->"影视点播";SourceProject.Live->"电视直播";SourceProject.Other->"其他来源"},color=if(selected)MediaAccent else Color(0xFFD7DCE2),style=MaterialTheme.typography.labelLarge,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,maxLines=1)
            }
        }
    }
}
@Composable
private fun SourceImportEntry(modifier:Modifier,busy:Boolean,onPaste:()->Unit,onFile:()->Unit){
    Row(modifier.height(62.dp).clip(RoundedCornerShape(18.dp)).background(MediaSurface).clickable(enabled=!busy,onClick=onPaste).padding(horizontal=14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Icon(Icons.Filled.Link,null,tint=MediaAccent,modifier=Modifier.size(22.dp))
        Text("粘贴或导入播放源",color=Color.White,modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
        IconButton(enabled=!busy,onClick=onFile){Icon(Icons.Filled.FolderOpen,"从文件管理器导入",tint=Color(0xFFFFCA55),modifier=Modifier.size(29.dp))}
    }
}
@Composable
private fun SourceImportPreview(rows:List<SourceImportInfo>){
    @Composable fun Tile(kind:SourceKind,icon:ImageVector,modifier:Modifier,large:Boolean=false){
        val matching=rows.filter{it.kind==kind}
        val count=matching.sumOf{it.count}
        val pending=matching.filter{it.state==SourceImportState.Unsupported}.sumOf{it.count}
        val failed=matching.filter{it.state==SourceImportState.Failed}.sumOf{it.count}
        val unverified=matching.filter{it.state==SourceImportState.Unverified}.sumOf{it.count}
        Column(modifier.clip(RoundedCornerShape(14.dp)).background(if(count>0)Color(0xFF294651)else MediaBackground).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                Icon(icon,null,tint=if(count>0)MediaAccent else MediaMuted,modifier=Modifier.size(if(large)25.dp else 18.dp))
                Text(kind.label,color=if(count>0)Color.White else MediaMuted,style=MaterialTheme.typography.labelLarge)
            }
            Text(if(count==0)"未识别"else "${count} 个源",color=if(count>0)MediaAccent else MediaMuted,style=if(large)MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall)
            if(pending+failed+unverified>0)Text(listOfNotNull(
                if(pending>0)"${pending} 待适配"else null,if(failed>0)"${failed} 不可用"else null,if(unverified>0)"${unverified} 待连接"else null
            ).joinToString(" · "),color=Color(0xFFFFCA80),style=MaterialTheme.typography.labelSmall)
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Tile(SourceKind.Film,Icons.Filled.Movie,Modifier.weight(1f),true);Tile(SourceKind.Live,Icons.Filled.LiveTv,Modifier.weight(1f),true)}
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Tile(SourceKind.Video,Icons.Filled.PlayCircle,Modifier.weight(1f));Tile(SourceKind.Drama,Icons.Filled.VideoLibrary,Modifier.weight(1f))}
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Tile(SourceKind.Library,Icons.Filled.Folder,Modifier.weight(1f));Tile(SourceKind.Web,Icons.Filled.Language,Modifier.weight(1f))}
        if(rows.any{it.kind==SourceKind.Plugin})Tile(SourceKind.Plugin,Icons.Filled.Extension,Modifier.fillMaxWidth())
    }
}
@Composable
private fun SourcePill(label:String,selected:Boolean,onClick:()->Unit){
    val bg by animateColorAsState(if(selected)Color(0xFF294651)else MediaSurface,label="sourcePill")
    Box(Modifier.clip(CircleShape).background(bg).clickable(onClick=onClick).padding(horizontal=15.dp,vertical=10.dp),contentAlignment=Alignment.Center){
        Text(label,color=if(selected)MediaAccent else Color(0xFFD7DCE2),style=MaterialTheme.typography.labelMedium,maxLines=1)
    }
}
@Composable
private fun SourceCard(row:NetworkItem,favorite:Boolean,onClick:()->Unit){
    val context=LocalContext.current
    val item=row.item
    val live=item.kind==SourceKind.Live
    if(row.state==SourceImportState.Unsupported||row.state==SourceImportState.Failed||item.kind==SourceKind.Plugin||item.kind==SourceKind.Web){
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MediaSurface).clickable(onClick=onClick).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Icon(if(item.kind==SourceKind.Web)Icons.Filled.OpenInBrowser else Icons.Filled.Extension,null,tint=MediaAccent,modifier=Modifier.size(28.dp))
            Text(item.title,color=Color.White,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(when{row.state==SourceImportState.Unsupported->"待适配";row.state==SourceImportState.Failed->"接口不可用";item.kind==SourceKind.Web->"浏览器打开";else->item.category+" · 未启用"},color=MediaMuted,style=MaterialTheme.typography.labelSmall)
        }
        return
    }
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick=onClick)){
        Box(Modifier.fillMaxWidth().aspectRatio(if(live)16f/9f else .67f).background(Brush.linearGradient(listOf(Color(0xFF293945),MediaSurface))),contentAlignment=Alignment.Center){
            SourceCover(item,row.fallbackCover,Modifier.fillMaxSize(),sourceId=row.sourceId)
            if(live)Box(Modifier.align(Alignment.TopStart).padding(5.dp).background(Color(0xFFD43F4A),RoundedCornerShape(6.dp)).padding(horizontal=5.dp,vertical=2.dp)){Text("直播",color=Color.White,style=MaterialTheme.typography.labelSmall)}
            if(favorite)Icon(Icons.Filled.Star,null,tint=MediaAccent,modifier=Modifier.align(Alignment.TopEnd).padding(6.dp).size(19.dp))
            
        }
        Text(item.title,modifier=Modifier.fillMaxWidth().padding(horizontal=3.dp,vertical=5.dp),color=Color(0xFFF2F5F9),style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
    }
}


private const val NO_FONGMI_TV="没检测到影视TV（FongMi TV）。先装好影视TV，再点这里就能直接用它的全部播放源看。"

/** Opens an installed FongMi/TV (影视TV) app; returns false when no such package is visible. */
private fun openFongMiTv(context:Context):Boolean{
    for(pkg in listOf("com.fongmi.android.tv","com.fongmi.android.tv.debug")){
        val intent=context.packageManager.getLaunchIntentForPackage(pkg)?:continue
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if(runCatching{context.startActivity(intent)}.isSuccess)return true
    }
    return false
}
