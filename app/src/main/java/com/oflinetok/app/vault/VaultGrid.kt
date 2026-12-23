package com.oflinetok.app.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal data class VaultTile(val id:String,val name:String,val photo:Boolean,val source:ImportSource?=null,val entry:VaultEntry?=null)
internal class VaultThumbCache {
    private val cache=object:LruCache<String,Bitmap>(24*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount}
    private val jobs=Semaphore(2)
    fun get(id:String)=cache.get(id)
    fun clear(){cache.evictAll()}
    suspend fun load(context:Context,store:VaultStore,secret:ByteArray,tile:VaultTile):Bitmap?=jobs.withPermit {
        get(tile.id)?.let{return@withPermit it}
        val result=withContext(Dispatchers.IO){
            val key=secret.copyOf()
            try{runCatching{
                val entry=tile.entry
                if(entry!=null){
                    val encoded=store.readThumbnail(key,entry)
                    if(encoded!=null){
                        try{BitmapFactory.decodeByteArray(encoded,0,encoded.size)}finally{encoded.fill(0)}
                    }else{
                        val image=if(entry.photo)sampleImage{store.stream(key,entry)} else {
                            vaultDescriptor(context,store,key,entry).use{fd->
                                videoFrame{it.setDataSource(fd.fileDescriptor)}
                            }
                        }
                        if(image!=null)runCatching{
                            val bytes=ByteArrayOutputStream().use{out->image.compress(Bitmap.CompressFormat.JPEG,83,out);out.toByteArray()}
                            try{store.writeThumbnail(key,entry,bytes)}finally{bytes.fill(0)}
                        }
                        image
                    }
                }else{
                    val source=tile.source?:return@runCatching null
                    val quick=if(Build.VERSION.SDK_INT>=29&&source.uri.scheme=="content")
                        runCatching{context.contentResolver.loadThumbnail(source.uri,Size(320,320),null)}.getOrNull() else null
                    quick?:if(tile.photo)sampleImage{
                        if(source.uri.scheme=="file")java.io.FileInputStream(requireNotNull(source.uri.path))
                        else requireNotNull(context.contentResolver.openInputStream(source.uri))
                    }else videoFrame{
                        if(source.uri.scheme=="file")it.setDataSource(requireNotNull(source.uri.path))else it.setDataSource(context,source.uri)
                    }
                }
            }.getOrNull()}finally{key.fill(0)}
        }
        result?.let{cache.put(tile.id,it)}
        result
    }
    private fun sampleImage(open:()->InputStream):Bitmap?{
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        open().use{BitmapFactory.decodeStream(it,null,opts)}
        var sample=1
        while(maxOf(opts.outWidth,opts.outHeight)/sample>640)sample*=2
        return open().use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})}
    }
    private fun videoFrame(setup:(MediaMetadataRetriever)->Unit):Bitmap?{
        val retriever=MediaMetadataRetriever()
        return try{
            setup(retriever)
            val image=if(Build.VERSION.SDK_INT>=27)retriever.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,320,320)
                else retriever.getFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            image?.let{b->
                val factor=minOf(1f,320f/maxOf(b.width,b.height))
                if(factor==1f)b else Bitmap.createScaledBitmap(b,(b.width*factor).toInt().coerceAtLeast(1),(b.height*factor).toInt().coerceAtLeast(1),true)
            }
        }finally{retriever.release()}
    }
}

@Composable
internal fun VaultCover(tile:VaultTile,store:VaultStore,secret:ByteArray,cache:VaultThumbCache,modifier:Modifier=Modifier){
    val context=LocalContext.current
    val bitmap by produceState(cache.get(tile.id),tile.id,secret){
        if(value==null)value=cache.load(context,store,secret,tile)
    }
    Box(modifier.background(Color(0xFF202329)),contentAlignment=Alignment.Center){
        val image=bitmap
        if(image!=null)Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else Icon(if(tile.photo)Icons.Filled.Image else Icons.Filled.PlayCircle,null,tint=Color(0xFF777E88),modifier=Modifier.size(28.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VaultGrid(tiles:List<VaultTile>,store:VaultStore,secret:ByteArray,cache:VaultThumbCache,selected:Set<String>?,onClick:(VaultTile)->Unit,onLongClick:(VaultTile)->Unit,modifier:Modifier=Modifier){
    LazyVerticalGrid(columns=GridCells.Fixed(3),modifier=modifier,contentPadding=PaddingValues(8.dp),
        horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
        items(tiles,key={it.id}){tile->
            val checked=selected?.contains(tile.id)==true
            val scale by animateFloatAsState(if(checked).93f else 1f,tween(150),label="selection")
            Box(Modifier.aspectRatio(if(tile.photo)1f else .76f).graphicsLayer{scaleX=scale;scaleY=scale}
                .clip(RoundedCornerShape(12.dp)).border(if(checked)2.dp else 0.dp,if(checked)Color(0xFF65D8FF)else Color.Transparent,RoundedCornerShape(12.dp))
                .combinedClickable(onClick={onClick(tile)},onLongClick={onLongClick(tile)})){
                VaultCover(tile,store,secret,cache,Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.72f)))).padding(6.dp)){
                    Text(tile.name,color=Color.White,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(!tile.photo)Icon(Icons.Filled.PlayCircle,"视频",tint=Color.White,modifier=Modifier.align(Alignment.TopStart).padding(6.dp).size(21.dp))
                if(selected!=null)Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(25.dp).background(if(checked)Color(0xFF65D8FF)else Color.Black.copy(alpha=.4f),CircleShape)
                    .border(1.dp,Color.White,CircleShape),contentAlignment=Alignment.Center){
                    if(checked)Icon(Icons.Filled.Check,"已选择",tint=Color.Black,modifier=Modifier.size(17.dp))
                }
            }
        }
    }
}
