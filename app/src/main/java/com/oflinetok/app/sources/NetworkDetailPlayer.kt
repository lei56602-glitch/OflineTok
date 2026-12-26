package com.oflinetok.app.sources

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oflinetok.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun activityOf(context:Context):Activity?=
    generateSequence(context){(it as? ContextWrapper)?.baseContext?.takeUnless{c->c===it}}.filterIsInstance<Activity>().firstOrNull()

/** User-requested fullscreen and natural device rotation are independent. All orientations
 * use the same player composition; changing dimensions does not restart the stream. */
@Composable
private fun rememberSourceFullscreen(portrait:Boolean=false):Pair<Boolean,(Boolean)->Unit>{
    val context=LocalContext.current
    val activity=remember(context){activityOf(context)}
    val prior=remember(activity){activity?.requestedOrientation?:ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
    var fullscreen by remember{mutableStateOf(portrait)}
    DisposableEffect(activity){
        onDispose{activity?.requestedOrientation=prior}
    }
    val set:(Boolean)->Unit={enabled->
        fullscreen=enabled
        activity?.requestedOrientation=if(enabled)if(portrait)ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else prior
    }
    return fullscreen to set
}

@Composable
private fun PlayerAction(icon:androidx.compose.ui.graphics.vector.ImageVector,label:String,onClick:()->Unit,active:Boolean=false){
    IconButton(onClick=onClick,modifier=Modifier.size(40.dp)){
        Icon(icon,label,tint=if(active)MediaAccent else Color.White,modifier=Modifier.size(23.dp))
    }
}

@Composable
private fun DetailChoice(label:String,selected:Boolean,modifier:Modifier=Modifier,onClick:()->Unit){
    Box(modifier.heightIn(min=42.dp).clip(RoundedCornerShape(9.dp)).background(if(selected)MediaAccent else MediaSurface)
        .clickable(onClick=onClick).padding(horizontal=12.dp,vertical=10.dp),contentAlignment=Alignment.Center){
        Text(label,color=if(selected)Color(0xFF12232A)else Color(0xFFE6EDF2),fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VodDetailPlayer(request:NetworkPlayRequest,onBack:()->Unit,onFavorite:(NetworkItem)->Unit,isFavorite:(NetworkItem)->Boolean,onAlternative:(NetworkItem)->Unit,alternativesLoading:Boolean){
    val row=request.items.firstOrNull()?:return
    val item=row.item
    val context=LocalContext.current
    val history=remember{context.getSharedPreferences("network_history",Context.MODE_PRIVATE)}
    val episodes=item.episodes
    var episodeIndex by remember(row.key){mutableIntStateOf(history.getInt(row.key+":episode",0).coerceIn(0,(episodes.size-1).coerceAtLeast(0)))}
    val episode=episodes.getOrNull(episodeIndex)
    var lineIndex by remember(row.key){mutableIntStateOf(0)}
    val failedLineUrls=remember(row.key,episodeIndex){mutableStateListOf<String>()}
    val line=episode?.lines?.getOrNull(lineIndex)?:episode?.lines?.firstOrNull()
    var episodeGroup by remember(row.key){mutableIntStateOf(episodeIndex/20)}
    var controls by remember(row.key){mutableStateOf(true)}
    var hold by remember{mutableStateOf(false)}
    var interaction by remember{mutableIntStateOf(0)}
    // 短剧默认竖屏全屏播放；其余类型保持横屏全屏。
    val (fullscreen,setFullscreen)=rememberSourceFullscreen(item.kind==SourceKind.Drama)
    fun pickEpisode(index:Int){
        val new=episodes.getOrNull(index)?:return
        if(index==episodeIndex)return
        lineIndex=SourceBrowsePolicy.nextLineIndex(line?.name.orEmpty(),new)
        episodeIndex=index;episodeGroup=index/20;controls=true;interaction++
    }
    /** When one source fails, try each alternative at most once; keep the final error visible. */
    fun nextLine(automatic:Boolean){
        val currentEpisode=episode?:return
        val current=currentEpisode.lines.getOrNull(lineIndex)?:return
        if(automatic&&current.url !in failedLineUrls)failedLineUrls.add(current.url)
        val next=SourceBrowsePolicy.nextUntriedLineIndex(currentEpisode,lineIndex,failedLineUrls.toSet())?:return
        lineIndex=next;controls=true;interaction++
    }
    fun back(){if(fullscreen)setFullscreen(false)else onBack()}
    fun toggleFullscreen(){setFullscreen(!fullscreen);controls=true;interaction++}
    BackHandler{back()}
    LaunchedEffect(row.key,episodeIndex){history.edit().putInt(row.key+":episode",episodeIndex).apply()}
    LaunchedEffect(controls,interaction,hold,fullscreen){if(controls&&!hold&&fullscreen){delay(3500);controls=false}}
    LaunchedEffect(fullscreen){controls=true;hold=false}
    val outer=Modifier.fillMaxSize().background(MediaBackground).then(if(fullscreen)Modifier else Modifier.statusBarsPadding().navigationBarsPadding())
    BoxWithConstraints(outer){
        val wide=maxWidth>maxHeight&&maxWidth>=500.dp
        val w=if(fullscreen||!wide)maxWidth else maxWidth*.64f
        val h=if(fullscreen||wide)maxHeight else minOf(maxWidth*9f/16f,maxHeight*.50f)
        // Do not compose separate portrait and landscape players.
        Box(Modifier.align(Alignment.TopStart).width(w).height(h).background(Color.Black)){
            if(episode!=null&&line!=null&&!line.external)key(row.key,episodeIndex,line.url){
                NetworkVideo(row,episode,line,history,Modifier.fillMaxSize(),
                    onEnd={SourceBrowsePolicy.nextPlayableEpisodeIndex(episodeIndex,episodes)?.let{pickEpisode(it)}},
                    onRetryLine={nextLine(false)},
                    onPlaybackFailure={nextLine(true)},
                    onToggleLandscape=::toggleFullscreen,landscape=fullscreen,controlsVisible=controls,
                    onToggleControls={controls=!controls;interaction++},onInteraction={interaction++},onHoldControls={hold=it;interaction++},embedded=!fullscreen)
            }else{
                SourceCover(item,row.fallbackCover,Modifier.fillMaxSize(),isPreview=true,sourceId=row.sourceId)
                val page=line?.takeIf{it.external}?.url?.takeIf{SourceCatalog.allowed(it)}?:item.externalUrl.takeIf{SourceCatalog.allowed(it)}.orEmpty()
                if(page.isBlank()){
                    Text("暂无可播放线路",modifier=Modifier.align(Alignment.Center).background(Color.Black).padding(12.dp),color=Color.White)
                }else{
                    FilledTonalButton(onClick={
                        runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(page)).addCategory(Intent.CATEGORY_BROWSABLE))}
                    },modifier=Modifier.align(Alignment.Center)){
                        Icon(Icons.Filled.OpenInBrowser,null)
                        Spacer(Modifier.width(8.dp))
                        Text(if(line?.external==true)"打开当前集播放页"else"打开影片来源页")
                    }
                }
            }
            AnimatedVisibility(visible=controls||line==null,modifier=Modifier.align(Alignment.TopCenter),enter=fadeIn(),exit=fadeOut()){
                Row(Modifier.fillMaxWidth().then(if(fullscreen)Modifier.statusBarsPadding()else Modifier).padding(horizontal=6.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha=.40f))){PlayerAction(Icons.AutoMirrored.Filled.ArrowBack,"返回",::back)}
                    Spacer(Modifier.weight(1f))
                    if(fullscreen){
                        PlayerAction(if(isFavorite(row))Icons.Filled.Star else Icons.Filled.StarBorder,"收藏",{onFavorite(row);interaction++},isFavorite(row))
                    }
                }
            }
        }
        if(!fullscreen){
            val panelWidth=if(wide)maxWidth-w else maxWidth
            val panelHeight=if(wide)maxHeight else maxHeight-h
            Column(Modifier.align(if(wide)Alignment.TopEnd else Alignment.BottomStart).width(panelWidth).height(panelHeight).background(MediaBackground)
                .verticalScroll(rememberScrollState()).padding(horizontal=if(wide)14.dp else 18.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(item.title,modifier=Modifier.weight(1f),color=Color.White,fontSize=if(wide)20.sp else 25.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                    PlayerAction(if(isFavorite(row))Icons.Filled.Star else Icons.Filled.StarBorder,"收藏",{onFavorite(row)},isFavorite(row))
                    PlayerAction(Icons.Filled.Share,"分享影视名称",{
                        runCatching{context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,item.title),"分享影视"))}
                    })
                }
                val meta=listOf(item.metadata.year,item.metadata.area,item.metadata.genre.ifBlank{item.category},item.metadata.remarks,item.metadata.score.takeIf{it.isNotBlank()}?.let{"评分 "+it}.orEmpty()).filter{it.isNotBlank()}.distinct()
                if(meta.isNotEmpty())Text(meta.joinToString(" · "),color=MediaMuted,style=MaterialTheme.typography.bodySmall)
                Text("站源： "+row.sourceName.ifBlank{"当前播放源"},color=MediaMuted,style=MaterialTheme.typography.bodyMedium)
                if(item.metadata.director.isNotBlank())Text("导演： "+item.metadata.director,color=Color(0xFFCDD4DA),style=MaterialTheme.typography.bodySmall)
                if(item.metadata.actors.isNotBlank())Text("演员： "+item.metadata.actors,color=Color(0xFFCDD4DA),style=MaterialTheme.typography.bodySmall,maxLines=3,overflow=TextOverflow.Ellipsis)
                Text("线路",color=Color.White,style=MaterialTheme.typography.titleMedium)
                if(episode?.lines.isNullOrEmpty())Text("暂无可用线路",color=MediaMuted)else{
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        items(requireNotNull(episode).lines.size){i->
                            val l=requireNotNull(episode).lines[i]
                            DetailChoice(l.name.ifBlank{"线路 "+(i+1)},i==lineIndex){failedLineUrls.clear();lineIndex=i;controls=true;interaction++}
                        }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("选集",modifier=Modifier.weight(1f),color=Color.White,style=MaterialTheme.typography.titleMedium)
                    if(episodes.size>1)Text("共 "+episodes.size+" 集",color=MediaMuted,style=MaterialTheme.typography.labelSmall)
                }
                if(episodes.size>20)LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    items((episodes.size+19)/20){i->DetailChoice((i*20+1).toString()+"–"+minOf(i*20+20,episodes.size),episodeGroup==i){episodeGroup=i}}
                }
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    for(i in episodeGroup*20 until minOf(episodeGroup*20+20,episodes.size)){
                        DetailChoice(if(episodes.size==1&&episodes[i].title=="播放")"正片"else episodes[i].title,i==episodeIndex,Modifier.widthIn(min=64.dp,max=150.dp)){pickEpisode(i)}
                    }
                }
                if(item.description.isNotBlank()){
                    Text("简介",color=Color.White,style=MaterialTheme.typography.titleMedium)
                    val description=remember(item.description){android.text.Html.fromHtml(item.description,android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()}
                    var expanded by remember(row.key){mutableStateOf(false)}
                    Column{
                        Text(description,color=Color(0xFFCDD4DA),style=MaterialTheme.typography.bodyMedium,maxLines=if(expanded)Int.MAX_VALUE else 4,overflow=TextOverflow.Ellipsis)
                        if(description.length>110)TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起"else"展开简介")}
                    }
                }
                if(request.alternatives.isNotEmpty()||alternativesLoading){
                    Text("其他站源",color=Color.White,style=MaterialTheme.typography.titleMedium)
                    if(alternativesLoading)LinearProgressIndicator(Modifier.fillMaxWidth(),color=MediaAccent)
                    request.alternatives.forEach{alternative->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MediaSurface).clickable(enabled=!alternativesLoading){onAlternative(alternative)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            Icon(Icons.Filled.OndemandVideo,null,tint=MediaAccent)
                            Column(Modifier.weight(1f)){Text(alternative.sourceName.ifBlank{"其他站源"},color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis);Text(alternative.item.metadata.remarks.ifBlank{alternative.item.title},color=MediaMuted,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)}
                            Icon(Icons.Filled.ChevronRight,"切换到其他站源",tint=MediaMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveTelevisionPlayer(request:NetworkPlayRequest,onBack:()->Unit,onFavorite:(NetworkItem)->Unit,isFavorite:(NetworkItem)->Boolean){
    val context=LocalContext.current
    val history=remember{context.getSharedPreferences("network_history",Context.MODE_PRIVATE)}
    val channels=request.items.filter{it.item.kind==SourceKind.Live&&it.item.episodes.any{ep->ep.lines.isNotEmpty()}}
    if(channels.isEmpty())return
    val startKey=request.items.getOrNull(request.start)?.key
    var currentIndex by remember(request.items){mutableIntStateOf(channels.indexOfFirst{it.key==startKey}.coerceAtLeast(0))}
    val row=channels[currentIndex.coerceIn(0,channels.lastIndex)]
    val episode=row.item.episodes.firstOrNull{it.lines.isNotEmpty()}?:return
    var lineIndex by remember(row.key){mutableIntStateOf(0)}
    val line=episode.lines.getOrNull(lineIndex)?:episode.lines.first()
    var group by remember(request.items){mutableStateOf(row.item.category.ifBlank{"全部频道"})}
    var channelsOpen by remember{mutableStateOf(true)}
    var controls by remember{mutableStateOf(true)}
    var hold by remember{mutableStateOf(false)}
    var interaction by remember{mutableIntStateOf(0)}
    var guide by remember{mutableStateOf(false)}
    var programme by remember{mutableStateOf<List<String>?>(null)}
    val (fullscreen,setFullscreen)=rememberSourceFullscreen()
    val categories=remember(channels){channels.map{it.item.category.ifBlank{"其他频道"}}.distinct()}
    val groups=(listOf("收藏","全部频道")+categories).distinct()
    val filtered=channels.withIndex().filter{(_,item)->when(group){"收藏"->isFavorite(item);"全部频道"->true;else->item.item.category.ifBlank{"其他频道"}==group}}
    fun select(index:Int){if(index!=currentIndex){currentIndex=index;controls=true;interaction++}}
    fun toggleFullscreen(){val target=!fullscreen;setFullscreen(target);channelsOpen=!target;controls=true;interaction++}
    fun back(){when{guide->guide=false;fullscreen->{setFullscreen(false);channelsOpen=true};else->onBack()}}
    BackHandler{back()}
    LaunchedEffect(controls,interaction,hold,channelsOpen,guide){if(controls&&!hold&&!guide&&!channelsOpen){delay(3500);controls=false}}
    LaunchedEffect(guide,row.key){
        if(guide){
            programme=null
            programme=withContext(Dispatchers.IO){runCatching{SourceCatalog.programmeGuide(row.epg,row.item.channelId,row.item.title)}.getOrDefault(emptyList())}
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).then(if(fullscreen)Modifier else Modifier.statusBarsPadding().navigationBarsPadding())){
        val wide=maxWidth>maxHeight&&maxWidth>=500.dp
        val sideWidth=if(wide&&channelsOpen)minOf(maxWidth*.44f,350.dp)else 0.dp
        val videoWidth=if(wide)maxWidth-sideWidth else maxWidth
        val videoHeight=if(wide||!channelsOpen)maxHeight else minOf(maxWidth*9f/16f,maxHeight*.48f)
        Box(Modifier.align(if(wide)Alignment.TopEnd else Alignment.TopStart).width(videoWidth).height(videoHeight).background(Color.Black)){
            key(row.key,line.url){
                NetworkVideo(row,episode,line,history,Modifier.fillMaxSize(),onEnd={},onRetryLine={
                    if(lineIndex<episode.lines.lastIndex)lineIndex++ else {channelsOpen=true;controls=true}
                },onToggleLandscape=::toggleFullscreen,landscape=fullscreen&&!channelsOpen,controlsVisible=controls,
                    onToggleControls={controls=!controls;interaction++},onInteraction={interaction++},onHoldControls={hold=it;interaction++},embedded=channelsOpen||!fullscreen)
            }
            AnimatedVisibility(visible=controls,modifier=Modifier.align(Alignment.TopCenter),enter=fadeIn(),exit=fadeOut()){
                Row(Modifier.fillMaxWidth().then(if(fullscreen)Modifier.statusBarsPadding()else Modifier).padding(horizontal=5.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha=.5f))){PlayerAction(Icons.AutoMirrored.Filled.ArrowBack,"返回",::back)}
                    Text(row.item.title,color=Color.White,modifier=Modifier.weight(1f).padding(horizontal=7.dp),fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha=.5f))){PlayerAction(Icons.Filled.LiveTv,if(channelsOpen)"收起频道"else"展开频道",{channelsOpen=!channelsOpen;interaction++},channelsOpen)}
                    if(row.epg.isNotBlank())PlayerAction(Icons.Filled.DateRange,"节目单",{guide=true})
                    if(!channelsOpen)PlayerAction(if(isFavorite(row))Icons.Filled.Star else Icons.Filled.StarBorder,"收藏",{onFavorite(row);interaction++},isFavorite(row))
                }
            }
        }
        if(channelsOpen){
            val panelWidth=if(wide)sideWidth else maxWidth
            val panelHeight=if(wide)maxHeight else maxHeight-videoHeight
            Column(Modifier.align(if(wide)Alignment.TopStart else Alignment.BottomStart).width(panelWidth).height(panelHeight).background(MediaBackground)){
                Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    Icon(Icons.Filled.LiveTv,null,tint=MediaAccent,modifier=Modifier.size(20.dp))
                    Column(Modifier.weight(1f)){Text("电视频道",color=Color.White,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.titleSmall);if(row.sourceName.isNotBlank())Text(row.sourceName,color=MediaMuted,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)}
                    IconButton(onClick={channelsOpen=false;controls=true;interaction++},modifier=Modifier.size(36.dp)){Icon(Icons.Filled.Close,"收起频道列表",tint=MediaMuted)}
                }
                HorizontalDivider(color=MediaSurface)
                Row(Modifier.weight(1f).fillMaxWidth()){
                    LazyColumn(Modifier.width(if(wide)minOf(panelWidth*.36f,108.dp)else 112.dp).fillMaxHeight().background(Color(0xFF191D22)),contentPadding=PaddingValues(vertical=6.dp)){
                        items(groups){g->
                            val selected=g==group
                            Row(Modifier.fillMaxWidth().heightIn(min=44.dp).clickable{group=g}.padding(horizontal=7.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                Box(Modifier.width(3.dp).height(24.dp).clip(CircleShape).background(if(selected)MediaAccent else Color.Transparent))
                                Text(g,color=if(selected)MediaAccent else Color(0xFFD0D8DF),fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,style=MaterialTheme.typography.labelMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                    val state=key(group){rememberLazyListState(initialFirstVisibleItemIndex=filtered.indexOfFirst{it.index==currentIndex}.coerceAtLeast(0))}
                    LazyColumn(state=state,modifier=Modifier.weight(1f).fillMaxHeight(),contentPadding=PaddingValues(7.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        items(filtered,key={it.value.key}){entry->
                            val channel=entry.value
                            val active=entry.index==currentIndex
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(if(active)Color(0xFF294651)else Color.Transparent).clickable{select(entry.index)}.padding(horizontal=7.dp,vertical=8.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                                Text((entry.index+1).toString(),color=if(active)MediaAccent else MediaMuted,style=MaterialTheme.typography.labelSmall,modifier=Modifier.width(25.dp))
                                Box(Modifier.size(36.dp).clip(RoundedCornerShape(7.dp)).background(MediaSurface),contentAlignment=Alignment.Center){
                                    if(channel.item.cover.isNotBlank()||channel.fallbackCover.isNotBlank())SourceCover(channel.item,channel.fallbackCover,Modifier.fillMaxSize(),isPreview=true,sourceId=channel.sourceId)
                                    else Text(channel.item.title.take(1),color=MediaAccent,fontWeight=FontWeight.SemiBold)
                                }
                                Text(channel.item.title,color=if(active)MediaAccent else Color.White,modifier=Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                                if(active)Icon(Icons.Filled.PlayArrow,"正在播放",tint=MediaAccent,modifier=Modifier.size(15.dp))
                            }
                        }
                        if(filtered.isEmpty())item{Text("暂无频道",color=MediaMuted,modifier=Modifier.padding(12.dp))}
                    }
                }
            }
        }
    }
    if(guide)AlertDialog(onDismissRequest={guide=false},title={Text("节目单 · "+row.item.title)},text={
        val data=programme
        if(data==null)CircularProgressIndicator(color=MediaAccent)
        else if(data.isEmpty())Text("暂无节目数据")
        else LazyColumn(Modifier.heightIn(max=280.dp)){items(data){Text(it,modifier=Modifier.padding(vertical=8.dp))}}
    },confirmButton={TextButton(onClick={guide=false}){Text("关闭")}})
}
