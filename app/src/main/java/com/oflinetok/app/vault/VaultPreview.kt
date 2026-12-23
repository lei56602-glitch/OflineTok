package com.oflinetok.app.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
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
import com.oflinetok.app.ui.VlcPlayback
import com.oflinetok.app.ui.VlcSurface
import com.oflinetok.app.ui.COMPAT_FIRST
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
internal fun VaultPreview(store:VaultStore,key:ByteArray,entry:VaultEntry,modifier:Modifier=Modifier){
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
        Box(modifier,contentAlignment=Alignment.Center){
            val image=bitmap
            if(image!=null)Image(image.asImageBitmap(),entry.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
            else if(failed)Text("图片无法读取") else CircularProgressIndicator()
        }
    }else{
        var compatibility by remember(entry.id){mutableStateOf(entry.name.substringAfterLast('.').lowercase() in COMPAT_FIRST)}
        if(compatibility){
            VaultVlcPreview(store,key,entry,modifier)
            return
        }
        val context=LocalContext.current
        val secret=remember(entry.id){key.copyOf()}
        var failed by remember(entry.id){mutableStateOf(false)}
        val player=remember(entry.id){
            ExoPlayer.Builder(context).build().apply{
                val source=ProgressiveMediaSource.Factory(DataSource.Factory{VaultDataSource(store,secret,entry)})
                    .createMediaSource(MediaItem.fromUri(Uri.parse("vault://media/"+entry.id)))
                setMediaSource(source);repeatMode=Player.REPEAT_MODE_ONE;prepare();playWhenReady=true
            }
        }
        DisposableEffect(player){
            val listener=object:Player.Listener{override fun onPlayerError(error:PlaybackException){failed=true}}
            player.addListener(listener)
            onDispose{player.removeListener(listener);player.release();secret.fill(0)}
        }
        var paused by remember(entry.id){mutableStateOf(false)}
        var position by remember(entry.id){mutableLongStateOf(0L)}
        var duration by remember(entry.id){mutableLongStateOf(0L)}
        fun toggle(){paused=!paused;player.playWhenReady=!paused}
        LaunchedEffect(player){while(true){position=player.currentPosition.coerceAtLeast(0L);duration=player.duration.coerceAtLeast(0L);delay(250)}}
        Column(modifier){
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                AndroidView(factory={ctx->PlayerView(ctx).apply{this.player=player;useController=false;isClickable=false}},onRelease={it.player=null},modifier=Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().pointerInput(entry.id){detectTapGestures(onDoubleTap={toggle()})})
                if(paused)IconButton(onClick={toggle()}){Icon(Icons.Filled.PlayArrow,"继续播放",modifier=Modifier.size(42.dp))}
                if(failed)Button(onClick={compatibility=true}){Text("切换兼容解码")}
            }
            if(!failed)Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={toggle()}){Icon(if(paused)Icons.Filled.PlayArrow else Icons.Filled.Pause,if(paused)"播放"else"暂停")}
                Slider(value=if(duration>0L)(position.toFloat()/duration).coerceIn(0f,1f)else 0f,onValueChange={fraction->if(duration>0L){position=(duration*fraction).toLong();player.seekTo(position)}},enabled=duration>0L,modifier=Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun VaultVlcPreview(store:VaultStore,key:ByteArray,entry:VaultEntry,modifier:Modifier){
    val context=LocalContext.current
    val secret=remember(entry.id){key.copyOf()}
    val playback=remember(entry.id){
        runCatching{
            val fd=vaultDescriptor(context,store,secret,entry)
            try{VlcPlayback(context,Uri.parse("vault://media/"+entry.id),fd)}
            catch(t:Throwable){runCatching{fd.close()};throw t}
        }.getOrNull()
    }
    var failed by remember(entry.id){mutableStateOf(playback==null)}
    var playing by remember(entry.id){mutableStateOf(true)}
    var position by remember(entry.id){mutableLongStateOf(0L)}
    var duration by remember(entry.id){mutableLongStateOf(0L)}
    DisposableEffect(playback){
        playback?.observe(onReady={},onFailure={failed=true},onAspect={})
        playback?.setPlaying(true)
        onDispose{playback?.release();secret.fill(0)}
    }
    LaunchedEffect(playback){
        while(playback!=null){position=playback.currentPosition;duration=playback.duration;delay(350)}
    }
    Column(modifier){
        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
            if(playback!=null){VlcSurface(playback,Modifier.fillMaxSize());Box(Modifier.fillMaxSize().pointerInput(entry.id){detectTapGestures(onDoubleTap={playing=!playing;playback.setPlaying(playing)})})}
            if(failed)Text("此私密视频暂无法解码")
        }
        if(playback!=null&&!failed){
            Slider(value=if(duration>0L)position.toFloat()/duration else 0f,onValueChange={fraction->
                if(duration>0L){position=(fraction*duration).toLong();playback.seekTo(position)}
            },enabled=duration>0L)
            TextButton(onClick={playing=!playing;playback.setPlaying(playing)}){Text(if(playing)"暂停"else"播放")}
        }
    }
}
