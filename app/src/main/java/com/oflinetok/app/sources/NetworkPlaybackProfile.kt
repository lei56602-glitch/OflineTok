package com.oflinetok.app.sources

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.oflinetok.app.ui.DecodeMode
import com.oflinetok.app.ui.effectiveDecodeMode

internal enum class NetworkEngine(val label:String){Auto("自动选择"),Exo("ExoPlayer"),Vlc("VLC")}
internal enum class NetworkRender(val label:String){Surface("SurfaceView"),Texture("TextureView")}

internal data class NetworkPlaybackProfile(
    val engine:NetworkEngine=NetworkEngine.Auto,
    val decode:DecodeMode=DecodeMode.Auto,
    val render:NetworkRender=NetworkRender.Surface
){
    fun usesVlc(compatFirst:Boolean,fallback:Boolean):Boolean=when(engine){
        NetworkEngine.Exo->false
        NetworkEngine.Vlc->true
        NetworkEngine.Auto->compatFirst||fallback||decode!=DecodeMode.Auto
    }
    fun encode()="${engine.name}|${decode.name}|${render.name}"
    companion object{
        fun parse(value:String?):NetworkPlaybackProfile?=runCatching{
            val parts=requireNotNull(value).split('|')
            require(parts.size==3)
            NetworkPlaybackProfile(NetworkEngine.valueOf(parts[0]),DecodeMode.valueOf(parts[1]),NetworkRender.valueOf(parts[2]))
        }.getOrNull()
    }
}

/** Source-scoped network preferences never change the local player defaults. */
internal class NetworkPlaybackChoice(context:Context,sourceId:String,legacyIdentity:String){
    private val prefs=context.getSharedPreferences("network_playback_profile_v1",Context.MODE_PRIVATE)
    private val key="source:"+sourceId
    private val fallback=NetworkPlaybackProfile(decode=effectiveDecodeMode(context,legacyIdentity))
    var defaultProfile by mutableStateOf(fallback)
        private set
    var overrideProfile by mutableStateOf<NetworkPlaybackProfile?>(null)
        private set
    val profile get()=overrideProfile?:defaultProfile
    private fun refresh(){
        defaultProfile=NetworkPlaybackProfile.parse(prefs.getString("default",null))?:fallback
        overrideProfile=NetworkPlaybackProfile.parse(prefs.getString(key,null))
    }
    init{refresh()}
    fun select(profile:NetworkPlaybackProfile?){
        if(profile==null)prefs.edit().remove(key).apply()else prefs.edit().putString(key,profile.encode()).apply()
        refresh()
    }
    fun makeDefault(profile:NetworkPlaybackProfile){
        prefs.edit().putString("default",profile.encode()).remove(key).apply();refresh()
    }
}

@Composable
internal fun rememberNetworkPlaybackChoice(sourceId:String,legacyIdentity:String):NetworkPlaybackChoice{
    val context=LocalContext.current
    return remember(context.applicationContext,sourceId,legacyIdentity){NetworkPlaybackChoice(context.applicationContext,sourceId,legacyIdentity)}
}

/** Explicit Exo software/hardware selection applies to video codecs only; audio decoding is unchanged. */
internal fun networkRenderers(context:Context,decode:DecodeMode):DefaultRenderersFactory{
    val factory=DefaultRenderersFactory(context).setEnableDecoderFallback(true)
    if(decode!=DecodeMode.Auto){
        factory.setMediaCodecSelector(MediaCodecSelector{mime,secure,tunneling->
            val decoders=MediaCodecSelector.DEFAULT.getDecoderInfos(mime,secure,tunneling)
            if(!MimeTypes.isVideo(mime))decoders
            else decoders.filter{if(decode==DecodeMode.Hardware)it.hardwareAccelerated else it.softwareOnly}
        })
    }
    return factory
}

@Composable
internal fun NetworkPlaybackDialog(choice:NetworkPlaybackChoice,actualEngine:String,onBeforeChange:()->Unit,onDismiss:()->Unit){
    var draft by remember(choice){mutableStateOf(choice.profile)}
    AlertDialog(onDismissRequest=onDismiss,title={Text("播放设置")},text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("当前内核：$actualEngine",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            NetworkSettingRow("播放内核",draft.engine.label,NetworkEngine.entries.map{it.label}){index->draft=draft.copy(engine=NetworkEngine.entries[index])}
            HorizontalDivider()
            NetworkSettingRow("解码方式",when(draft.decode){DecodeMode.Auto->"自动选择";DecodeMode.Hardware->"硬件解码";DecodeMode.Software->"软件解码"},
                listOf("自动选择","硬件解码","软件解码")){index->draft=draft.copy(decode=DecodeMode.entries[index])}
            HorizontalDivider()
            NetworkSettingRow("渲染方式",draft.render.label,NetworkRender.entries.map{it.label}){index->draft=draft.copy(render=NetworkRender.entries[index])}
            HorizontalDivider()
            TextButton(onClick={onBeforeChange();choice.makeDefault(draft);onDismiss()}){Text("设为默认播放设置")}
            TextButton(onClick={onBeforeChange();choice.select(null);onDismiss()}){Text("此播放源跟随默认")}
        }
    },confirmButton={TextButton(onClick={if(draft!=choice.profile)onBeforeChange();choice.select(draft);onDismiss()}){Text("应用到此播放源")}},
        dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable
private fun NetworkSettingRow(title:String,value:String,labels:List<String>,onSelect:(Int)->Unit){
    var expanded by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(title,modifier=Modifier.weight(1f))
        Box{
            TextButton(onClick={expanded=true}){Text(value);Icon(Icons.Filled.ArrowDropDown,null)}
            DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                labels.forEachIndexed{index,label->
                    DropdownMenuItem(text={Text(if(label==value)"✓  $label"else label)},onClick={expanded=false;onSelect(index)})
                }
            }
        }
    }
}
