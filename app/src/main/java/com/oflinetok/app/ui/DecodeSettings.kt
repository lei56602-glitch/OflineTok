package com.oflinetok.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlin.math.abs
import java.security.MessageDigest

internal enum class DecodeMode(val label:String){Auto("自动"),Hardware("硬解"),Software("软解")}
private const val DEFAULT_KEY="default_decode_mode"
private fun prefs(context:Context)=context.getSharedPreferences("decode_preferences_v1",Context.MODE_PRIVATE)
private fun mediaPreferenceKey(identity:String)="clip:"+MessageDigest.getInstance("SHA-256")
    .digest(identity.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
private fun parse(value:String?):DecodeMode?=DecodeMode.entries.firstOrNull{it.name==value}
internal fun effectiveDecodeMode(context:Context,identity:String):DecodeMode{
    val p=prefs(context)
    return parse(p.getString(mediaPreferenceKey(identity),null))?:parse(p.getString(DEFAULT_KEY,null))?:DecodeMode.Auto
}
internal class DecodeChoice(context:Context,identity:String){
    private val p=prefs(context)
    private val key=mediaPreferenceKey(identity)
    var defaultMode by mutableStateOf(DecodeMode.Auto)
        private set
    var overrideMode by mutableStateOf<DecodeMode?>(null)
        private set
    val mode get()=overrideMode?:defaultMode
    private fun refresh(){defaultMode=parse(p.getString(DEFAULT_KEY,null))?:DecodeMode.Auto;overrideMode=parse(p.getString(key,null))}
    init{refresh()}
    private val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,changed->if(changed==key||changed==DEFAULT_KEY)refresh()}
    fun start(){p.registerOnSharedPreferenceChangeListener(listener);refresh()}
    fun stop(){p.unregisterOnSharedPreferenceChangeListener(listener)}
    fun select(mode:DecodeMode?){
        if(mode==null)p.edit().remove(key).apply()else p.edit().putString(key,mode.name).apply()
        refresh()
    }
    fun makeDefault(){
        val selected=mode
        p.edit().putString(DEFAULT_KEY,selected.name).remove(key).apply()
        refresh()
    }
}
@Composable
internal fun rememberDecodeChoice(identity:String):DecodeChoice{
    val context=LocalContext.current
    val choice=remember(context.applicationContext,identity){DecodeChoice(context.applicationContext,identity)}
    DisposableEffect(choice){choice.start();onDispose{choice.stop()}}
    return choice
}

/** A compact top-of-player selector, always hidden with the other playback chrome. */
@Composable
internal fun DecodeModeMenu(choice:DecodeChoice,modifier:Modifier=Modifier,actualLabel:String?=null,
    onBeforeChange:()->Unit={},onHold:(Boolean)->Unit={}){
    var expanded by remember(choice){mutableStateOf(false)}
    val hold by rememberUpdatedState(onHold)
    DisposableEffect(choice){onDispose{if(expanded)hold(false)}}
    fun close(){expanded=false;hold(false)}
    Box(modifier){
        TextButton(onClick={expanded=true;hold(true)},modifier=Modifier
            .height(36.dp).background(Color.Black.copy(alpha=.52f),RoundedCornerShape(18.dp)),
            contentPadding=PaddingValues(horizontal=10.dp,vertical=0.dp)){
            Text(if(choice.mode==DecodeMode.Auto&&actualLabel!=null)"自动 · $actualLabel"else choice.mode.label,
                color=Color.White,style=MaterialTheme.typography.labelMedium)
            Icon(Icons.Filled.ArrowDropDown,null,tint=Color.White,modifier=Modifier.size(18.dp))
        }
        DropdownMenu(expanded=expanded,onDismissRequest={close()}){
            Text("当前视频解码",style=MaterialTheme.typography.labelMedium,modifier=Modifier.padding(horizontal=16.dp,vertical=6.dp))
            DecodeMode.entries.forEach{mode->
                DropdownMenuItem(text={Text((if(choice.overrideMode==mode)"✓ "else"")+when(mode){
                    DecodeMode.Auto->"自动选择";DecodeMode.Hardware->"硬件解码";DecodeMode.Software->"软件解码"
                })},onClick={if(choice.mode!=mode)onBeforeChange();choice.select(mode);close()})
            }
            DropdownMenuItem(text={Text((if(choice.overrideMode==null)"✓ "else"")+"跟随默认（${choice.defaultMode.label}）")},
                onClick={if(choice.mode!=choice.defaultMode)onBeforeChange();choice.select(null);close()})
            HorizontalDivider()
            DropdownMenuItem(text={Text("将 ${choice.mode.label} 设为全局默认")},onClick={choice.makeDefault();close()})
        }
    }
}

/** Auto mode alone can abandon a decoder that has stopped presenting frames.
 * Deliberately does not change a user's explicit hardware or software choice.
 */
@Composable
internal fun AutoDecodeWatchdog(player:ExoPlayer?,enabled:Boolean,identity:String,onStall:()->Unit){
    val fallback by rememberUpdatedState(onStall)
    LaunchedEffect(player,enabled,identity){
        if(player==null||!enabled)return@LaunchedEffect
        delay(900)
        var lastPosition=player.currentPosition
        var lastFrames=player.videoDecoderCounters?.renderedOutputBufferCount?:-1
        var stagnant=0
        while(true){
            delay(500)
            val pos=player.currentPosition
            val counters=player.videoDecoderCounters
            counters?.ensureUpdated()
            val frames=counters?.renderedOutputBufferCount?:-1
            val fps=player.videoFormat?.frameRate?:-1f
            val shouldPlay=player.playWhenReady&&(player.playbackState==Player.STATE_READY||player.playbackState==Player.STATE_BUFFERING)
            val frozen=if(fps>=5f&&frames>=0&&lastFrames>=0)frames==lastFrames else abs(pos-lastPosition)<80L
            stagnant=if(shouldPlay&&frozen)stagnant+500 else 0
            lastPosition=pos;lastFrames=frames
            if(stagnant>=2500){fallback();return@LaunchedEffect}
        }
    }
}
