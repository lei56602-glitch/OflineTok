package com.oflinetok.app.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.oflinetok.app.ui.MediaSeekControl
import com.oflinetok.app.ui.VlcPlayback
import com.oflinetok.app.ui.VlcSurface
import com.oflinetok.app.ui.COMPAT_FIRST
import com.oflinetok.app.ui.DecodeMode
import com.oflinetok.app.ui.DecodeModeDialog
import androidx.compose.material.icons.filled.MoreVert
import com.oflinetok.app.ui.rememberDecodeChoice
import com.oflinetok.app.ui.AutoDecodeWatchdog
import com.oflinetok.app.ui.ExoTimeline
import kotlinx.coroutines.delay
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Decrypt authenticated chunks on demand; no plaintext file or shared media cache. */
private class VaultDataSource(private val store:VaultStore,private val key:ByteArray,private val entry:VaultEntry):BaseDataSource(false){
    private var reader:VaultReader?=null
    private var uri:Uri?=null
    private var position=0L
    private var remaining=0L
    private var opened=false
    override fun open(dataSpec:DataSpec):Long {
        transferInitializing(dataSpec)
        if(dataSpec.position>entry.size)throw IOException("超出文件范围")
        position=dataSpec.position
        remaining=if(dataSpec.length==C.LENGTH_UNSET.toLong())entry.size-position else minOf(dataSpec.length,entry.size-position)
        reader=store.reader(key,entry);uri=dataSpec.uri;opened=true
        transferStarted(dataSpec);return remaining
    }
    override fun read(buffer:ByteArray,offset:Int,length:Int):Int {
        if(length==0)return 0
        if(remaining==0L)return C.RESULT_END_OF_INPUT
        val n=try{requireNotNull(reader).read(position,buffer,offset,minOf(length.toLong(),remaining).toInt())}
        catch(e:Exception){throw IOException("私密文件读取失败",e)}
        if(n<0)return C.RESULT_END_OF_INPUT
        position+=n;remaining-=n;bytesTransferred(n);return n
    }
    override fun getUri():Uri?=uri
    override fun close(){
        try{reader?.close()}finally{reader=null;uri=null;if(opened){opened=false;transferEnded()}}
    }
}

@Composable
internal fun VaultPreview(store:VaultStore,key:ByteArray,entry:VaultEntry,modifier:Modifier=Modifier,
    controlsVisible:Boolean=true,onToggleControls:()->Unit={},onInteraction:()->Unit={},onHoldControls:(Boolean)->Unit={}){
    val toggleChrome by rememberUpdatedState(onToggleControls)
    val interaction by rememberUpdatedState(onInteraction)
    val hold by rememberUpdatedState(onHoldControls)
    if(entry.photo){
        var bitmap by remember(entry.id){mutableStateOf<Bitmap?>(null)}
        var failed by remember(entry.id){mutableStateOf(false)}
        LaunchedEffect(entry.id){
            val secret=key.copyOf()
            val decoded=withContext(Dispatchers.IO){
                try{runCatching{
                    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    store.stream(secret,entry).use{BitmapFactory.decodeStream(it,null,opts)}
                    var sample=1
                    while(maxOf(opts.outWidth,opts.outHeight)/sample>3072)sample*=2
                    store.stream(secret,entry).use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})}
                }.getOrNull()}finally{secret.fill(0)}
            }
            bitmap=decoded;failed=decoded==null
        }
        Box(modifier.pointerInput(entry.id){detectTapGestures(onTap={toggleChrome()})},contentAlignment=Alignment.Center){
            val image=bitmap
            if(image!=null)Image(image.asImageBitmap(),entry.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
            else if(failed)Text("图片无法读取") else CircularProgressIndicator()
        }
    }else{
        VaultVideoPreview(store,key,entry,modifier,controlsVisible,onToggleControls,onInteraction,onHoldControls)
    }
}

@Composable
private fun VaultVideoPreview(store:VaultStore,key:ByteArray,entry:VaultEntry,modifier:Modifier,
    controlsVisible:Boolean,onToggleControls:()->Unit,onInteraction:()->Unit,onHoldControls:(Boolean)->Unit){
    val context=LocalContext.current
    val toggleChrome by rememberUpdatedState(onToggleControls)
    val interaction by rememberUpdatedState(onInteraction)
    val hold by rememberUpdatedState(onHoldControls)
    val identity="vault:"+entry.id
    val choice=rememberDecodeChoice(identity)
    val requested=choice.mode
    var fallback by remember(entry.id,requested){mutableStateOf(false)}
    val useVlc=requested!=DecodeMode.Auto||fallback||entry.name.substringAfterLast('.').lowercase() in COMPAT_FIRST
    var playing by remember(entry.id){mutableStateOf(true)}
    var position by remember(entry.id){mutableLongStateOf(0L)}
    var resumeAt by remember(entry.id){mutableLongStateOf(0L)}
    var duration by remember(entry.id){mutableLongStateOf(0L)}
    var failed by remember(entry.id,useVlc,requested){mutableStateOf(false)}
    var ready by remember(entry.id,useVlc,requested){mutableStateOf(false)}
    var decodeDialog by remember(entry.id){mutableStateOf(false)}
    LaunchedEffect(decodeDialog){hold(decodeDialog)}
    DisposableEffect(entry.id){onDispose{hold(false)}}
    // A fresh in-memory copy is owned by each decoder; switching never writes a plaintext file.
    val secret=remember(entry.id,useVlc,requested){key.copyOf()}
    val player=remember(entry.id,useVlc,requested){
        if(!useVlc)runCatching{
            ExoPlayer.Builder(context).build().apply{
                val source=ProgressiveMediaSource.Factory(DataSource.Factory{VaultDataSource(store,secret,entry)})
                    .createMediaSource(MediaItem.fromUri(Uri.parse("vault://media/"+entry.id)))
                setMediaSource(source,resumeAt.coerceAtLeast(0));repeatMode=Player.REPEAT_MODE_ONE;prepare()
                playWhenReady=playing
            }
        }.getOrNull()else null
    }
    val vlc=remember(entry.id,useVlc,requested){
        if(useVlc)runCatching{
            val fd=vaultDescriptor(context,store,secret,entry)
            try{
                VlcPlayback(context,Uri.parse("vault://media/"+entry.id),fd,
                    decodeMode=if(requested==DecodeMode.Hardware)DecodeMode.Hardware else DecodeMode.Software)
                    .apply{resumeFrom(resumeAt)}
            }catch(t:Throwable){runCatching{fd.close()};throw t}
        }.getOrNull()else null
    }
    val timeline=remember(player,vlc){vlc?:player?.let{ExoTimeline(it)}}
    fun capturePosition(){
        resumeAt=(timeline?.currentPosition?:position).coerceAtLeast(0L)
        position=resumeAt
    }
    DisposableEffect(player,vlc){
        val listener=object:Player.Listener{
            override fun onRenderedFirstFrame(){ready=true}
            override fun onPlayerError(error:PlaybackException){
                if(requested==DecodeMode.Auto&&!useVlc){capturePosition();fallback=true}else failed=true
            }
        }
        player?.addListener(listener)
        vlc?.observe(onReady={ready=true},onFailure={failed=true},onAspect={})
        failed=timeline==null
        onDispose{player?.removeListener(listener);player?.release();vlc?.release();secret.fill(0)}
    }
    LaunchedEffect(playing,player,vlc){player?.playWhenReady=playing;vlc?.setPlaying(playing)}
    LaunchedEffect(timeline){
        while(timeline!=null){
            val p=timeline.currentPosition.coerceAtLeast(0L)
            if(ready||p>0){position=p;resumeAt=p}
            duration=timeline.duration.coerceAtLeast(0L);delay(250)
        }
    }
    AutoDecodeWatchdog(player,requested==DecodeMode.Auto&&playing&&!failed&&!useVlc,identity){
        capturePosition();fallback=true
    }
    Box(modifier.background(Color.Black),contentAlignment=Alignment.Center){
        if(player!=null)androidx.compose.runtime.key(player){
            AndroidView(factory={ctx->PlayerView(ctx).apply{this.player=player;useController=false;isClickable=false}},
                onRelease={it.player=null},modifier=Modifier.fillMaxSize())
        }
        if(vlc!=null)VlcSurface(vlc,Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().pointerInput(entry.id){detectTapGestures(onTap={toggleChrome()},onDoubleTap={playing=!playing;interaction()})})
        if(!playing&&controlsVisible&&!failed)IconButton(onClick={playing=true;interaction()}){
            Icon(Icons.Filled.PlayArrow,"继续播放",modifier=Modifier.size(42.dp),tint=Color.White)
        }
        if(failed)Column(horizontalAlignment=Alignment.CenterHorizontally){
            Text("当前解码方式无法播放",color=Color.White)
            TextButton(onClick={decodeDialog=true}){Text("更多 · 解码方式")}
        }
        if(timeline!=null)AnimatedVisibility(controlsVisible&&!failed,modifier=Modifier.align(Alignment.BottomCenter),enter=fadeIn(),exit=fadeOut()){
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.8f)))).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={playing=!playing;interaction()}){Icon(if(playing)Icons.Filled.Pause else Icons.Filled.PlayArrow,if(playing)"暂停"else"播放",tint=Color.White)}
                MediaSeekControl(position,duration,{target->position=target;resumeAt=target;timeline.seekTo(target);interaction()},Modifier.weight(1f),onScrubbingChanged={hold(it)})
                IconButton(onClick={decodeDialog=true;interaction()}){Icon(Icons.Filled.MoreVert,"更多",tint=Color.White)}
            }
        }
    }
    if(decodeDialog)DecodeModeDialog(choice,actualLabel=if(useVlc)"兼容解码"else"系统",
        onBeforeChange={capturePosition()},onDismiss={decodeDialog=false})
}
