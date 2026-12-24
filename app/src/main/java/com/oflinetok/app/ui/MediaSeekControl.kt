package com.oflinetok.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun clock(ms:Long):String{
    val seconds=ms.coerceAtLeast(0)/1000
    return if(seconds>=3600)String.format(java.util.Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
    else String.format(java.util.Locale.ROOT,"%02d:%02d",seconds/60,seconds%60)
}

/** One seek control for local, online and encrypted private playback.
 * Seek once on release instead of issuing a network request for every pixel.
 */
@Composable
internal fun MediaSeekControl(position:Long,duration:Long,onSeek:(Long)->Unit,modifier:Modifier=Modifier,overlay:Boolean=false,onScrubbingChanged:(Boolean)->Unit={}){
    val enabled=duration>0L
    val latestDuration by rememberUpdatedState(duration.coerceAtLeast(0L))
    val latestSeek by rememberUpdatedState(onSeek)
    val latestScrubbing by rememberUpdatedState(onScrubbingChanged)
    var dragging by remember{mutableStateOf(false)}
    var preview by remember{mutableFloatStateOf(0f)}
    val fraction=if(dragging)preview else if(enabled)(position.toDouble()/duration).toFloat().coerceIn(0f,1f)else 0f
    val thumbRadius by animateDpAsState(if(dragging)6.dp else 3.dp,tween(130),label="seekThumb")
    val lineHeight by animateDpAsState(if(dragging)4.dp else 2.dp,tween(130),label="seekTrack")
    val displayed=if(dragging)(latestDuration*preview).toLong()else position.coerceIn(0L,duration.coerceAtLeast(0L))
    Column(modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=3.dp)){
        Row(Modifier.fillMaxWidth().padding(horizontal=7.dp),verticalAlignment=Alignment.CenterVertically){
            Text(clock(displayed),color=if(dragging)MediaAccent else Color.White,fontSize=12.sp,fontFamily=FontFamily.Monospace,style=TextStyle(shadow=if(overlay)Shadow(Color.Black,Offset(0f,1f),4f)else null))
            Spacer(Modifier.weight(1f))
            Text(clock(duration),color=Color(0xFFD0D6DE),fontSize=12.sp,fontFamily=FontFamily.Monospace)
        }
        Canvas(Modifier.fillMaxWidth().height(32.dp)
            .semantics{
                contentDescription="视频播放进度"
                progressBarRangeInfo=ProgressBarRangeInfo(fraction,0f..1f)
                if(enabled)setProgress{v->latestSeek((latestDuration*v.coerceIn(0f,1f)).toLong());true}
            }
            .pointerInput(enabled){
                if(!enabled)return@pointerInput
                awaitEachGesture{
                    val down=awaitFirstDown(requireUnconsumed=false)
                    val inset=8.dp.toPx()
                    fun at(x:Float)=((x-inset)/(size.width-2*inset).coerceAtLeast(1f)).coerceIn(0f,1f)
                    dragging=true;latestScrubbing(true);preview=at(down.position.x);down.consume()
                    try{
                        while(true){
                            val event=awaitPointerEvent()
                            val change=event.changes.firstOrNull{it.id==down.id}?:break
                            preview=at(change.position.x);change.consume()
                            if(!change.pressed){
                                latestSeek((latestDuration*preview).toLong())
                                break
                            }
                        }
                    }finally{dragging=false;latestScrubbing(false)}
                }
            }){
            val start=8.dp.toPx()
            val end=(size.width-start).coerceAtLeast(start)
            val y=size.height/2
            val x=start+(end-start)*fraction
            if(overlay)drawLine(Color.Black.copy(alpha=.67f),Offset(start,y),Offset(end,y),strokeWidth=lineHeight.toPx()+2.dp.toPx(),cap=StrokeCap.Round)
            drawLine(Color.White.copy(alpha=.38f),Offset(start,y),Offset(end,y),strokeWidth=lineHeight.toPx(),cap=StrokeCap.Round)
            if(fraction>0f)drawLine(Brush.horizontalGradient(listOf(Color(0xFF53B6FA),MediaAccent),startX=start,endX=end.coerceAtLeast(start+1f)),Offset(start,y),Offset(x,y),strokeWidth=lineHeight.toPx(),cap=StrokeCap.Round)
            if(dragging)drawCircle(MediaAccent.copy(alpha=.20f),radius=12.dp.toPx(),center=Offset(x,y))
            if(enabled)drawCircle(Color.White,radius=thumbRadius.toPx(),center=Offset(x,y))
        }
    }
}
