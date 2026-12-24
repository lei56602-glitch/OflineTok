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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oflinetok.app.ui.*
import com.oflinetok.app.vault.VaultStore
import com.oflinetok.app.vault.VaultBiometrics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SourceDraft(val original:MediaSource?=null,val name:String="",val url:String="",val kind:SourceKind?=null,val file:Uri?=null,val fileFormat:SourceFormat.Type=SourceFormat.Type.UNKNOWN)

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
        play=null;details=null;draft=null;remove=null;manage=false;filters=false;message=null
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
            val ok=withContext(Dispatchers.IO){runCatching{SourceCatalog.save(context,next);removed.forEach{accessStore.remove(it)}}}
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
    fun submit(d:SourceDraft,prepared:PreparedSource?=null,newAccess:SourceAccess?=null){
        if(busy)return
        busy=true;draft=null
        val snapshot=sources
        val hiddenSnapshot=hiddenIds
        scope.launch{
            val result=withContext(Dispatchers.IO){
                runCatching{
                    val existing=d.original
                    val id=existing?.id?:java.util.UUID.randomUUID().toString()
                    val access=newAccess?:existing?.let{accessStore.get(it.id)}?:SourceAccess()
                    val imported=when{
                        prepared!=null->prepared.complete()
                        existing!=null&&existing.url.isBlank()&&d.url.isBlank()->listOf(existing.copy(name=d.name.ifBlank{existing.name}))
                        else->SourceCatalog.loadSources(d.name,d.url.trim(),d.kind,id,access)
                    }
                    require(imported.isNotEmpty()){"没有可以保存的播放源"}
                    val importedIds=imported.map{it.id}.toSet()
                    val replaceOrigin=d.original==null&&d.url.isNotBlank()
                    val next=snapshot.filterNot{it.id==id||it.id in importedIds||(replaceOrigin&&it.id !in hiddenSnapshot&&it.origin==d.url.trim())}+imported
                    imported.forEach{source->
                        if(newAccess!=null||access.hasConfiguration)accessStore.save(source.id,access)
                    }
                    SourceCatalog.save(context,next)
                    (snapshot.map{it.id}.toSet()-next.map{it.id}.toSet()).forEach{accessStore.remove(it)}
                    next to imported
                }
            }
            busy=false
            result.onSuccess{(next,imported)->
                saveHidden(SourceVisibility.afterImport(hiddenIds,d.original?.id,imported.map{it.id}.toSet()).intersect(next.map{it.id}.toSet()))
                if(d.original==null&&revealHidden)lockHidden()
                sources=next;remoteRows=emptyMap();pageError=null
                val importedKinds=imported.filter{SourceVisibility.belongs(it.id,hiddenIds,revealHidden)}.flatMap{source->source.items.map{it.kind}.ifEmpty{listOfNotNull(source.kind)}}.distinct()
                val first=listOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video,SourceKind.Live,SourceKind.Library,SourceKind.Web,SourceKind.Plugin).firstOrNull{it in importedKinds}
                if(first!=null){mode=first;selectedProject=SourceProject.of(first);browseEpoch++}
                if(mode!=null&&!revealHidden)prefs.edit().putString("kind",mode?.name).apply()
                group="";sourceFilter=null;search=""
                if(importedKinds.isNotEmpty()){
                    val summary=imported.groupBy{it.state}
                    val ready=summary[SourceImportState.Ready].orEmpty().size
                    val pending=summary[SourceImportState.Unsupported].orEmpty().size
                    val failed=summary[SourceImportState.Failed].orEmpty().size
                    message=buildString{
                        append("已保存 ${imported.size} 个播放源，其中 ${ready} 个可用目录")
                        if(pending>0)append("，${pending} 个待适配")
                        if(failed>0)append("，${failed} 个接口不可用")
                        append("。\n已按类型分流；实际媒体播放以接口返回为准。")
                    }
                }
            }.onFailure{
                if(d.original==null||SourceVisibility.belongs(d.original.id,hiddenIds,revealHidden)){message=SourceImportErrors.message(it);draft=d}
            }
        }
    }
    val availableKinds=remember(visibleSources){SourceKind.entries.filter{k->visibleSources.any{s->SourceProject.hasKind(s,k)}}}
    val project=selectedProject?:SourceProject.of(mode?.takeIf{it in availableKinds}?:SourceProject.OnDemand.kinds.firstOrNull{it in availableKinds}?:availableKinds.firstOrNull()?:SourceKind.Film)
    val kinds=project.kinds
    val currentKind=mode?.takeIf{it in kinds}?:availableKinds.firstOrNull{it in kinds}?:kinds.first()
    val activeSources=remember(visibleSources,currentKind,sourceFilter){visibleSources.filter{s->(sourceFilter==null||sourceFilter==s.id)&&SourceProject.hasKind(s,currentKind)}}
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
        activeSources.flatMap{s->(remoteRows[s.id]?.items?:s.items).filter{it.kind==currentKind}.map{
            NetworkItem(s.id,it,s.epg,liveCoverFallbacks[s.id]?.get(it.id).orEmpty(),s.state,s.notice)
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
        categoryItems.filter{(group.isBlank()||it.item.category==group)&&it.item.title.contains(search.trim(),true)&&(!favoritesOnly||it.key in favorites)}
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
                activeSources.filter{it.cms}.mapNotNull{s->
                    runCatching{SourceCatalog.page(s,1,group,search.trim(),accessStore.get(s.id))}.getOrNull()?.let{s.id to it}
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
                activeSources.filter{it.cms}.mapNotNull{s->
                    val current=snapshot[s.id]?:s
                    if(current.page>=current.pageCount)null else {
                        val next=SourceCatalog.page(s,current.page+1,group,search.trim(),accessStore.get(s.id))
                        s.id to next.copy(items=(current.items+next.items).distinctBy{it.id})
                    }
                }.toMap()
            }
            remoteRows=snapshot+result
        }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){pageError=e.localizedMessage?:"下一页加载失败"}finally{pageBusy=false}
    }
    val hasNext=activeSources.any{s->s.cms&&(remoteRows[s.id]?:s).let{it.page<it.pageCount}}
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
                val resolved=withContext(Dispatchers.IO){runCatching{SourceCatalog.detail(source,item.item,accessStore.get(source.id))}}
                busy=false
                if(requestEpoch==browseEpoch&&SourceVisibility.belongs(item.sourceId,hiddenIds,revealHidden)){
                    resolved.onSuccess{if(item.item.kind==SourceKind.Video)play=NetworkPlayRequest(listOf(item.copy(item=it)))else details=item.copy(item=it)}.onFailure{message=SourceImportErrors.message(it)}
                }
            }
        }else{
            val playable=shown.filter{it.item.episodes.isNotEmpty()}
            val index=playable.indexOfFirst{it.key==item.key}
            if(index>=0)play=NetworkPlayRequest(playable,index)else message="没有可播放地址"
        }
    }
    if(play!=null){
        NetworkPlayer(play!!,onBack={play=null},onFavorite=::favorite,isFavorite={it.key in favorites});return
    }
    Column(Modifier.fillMaxSize().background(MediaBackground).statusBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
            Text("播放源",color=Color.White,fontSize=28.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
            TextButton(onClick={manage=true},enabled=loaded){Icon(Icons.Filled.Settings,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("管理",color=MediaAccent)}
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            MediaSearch(search,{search=it},Modifier.weight(1f),when(project){SourceProject.OnDemand->"搜索影视、短剧或视频";SourceProject.Live->"搜索频道";SourceProject.Other->"搜索其他来源"})
            MediaRoundAction(Icons.Filled.Star,"收藏",{favoritesOnly=!favoritesOnly},active=favoritesOnly)
        }
        TabRow(selectedTabIndex=if(revealHidden)1 else 0,containerColor=MediaBackground,contentColor=MediaAccent){
            Tab(selected=!revealHidden,onClick={if(revealHidden)lockHidden()else cancelPrivateAuth()},text={Text("公开影院")})
            Tab(selected=revealHidden,onClick=::toggleHidden,enabled=loaded,text={
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    Text("私人影院");Icon(Icons.Filled.Lock,"私人影院",modifier=Modifier.size(14.dp))
                }
            })
        }
        if(loaded){
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=9.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                SourceProjectEntry("影视点播",Icons.Filled.Movie,project==SourceProject.OnDemand,Modifier.weight(1f)){switchProject(SourceProject.OnDemand)}
                SourceProjectEntry("电视直播",Icons.Filled.LiveTv,project==SourceProject.Live,Modifier.weight(1f)){switchProject(SourceProject.Live)}
            }
            if(availableKinds.any{it in SourceProject.Other.kinds}){
                Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.End){
                    TextButton(onClick={switchProject(SourceProject.Other)}){Icon(Icons.Filled.Extension,null,modifier=Modifier.size(17.dp));Spacer(Modifier.width(5.dp));Text("其他来源",color=if(project==SourceProject.Other)MediaAccent else MediaMuted)}
                }
            }
        }
        if(!loaded){
            Box(Modifier.fillMaxWidth().height(120.dp),contentAlignment=Alignment.Center){CircularProgressIndicator(color=MediaAccent)}
        }else if(visibleSources.isEmpty()&&!revealHidden){
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Spacer(Modifier.height(20.dp))
                SourceImportEntry(Modifier.fillMaxWidth(),busy,{draft=SourceDraft()},{picker.launch(arrayOf("*/*"))})
            }
        }
        if(busy||pageBusy)LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=14.dp),color=MediaAccent)
        if(visibleSources.isEmpty()){
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                if(loaded)Column(horizontalAlignment=Alignment.CenterHorizontally){Icon(Icons.Filled.LiveTv,null,tint=MediaMuted,modifier=Modifier.size(54.dp));Spacer(Modifier.height(8.dp));Text("暂无播放源",color=MediaMuted)}
            }
        }else{
            if(project!=SourceProject.Live){
                LazyRow(contentPadding=PaddingValues(horizontal=12.dp,vertical=3.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    items(kinds){k->SourcePill(if(k==SourceKind.Film)"影视"else k.label,currentKind==k){switchKind(k)}}
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
                LazyRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(6.dp),contentPadding=PaddingValues(vertical=5.dp)){
                    item{SourcePill("全部",group.isBlank()){group=""}}
                    items(groups){g->SourcePill(g,group==g){group=g}}
                }
                Box{
                    MediaRoundAction(Icons.Filled.FilterList,"筛选来源",{filters=true},active=sourceFilter!=null)
                    DropdownMenu(expanded=filters,onDismissRequest={filters=false}){
                        DropdownMenuItem(text={Text("全部来源")},onClick={sourceFilter=null;filters=false;group=""})
                        visibleSources.filter{s->SourceProject.hasKind(s,currentKind)}.forEach{s->DropdownMenuItem(text={Text(s.name)},onClick={sourceFilter=s.id;filters=false;group=""})}
                    }
                }
            }
            if(shown.isEmpty()&&!hasNext)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text(if(pageBusy)"正在加载"else if(activeSources.isEmpty())when(project){SourceProject.Live->"暂无直播源";SourceProject.OnDemand->"暂无${currentKind.label}源";SourceProject.Other->"暂无其他来源"}else"没有匹配内容",color=MediaMuted)}
            else key(revealHidden,project,currentKind,group,search,sourceFilter){
                val scrollKey="grid:"+revealHidden+":"+currentKind.name
                val state=rememberLazyGridState(initialFirstVisibleItemIndex=prefs.getInt(scrollKey,0).coerceIn(0,shown.lastIndex.coerceAtLeast(0)))
                DisposableEffect(state,scrollKey){onDispose{prefs.edit().putInt(scrollKey,state.firstVisibleItemIndex).apply()}}
                LazyVerticalGrid(columns=GridCells.Adaptive(if(currentKind==SourceKind.Live)112.dp else if(currentKind==SourceKind.Plugin||currentKind==SourceKind.Web)145.dp else 104.dp),state=state,modifier=Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(10.dp),
                    horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    items(shown,key={it.key}){item->SourceCard(item,item.key in favorites){open(item)}}
                    if(hasNext||pageError!=null)item(span={GridItemSpan(maxLineSpan)}){
                        TextButton(onClick={if(!pageBusy)pagingRequest++},enabled=!pageBusy,modifier=Modifier.fillMaxWidth()){
                            Text(if(pageBusy)"正在加载"else if(pageError!=null)"加载失败，重试"else"加载更多")
                        }
                    }
                }
                LaunchedEffect(state,shown){
                    snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                        .distinctUntilChanged().collectLatest { last ->
                            val upcoming=shown.drop((last+1).coerceAtLeast(0)).take(18)
                            CoverPrefetcher.prefetch(context,upcoming.map{it.item.cover.ifBlank{it.fallbackCover}})
                        }
                }
                LaunchedEffect(state,shown.size,hasNext,pageBusy,pageError){
                    if(hasNext&&!pageBusy&&pageError==null&&shown.isNotEmpty()){
                        snapshotFlow{state.layoutInfo.visibleItemsInfo.lastOrNull()?.index?:-1}.distinctUntilChanged().collectLatest{last->
                            if(last>=shown.size-4){pagingRequest++}
                        }
                    }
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
        val renameOnly=d.original!=null&&d.original.url.isBlank()&&d.file==null
        LaunchedEffect(d){
            if(d.original!=null){
                val saved=withContext(Dispatchers.IO){accessStore.get(d.original.id)}
                authorization=saved.authorization;cookie=saved.cookie;key=saved.key;iv=saved.iv;algorithm=saved.algorithm
                protocol=saved.protocol;token=saved.token;username=saved.username;secret=saved.password;allowLanHttp=saved.allowLanHttp
                advanced=saved.hasConfiguration;accessLoaded=true
            }
        }
        val rawAccess=SourceAccess(SourceAccess.originOf(url.trim()),authorization.trim(),cookie.trim(),key=key.trim(),algorithm=algorithm.trim(),iv=iv.trim(),protocol=protocol,token=token.trim(),username=username.trim(),password=secret,allowLanHttp=allowLanHttp)
        val access=runCatching{rawAccess.configured(url.trim(),protocol)}.getOrDefault(rawAccess)
        val requiresConnect=access.protocol.isNotBlank()&&access.hasSecrets&&access!=approvedAccess
        LaunchedEffect(d,url,name,access,accessLoaded,retry,requiresConnect){
            prepared=null;probeError=null;showError=false;checking=false
            if(!accessLoaded||renameOnly||requiresConnect||d.file==null&&url.isBlank())return@LaunchedEffect
            delay(550)
            checking=true
            try{
                val result=withContext(Dispatchers.IO){
                    val id=d.original?.id?:java.util.UUID.randomUUID().toString()
                    if(d.file!=null)SourceCatalog.prepareFile(context,d.file,name,d.fileFormat,d.kind,id,access)
                    else SourceCatalog.prepareNetwork(name,url.trim(),d.kind,id,access)
                }
                prepared=result
            }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){
                probeError=SourceImportErrors.message(e)
                showError=url.contains("://")||d.file!=null
            }finally{checking=false}
        }
        ModalBottomSheet(onDismissRequest={draft=null},sheetState=sheet,containerColor=MediaSurface){
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(if(d.original!=null)"编辑播放源"else"导入播放源",style=MaterialTheme.typography.titleLarge,color=Color.White)
                if(!renameOnly)OutlinedTextField(
                    value=if(d.file!=null)d.name else url,
                    onValueChange={url=it;prepared=null;probeError=null},
                    readOnly=d.file!=null,singleLine=true,label={Text(if(d.file!=null)"已选择文件"else"粘贴播放源地址")},
                    placeholder={Text("https://…")},modifier=Modifier.fillMaxWidth(),
                    trailingIcon={IconButton(onClick={picker.launch(arrayOf("*/*"))}){Icon(Icons.Filled.FolderOpen,"选择播放源文件",tint=Color(0xFFFFCA55))}},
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
                    Text(if(d.original!=null)"保存"else"确认导入")
                }
            }
        }
        if(showError&&probeError!=null)AlertDialog(onDismissRequest={showError=false},title={Text("无法识别播放源")},text={Text(probeError.orEmpty())},confirmButton={TextButton(onClick={showError=false}){Text("重新输入")}})
    }
    if(manage){
        val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
        ModalBottomSheet(onDismissRequest={manage=false},sheetState=sheet,containerColor=MediaSurface){
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically){
                Text("管理播放源",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f),color=Color.White)
                Text(if(revealHidden)"私人影院"else"公开影院",color=MediaMuted)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                SourceImportEntry(Modifier.fillMaxWidth(),busy,{manage=false;draft=SourceDraft()},{manage=false;picker.launch(arrayOf("*/*"))})
            }
            if(revealHidden)Text("新导入的源默认公开，可在公开影院管理中移入私人影院。",color=MediaMuted,modifier=Modifier.padding(horizontal=20.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=420.dp)){
                items(visibleSources,key={it.id}){s->
                    val hidden=s.id in hiddenIds
                    var actions by remember(s.id){mutableStateOf(false)}
                    ListItem(headlineContent={Text(s.name,maxLines=1,overflow=TextOverflow.Ellipsis)},
                        supportingContent={Text((if(hidden)"私人 · "else"")+s.items.size.toString()+" 项 · "+s.items.map{it.kind.label}.distinct().joinToString("、"))},
                        leadingContent={Icon(if(hidden)Icons.Filled.Lock else Icons.Filled.Dns,null,tint=MediaAccent)},
                        trailingContent={Box{
                            IconButton(enabled=!busy,onClick={actions=true}){Icon(Icons.Filled.MoreVert,"播放源操作")}
                            DropdownMenu(expanded=actions,onDismissRequest={actions=false}){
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
    details?.let{row->
        val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
        ModalBottomSheet(onDismissRequest={details=null},sheetState=sheet,containerColor=MediaSurface){
            Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).navigationBarsPadding().padding(bottom=16.dp)){
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Box(Modifier.width(100.dp).aspectRatio(2f/3f).clip(RoundedCornerShape(12.dp)).background(MediaBackground),contentAlignment=Alignment.Center){
                        SourceCover(row.item,row.fallbackCover,Modifier.fillMaxSize(),sourceId=row.sourceId)
                    }
                    Column(Modifier.weight(1f)){
                        Text(row.item.title,color=Color.White,style=MaterialTheme.typography.titleLarge)
                        Text(row.item.category,color=MediaMuted)
                        Text("全 "+row.item.episodes.size+" 集",color=MediaMuted)
                        IconButton(onClick={favorite(row)}){Icon(if(row.key in favorites)Icons.Filled.Star else Icons.Filled.StarBorder,"收藏",tint=MediaAccent)}
                    }
                }
                if(row.item.description.isNotBlank())Text(android.text.Html.fromHtml(row.item.description,android.text.Html.FROM_HTML_MODE_LEGACY).toString(),modifier=Modifier.padding(vertical=12.dp),color=Color(0xFFCCD2D9),maxLines=5,overflow=TextOverflow.Ellipsis)
                Button(enabled=row.item.episodes.isNotEmpty(),onClick={details=null;play=NetworkPlayRequest(listOf(row),episodes=true)},modifier=Modifier.fillMaxWidth().height(52.dp)){
                    Icon(Icons.Filled.PlayArrow,null);Text("播放 / 继续观看")
                }
            }
        }
    }
    message?.let{AlertDialog(onDismissRequest={message=null},title={Text("播放源")},text={Text(it)},confirmButton={TextButton(onClick={message=null}){Text("确定")}})}
}

@Composable
private fun SourceProjectEntry(title:String,icon:ImageVector,selected:Boolean,modifier:Modifier,onClick:()->Unit){
    val background by animateColorAsState(if(selected)Color(0xFF294651)else MediaSurface,label="sourceProject")
    val tint by animateColorAsState(if(selected)MediaAccent else Color(0xFFD7DCE2),label="sourceProjectTint")
    Column(modifier.height(70.dp).clip(RoundedCornerShape(16.dp)).background(background).clickable(onClick=onClick),
        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
        Icon(icon,null,tint=tint,modifier=Modifier.size(23.dp))
        Spacer(Modifier.height(5.dp))
        Text(title,color=tint,style=MaterialTheme.typography.labelLarge)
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
            if(!live&&item.episodes.size>1)Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Color.Black.copy(alpha=.65f),RoundedCornerShape(6.dp)).padding(5.dp)){Text(item.episodes.size.toString()+"集",color=Color.White,style=MaterialTheme.typography.labelSmall)}
        }
        Text(item.title,modifier=Modifier.padding(horizontal=3.dp,vertical=5.dp),color=Color(0xFFF2F5F9),style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}
