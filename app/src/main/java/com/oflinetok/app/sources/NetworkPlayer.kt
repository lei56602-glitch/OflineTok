package com.oflinetok.app.sources

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.LayoutInflater
import com.oflinetok.app.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import com.oflinetok.app.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class NetworkItem(val sourceId:String,val item:SourceMedia,val epg:String="",val fallbackCover:String="",val state:SourceImportState=SourceImportState.Ready,val notice:String="",val sourceName:String=""){
    val key get()=sourceId+":"+item.id
}
internal data class NetworkPlayRequest(val items:List<NetworkItem>,val start:Int=0,val episodes:Boolean=false,val alternatives:List<NetworkItem> = emptyList())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkPlayer(request:NetworkPlayRequest,onBack:()->Unit,onFavorite:(NetworkItem)->Unit,isFavorite:(NetworkItem)->Boolean,onAlternative:(NetworkItem)->Unit={},alternativesLoading:Boolean=false){
    if(request.items.getOrNull(request.start)?.item?.kind==SourceKind.Live){
        LiveTelevisionPlayer(request,onBack,onFavorite,isFavorite);return
    }
    if(request.episodes){
        VodDetailPlayer(request,onBack,onFavorite,isFavorite,onAlternative,alternativesLoading);return
    }
    val context=LocalContext.current
    val history=remember{context.getSharedPreferences("network_history",Context.MODE_PRIVATE)}
    val scope=rememberCoroutineScope()
    val initialEpisode=remember(request){
        val first=request.items.getOrNull(request.start)
        if(request.episodes&&first!=null)history.getInt(first.key+":episode",0).coerceIn(0,(first.item.episodes.size-1).coerceAtLeast(0))else 0
    }
    val episodeMode=request.episodes
    val episodeCount=request.items.firstOrNull()?.item?.episodes?.size?:0
    val count=if(episodeMode)episodeCount else request.items.size
    val pager=rememberPagerState(initialPage=if(episodeMode)initialEpisode else request.start.coerceIn(0,(count-1).coerceAtLeast(0))){count}
    val current=request.items.getOrNull(if(episodeMode)0 else pager.settledPage)
    val currentEpisode=current?.item?.episodes?.getOrNull(if(episodeMode)pager.settledPage else 0)
    var line by remember(current?.key,pager.settledPage){mutableIntStateOf(0)}
    var showEpisodes by remember{mutableStateOf(false)}
    var showLines by remember{mutableStateOf(false)}
    var guide by remember{mutableStateOf(false)}
    var programme by remember{mutableStateOf<List<String>?>(null)}
    LaunchedEffect(guide,current?.key){if(guide){programme=null;val row=current;programme=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){runCatching{if(row==null)emptyList()else SourceCatalog.programmeGuide(row.epg,row.item.channelId,row.item.title)}.getOrDefault(emptyList())}}}
    val landscape=LocalConfiguration.current.orientation==Configuration.ORIENTATION_LANDSCAPE
    var forcedLandscape by remember{mutableStateOf(false)}
    var controlsVisible by remember{mutableStateOf(false)}
    var interaction by remember{mutableIntStateOf(0)}
    var holdControls by remember{mutableStateOf(false)}
    val activity=remember(context){generateSequence(context){(it as? ContextWrapper)?.baseContext?.takeUnless{c->c===it}}.filterIsInstance<Activity>().firstOrNull()}
    val previousOrientation=remember(activity){activity?.requestedOrientation?:ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
    fun rotate(enabled:Boolean){
        activity?.requestedOrientation=if(enabled)ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else previousOrientation
        forcedLandscape=enabled
        interaction++
    }
    DisposableEffect(activity){onDispose{activity?.requestedOrientation=previousOrientation}}
    LaunchedEffect(controlsVisible,interaction,holdControls,showEpisodes,showLines,guide){
        if(controlsVisible&&!holdControls&&!showEpisodes&&!showLines&&!guide){delay(3500);controlsVisible=false}
    }
    LaunchedEffect(pager.settledPage){controlsVisible=false;holdControls=false}
    fun back(){
        when{showEpisodes->showEpisodes=false; forcedLandscape->rotate(false);else->onBack()}
    }
    BackHandler{back()}
    LaunchedEffect(current?.key,pager.settledPage){
        if(episodeMode&&current!=null)history.edit().putInt(current.key+":episode",pager.settledPage).apply()
    }
    Box(Modifier.fillMaxSize().background(Color.Black)){
        if(count>0)VerticalPager(state=pager,key={index->if(episodeMode)index.toString()else request.items[index].key},modifier=Modifier.fillMaxSize()){
            val row=request.items.getOrNull(if(episodeMode)0 else it)
            val ep=row?.item?.episodes?.getOrNull(if(episodeMode)it else 0)
            if(row!=null&&ep!=null){
                if(it==pager.settledPage){
                    val selected=ep.lines.getOrNull(line)?:ep.lines.firstOrNull()
                    if(selected!=null)key(row.key,it,selected.url){
                        NetworkVideo(row,ep,selected,history,Modifier.fillMaxSize(),onEnd={
                            if(episodeMode&&pager.settledPage<count-1)scope.launch{pager.animateScrollToPage(pager.settledPage+1)}
                        },onRetryLine={
                            if(line+1<ep.lines.size)line++ else showLines=true
                        },onToggleLandscape={rotate(!forcedLandscape)},landscape=forcedLandscape,
                        controlsVisible=controlsVisible,onToggleControls={controlsVisible=!controlsVisible;interaction++},
                        onInteraction={interaction++},onHoldControls={holdControls=it;interaction++})
                    }
                }else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                    SourceCover(row.item,row.fallbackCover,Modifier.fillMaxSize(),isPreview=true,sourceId=row.sourceId)
                }
            }
        }
        AnimatedVisibility(visible=controlsVisible,modifier=Modifier.align(Alignment.TopCenter),enter=fadeIn(),exit=fadeOut()){
        Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.7f),Color.Transparent))).statusBarsPadding().padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(onClick={back()}){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",tint=Color.White)}
            Column(Modifier.weight(1f).padding(6.dp)){
                Text(current?.item?.title.orEmpty(),color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleMedium)
                if(episodeMode)Text(currentEpisode?.title.orEmpty(),color=Color(0xFFCDD7DF),style=MaterialTheme.typography.labelSmall)
                if(current?.item?.kind==SourceKind.Live)Text("直播",color=MediaMuted,style=MaterialTheme.typography.labelSmall)
            }
            current?.let{row->IconButton(onClick={interaction++;onFavorite(row)}){Icon(if(isFavorite(row))Icons.Filled.Star else Icons.Filled.StarBorder,"收藏",tint=if(isFavorite(row))MediaAccent else Color.White)}}
            if((currentEpisode?.lines?.size?:0)>1)IconButton(onClick={showLines=true}){Icon(Icons.Filled.AltRoute,"切换线路",tint=Color.White)}
            if(current?.item?.kind==SourceKind.Live&&!current.epg.isBlank())IconButton(onClick={guide=true}){Icon(Icons.Filled.DateRange,"节目单",tint=Color.White)}
            if(episodeMode)IconButton(onClick={showEpisodes=true}){Icon(Icons.Filled.List,"选集",tint=Color.White)}
        }
        }
        if(showEpisodes&&landscape){
            Surface(Modifier.align(Alignment.CenterEnd).fillMaxHeight().widthIn(max=360.dp).width(320.dp),
                color=MediaSurface.copy(alpha=.97f),shape=RoundedCornerShape(topStart=24.dp,bottomStart=24.dp)){
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()){
                    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                        Text("选集 · 全 $count 集",modifier=Modifier.weight(1f),color=Color.White,style=MaterialTheme.typography.titleMedium)
                        IconButton(onClick={showEpisodes=false}){Icon(Icons.Filled.Close,"关闭",tint=Color.White)}
                    }
                    EpisodeSelector(count,pager.settledPage,Modifier.weight(1f),onSelect={index->showEpisodes=false;scope.launch{pager.scrollToPage(index)}})
                }
            }
        }
    }
    if(guide)AlertDialog(onDismissRequest={guide=false},title={Text("电视节目单")},text={
        val list=programme
        if(list==null)CircularProgressIndicator()
        else if(list.isEmpty())Text("暂无匹配的节目数据")
        else androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=360.dp)){
            items(list.size){index->Text(list[index],modifier=Modifier.padding(vertical=8.dp))}
        }
    },confirmButton={TextButton(onClick={guide=false}){Text("关闭")}})
    if(showEpisodes&&!landscape){
        val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
        ModalBottomSheet(onDismissRequest={showEpisodes=false},sheetState=sheet,containerColor=MediaSurface){
            Text("选集 · 全 $count 集",color=Color.White,style=MaterialTheme.typography.titleLarge,modifier=Modifier.padding(horizontal=20.dp))
            EpisodeSelector(count,pager.settledPage,Modifier.heightIn(max=360.dp),onSelect={index->showEpisodes=false;scope.launch{pager.scrollToPage(index)}})
            Spacer(Modifier.navigationBarsPadding().height(8.dp))
        }
    }
    if(showLines)AlertDialog(onDismissRequest={showLines=false},title={Text("播放线路")},text={Column{
        currentEpisode?.lines?.forEachIndexed{i,l->TextButton(onClick={line=i;showLines=false}){Text((if(i==line)"✓ "else"")+l.name)}}
    }},confirmButton={TextButton(onClick={showLines=false}){Text("关闭")}})
}

@Composable
private fun EpisodeSelector(count:Int,selectedPage:Int,modifier:Modifier=Modifier,onSelect:(Int)->Unit){
    var group by remember(selectedPage){mutableIntStateOf(selectedPage/20)}
    Column(modifier.fillMaxWidth()){
        androidx.compose.foundation.lazy.LazyRow(contentPadding=PaddingValues(12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            items((count+19)/20){n->
                FilterChip(selected=group==n,onClick={group=n},label={Text("${n*20+1}–${minOf(n*20+20,count)}集")})
            }
        }
        LazyVerticalGrid(columns=GridCells.Adaptive(54.dp),modifier=Modifier.fillMaxWidth().weight(1f),contentPadding=PaddingValues(12.dp),
            horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            items((group*20 until minOf(group*20+20,count)).toList()){index->
                val selected=index==selectedPage
                FilledTonalButton(onClick={onSelect(index)},contentPadding=PaddingValues(4.dp),
                    colors=ButtonDefaults.filledTonalButtonColors(containerColor=if(selected)MediaAccent else MediaBackground,contentColor=if(selected)Color(0xFF10232B)else Color.White)){
                    Text((index+1).toString())
                }
            }
        }
    }
}

@Composable
internal fun NetworkVideo(row:NetworkItem,episode:SourceEpisode,line:SourceLine,history:android.content.SharedPreferences,modifier:Modifier,
    onEnd:()->Unit,onRetryLine:()->Unit,onToggleLandscape:()->Unit,landscape:Boolean,
    controlsVisible:Boolean,onToggleControls:()->Unit,onInteraction:()->Unit,onHoldControls:(Boolean)->Unit,embedded:Boolean=false,
    onPlaybackFailure:()->Unit={}){
    val context=LocalContext.current
    val access by produceState<SourceAccess?>(null,row.sourceId){value=withContext(Dispatchers.IO){SourceAccessStore(context).get(row.sourceId)}}
    val sourceAccess=access
    val source by produceState<MediaSource?>(null,row.sourceId){value=withContext(Dispatchers.IO){runCatching{SourceCatalog.restore(context).firstOrNull{it.id==row.sourceId}}.getOrNull()}}
    if(sourceAccess==null){Box(modifier,contentAlignment=Alignment.Center){CircularProgressIndicator(color=MediaAccent)};return}
    val resolved by key(line.url,sourceAccess,source){produceState<Result<ResolvedStream>?>(null,line.url,sourceAccess,source){
        value=withContext(Dispatchers.IO){runCatching{SourcePlayResolver.resolve(context,source,line,sourceAccess)}}
    }}
    val result=resolved
    if(result==null){Box(modifier,contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally){CircularProgressIndicator(color=MediaAccent);Spacer(Modifier.height(8.dp));Text("正在解析播放地址…",color=Color(0xFFCDD7DF),style=MaterialTheme.typography.labelMedium)}};return}
    val stream=result.getOrNull()
    if(stream==null){Box(modifier.background(Color.Black),contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("无法播放",color=Color.White)
        Text(result.exceptionOrNull()?.message?:"解析播放地址失败",color=Color(0xFFCDD7DF),style=MaterialTheme.typography.labelMedium,textAlign=TextAlign.Center,modifier=Modifier.padding(horizontal=24.dp))
        Row(verticalAlignment=Alignment.CenterVertically){
            Button(onClick=onRetryLine){Text("切换线路")}
            if(SourceCatalog.allowed(line.url))TextButton(onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(line.url)))}.onFailure{}}){Text("浏览器打开")}
        }
    }};return}
    val playUrl=stream.url
    val playerHeaders=TvBoxPlay.mergeHeaders(sourceAccess.headers(playUrl),stream.headers)
    val live=row.item.kind==SourceKind.Live
    val resumeKey=row.key+":"+episode.title
    val playbackChoice=rememberNetworkPlaybackChoice(row.sourceId,"network:"+row.key+":"+episode.title)
    val profile=playbackChoice.profile
    val requestedMode=profile.decode
    var autoFallback by remember(line.url,profile.engine,requestedMode){mutableStateOf(false)}
    val u=Uri.parse(playUrl)
    val smb=u.scheme=="smb"
    val needsScopedEngine=smb||line.url.startsWith("xtream-item://")
    val autoCompat=u.scheme in setOf("rtsp","rtsps","rtmp","rtmps","udp","rtp","srt")||u.lastPathSegment.orEmpty().substringAfterLast('.').lowercase() in COMPAT_FIRST
    val compat=if(needsScopedEngine)false else if(u.scheme in setOf("rtmp","rtmps","udp","rtp","srt"))true else profile.usesVlc(autoCompat,autoFallback)
    var playing by remember(line.url){mutableStateOf(true)}
    var failed by remember(line.url,compat,requestedMode,profile.engine,profile.render){mutableStateOf(false)}
    var failureCode by remember(line.url,compat,requestedMode,profile.engine,profile.render){mutableStateOf("")}
    var ready by remember(line.url,compat,requestedMode,profile.engine,profile.render){mutableStateOf(false)}
    val toggleControls by rememberUpdatedState(onToggleControls)
    val interactionCallback by rememberUpdatedState(onInteraction)
    val holdCallback by rememberUpdatedState(onHoldControls)
    val failureCallback by rememberUpdatedState(onPlaybackFailure)
    // FongMi-style bounded failover is owned by the parent episode, never by the decoder.
    LaunchedEffect(failed,playUrl,live){if(failed&&!live)failureCallback()}
    var speed by remember{mutableFloatStateOf(1f)}
    var aspect by remember{mutableStateOf("原始比例")}
    var settings by remember{mutableStateOf(false)}
    var decodeDialog by remember{mutableStateOf(false)}
    LaunchedEffect(settings,decodeDialog){holdCallback(settings||decodeDialog)}
    DisposableEffect(Unit){onDispose{holdCallback(false)}}
    var position by remember(line.url){mutableLongStateOf(if(live)0L else history.getLong(resumeKey,0L))}
    var duration by remember(line.url){mutableLongStateOf(0L)}
    var restartAt by remember(line.url){mutableLongStateOf(position)}
    val resume=if(live)0L else maxOf(restartAt,position).coerceAtLeast(0)
    val endCallback by rememberUpdatedState(onEnd)
    val exo=remember(playUrl,stream.headers,compat,requestedMode,profile.engine,profile.render){if(!compat){
        val client=SourceHttp.client(sourceAccess,followRedirects=!line.url.startsWith("xtream-item://"),extraHeaders=stream.headers,extraOrigin=SourceAddress.origin(playUrl))
        val dataFactory:DataSource.Factory=if(smb)DataSource.Factory{SmbMediaDataSource(sourceAccess)}else DefaultDataSource.Factory(context,OkHttpDataSource.Factory(client))
        ExoPlayer.Builder(context,networkRenderers(context,requestedMode)).setMediaSourceFactory(DefaultMediaSourceFactory(dataFactory)).build().apply{
        val u=Uri.parse(playUrl)
        val item=MediaItem.Builder().setUri(u)
        val path=u.path.orEmpty().lowercase()
        if(path.endsWith(".m3u8"))item.setMimeType(MimeTypes.APPLICATION_M3U8)
        if(path.endsWith(".mpd"))item.setMimeType(MimeTypes.APPLICATION_MPD)
        setMediaItem(item.build(),resume);prepare();playWhenReady=playing
    }}else null}
    val vlc=remember(playUrl,playerHeaders,compat,requestedMode,profile.engine,profile.render){if(compat)runCatching{
        VlcPlayback(context,Uri.parse(playUrl),loop=false,decodeMode=if(requestedMode==DecodeMode.Hardware)DecodeMode.Hardware else DecodeMode.Software,headers=playerHeaders)
            .apply{resumeFrom(resume)}
    }.getOrNull()else null}
    val timeline=remember(exo,vlc){vlc?:exo?.let{ExoTimeline(it)}}
    fun rememberPosition(){
        restartAt=if(live)0L else (timeline?.currentPosition?:position).coerceAtLeast(0L)
        position=restartAt
    }
    DisposableEffect(exo,vlc){
        val listener=object:Player.Listener{
            override fun onPlaybackStateChanged(state:Int){
                ready=state==Player.STATE_READY
                if(state==Player.STATE_ENDED&&!live){history.edit().remove(resumeKey).apply();endCallback()}
            }
            override fun onPlayerError(error:PlaybackException){
                if(!needsScopedEngine&&profile.engine==NetworkEngine.Auto&&requestedMode==DecodeMode.Auto&&!compat){rememberPosition();autoFallback=true}else{failureCode=error.errorCodeName;failed=true}
            }
        }
        exo?.addListener(listener)
        vlc?.observe(onReady={ready=true},onFailure={failed=true},onAspect={},onEnded={if(!live){history.edit().remove(resumeKey).apply();endCallback()}})
        if(compat&&vlc==null)failed=true
        onDispose{
            if(!live&&duration>0&&position>0&&duration-position>1500)history.edit().putLong(resumeKey,position).apply()
            exo?.removeListener(listener);exo?.release();vlc?.release()
        }
    }
    AutoDecodeWatchdog(exo,!needsScopedEngine&&profile.engine==NetworkEngine.Auto&&requestedMode==DecodeMode.Auto&&!compat&&playing&&ready,line.url){rememberPosition();autoFallback=true}
    // A stalled first frame should eventually surface a recoverable line failure.
    LaunchedEffect(playUrl,ready,failed,playing,live){
        if(!live&&playing&&!ready&&!failed){
            delay(35000)
            if(!ready&&!failed){failureCode="STARTUP_TIMEOUT";failed=true}
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){playing=false}
    LaunchedEffect(playing,exo,vlc){exo?.playWhenReady=playing;vlc?.setPlaying(playing)}
    LaunchedEffect(speed,aspect,exo,vlc){if(!live){exo?.setPlaybackSpeed(speed);vlc?.setPlaybackRate(speed)};vlc?.setDisplayMode(aspect)}
    LaunchedEffect(timeline){
        while(timeline!=null){
            val p=timeline.currentPosition.coerceAtLeast(0)
            if(ready||p>0){position=p;restartAt=p}
            duration=timeline.duration.coerceAtLeast(0);delay(250)
        }
    }
    Box(modifier.background(Color.Black),contentAlignment=Alignment.Center){
        if(exo!=null)key(exo,profile.render){AndroidView(factory={ctx->
            val view=if(profile.render==NetworkRender.Texture)LayoutInflater.from(ctx).inflate(R.layout.network_texture_player,null,false) as PlayerView else PlayerView(ctx)
            view.apply{useController=false;isClickable=false;player=exo}
        },update={it.player=exo;it.resizeMode=when(aspect){"铺满"->AspectRatioFrameLayout.RESIZE_MODE_FILL;"裁剪填充"->AspectRatioFrameLayout.RESIZE_MODE_ZOOM;else->AspectRatioFrameLayout.RESIZE_MODE_FIT}},onRelease={it.player=null},modifier=Modifier.fillMaxSize())}
        if(vlc!=null)VlcSurface(vlc,Modifier.fillMaxSize(),textureView=profile.render==NetworkRender.Texture)
        Box(Modifier.fillMaxSize().pointerInput(line.url){detectTapGestures(onTap={toggleControls()},onDoubleTap={playing=!playing;interactionCallback()})}
            .pointerInput(timeline,live){
                if(live||timeline==null)return@pointerInput
                var start=0L;var delta=0f
                detectHorizontalDragGestures(onDragStart={start=timeline.currentPosition;delta=0f},onHorizontalDrag={change,amount->change.consume();delta+=amount;position=(start+delta/size.width*120000).toLong().coerceIn(0L,duration.coerceAtLeast(0L))},onDragEnd={timeline.seekTo(position)})
            })
        if(!ready&&!failed)CircularProgressIndicator(color=MediaAccent)
        if(!playing&&!failed&&controlsVisible)IconButton(onClick={playing=true}){Icon(Icons.Filled.PlayArrow,"播放",tint=Color.White,modifier=Modifier.size(48.dp))}
        if(failed)Column(horizontalAlignment=Alignment.CenterHorizontally){
            Text("当前解码方式或线路无法播放",color=Color.White)
            if(failureCode.isNotBlank())Text("故障类型："+failureCode,color=Color(0xFFCDD7DF),style=MaterialTheme.typography.labelMedium)
            TextButton(onClick={decodeDialog=true}){Text("更多 · 播放设置")}
            Button(onClick=onRetryLine){Text("切换线路")}
        }
        AnimatedVisibility(visible=controlsVisible&&!failed,modifier=Modifier.align(Alignment.BottomCenter),enter=fadeIn(),exit=fadeOut()){
            Column(Modifier.fillMaxWidth().then(if(embedded)Modifier.background(Color.Black)else Modifier.background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.78f)))).navigationBarsPadding()).padding(horizontal=if(embedded)8.dp else 12.dp,vertical=2.dp)){
                if(!live&&duration>0)MediaSeekControl(position,duration,{target->position=target;timeline?.seekTo(target);interactionCallback()},onScrubbingChanged={holdCallback(it)})
                Row(verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick={playing=!playing;interactionCallback()},modifier=Modifier.size(if(embedded)38.dp else 48.dp)){Icon(if(playing)Icons.Filled.Pause else Icons.Filled.PlayArrow,"播放暂停",tint=Color.White)}
                    Spacer(Modifier.weight(1f))
                    Box{
                        IconButton(onClick={settings=true;interactionCallback()},modifier=Modifier.size(if(embedded)38.dp else 48.dp)){Icon(Icons.Filled.MoreVert,"更多",tint=Color.White)}
                        DropdownMenu(expanded=settings,onDismissRequest={settings=false}){
                            DropdownMenuItem(text={Text("播放设置 · "+profile.engine.label)},onClick={settings=false;decodeDialog=true})
                            if(!live)listOf(.5f,1f,1.5f,2f,3f).forEach{v->DropdownMenuItem(text={Text("$v 倍速")},onClick={speed=v;settings=false})}
                            listOf("原始比例","铺满","裁剪填充").forEach{v->DropdownMenuItem(text={Text(v)},onClick={aspect=v;settings=false})}
                        }
                    }
                    IconButton(onClick=onToggleLandscape,modifier=Modifier.size(if(embedded)38.dp else 48.dp)){Icon(if(landscape)Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,"全屏切换",tint=Color.White)}
                }
            }
        }
    }
    if(decodeDialog)NetworkPlaybackDialog(playbackChoice,actualEngine=if(compat)"VLC"else"ExoPlayer",onBeforeChange={rememberPosition()},onDismiss={decodeDialog=false})
}
