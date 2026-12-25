package com.oflinetok.app.ui

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Legacy containers use VLC first; every other video tries Media3 first. */
internal val COMPAT_FIRST = setOf(
    "avi", "wmv", "asf", "rm", "rmvb", "mpg", "mpeg", "mpe", "vob", "flv",
    "f4v", "divx", "xvid", "mxf", "dv", "gxf", "m1v", "m2v", "ogv", "nut",
    "amv", "nsv", "roq", "y4m", "ps", "m2p", "h264", "h265", "hevc", "avc", "ts", "mts", "m2ts", "m2t",
)
internal interface PlaybackTimeline {
    val duration: Long
    val currentPosition: Long
    fun seekTo(position: Long)
}
internal class ExoTimeline(private val player: ExoPlayer) : PlaybackTimeline {
    override val duration get() = player.duration
    override val currentPosition get() = player.currentPosition
    override fun seekTo(position: Long) { player.seekTo(position) }
}

/** Reuse the native engine across pages; individual players and descriptors are released on exit. */
private object SharedVlcEngine{
    @Volatile private var instance:LibVLC?=null
    fun get(context:Context):LibVLC=instance?:synchronized(this){
        instance?:LibVLC(context.applicationContext,arrayListOf("--no-video-title-show")).also{instance=it}
    }
}

/** All per-media VLC resources, including the descriptor, are owned by one current page. */
internal class VlcPlayback(private val context: Context, private val uri: Uri, secureDescriptor: ParcelFileDescriptor? = null, private val loop: Boolean = true,
    private val decodeMode:DecodeMode=DecodeMode.Software, private val headers:Map<String,String> = emptyMap()) : PlaybackTimeline {
    private val lib = SharedVlcEngine.get(context)
    private val player = MediaPlayer(lib)
    private var descriptor: ParcelFileDescriptor? = null
    private var released = false
    private var attached = false
    private var wantedPlaying = false
    private var failed = false
    private var resumeAt = 0L
    private var playbackRate = 1f
    private var displayMode = "原始比例"
     private val local=uri.scheme=="file"||uri.scheme=="content"||secureDescriptor!=null
    init {
        try{
            descriptor=secureDescriptor?:if(uri.scheme=="content")requireNotNull(context.contentResolver.openFileDescriptor(uri,"r"))else null
            configureMedia(hardware=decodeMode==DecodeMode.Hardware)
        }catch(e:Throwable){release();throw e}
    }

    private fun configureMedia(hardware:Boolean){
        val fd=descriptor
        val media=when{
            fd!=null->Media(lib,fd.fileDescriptor)
            uri.scheme in setOf("http","https","rtsp","rtsps","rtmp","rtmps")->Media(lib,uri)
            else->{require(uri.scheme=="file");Media(lib,requireNotNull(uri.path))}
        }
        try{
            // Explicit hardware choice follows VLC's hardware-acceleration mode. The automatic
            // compatibility path uses software; don't force the failing device codec into it.
            media.setHWDecoderEnabled(hardware,hardware)
            // Avoid starving hardware decoders that need preroll; retain VLC's own HW buffer.
            if(local&&!hardware)media.addOption(":file-caching=300")
            if(loop)media.addOption(":input-repeat=-1")
            if(uri.scheme=="http"||uri.scheme=="https"){
                headers.entries.firstOrNull{it.key.equals("User-Agent",true)&&it.value.isNotBlank()}?.let{media.addOption(":http-user-agent="+it.value)}
                headers.entries.firstOrNull{it.key.equals("Referer",true)&&it.value.isNotBlank()}?.let{media.addOption(":http-referrer="+it.value)}
                headers.entries.firstOrNull{it.key.equals("Cookie",true)&&it.value.isNotBlank()}?.let{media.addOption(":http-cookie="+it.value)}
            }
            player.setMedia(media)
        }finally{media.release()}
    }

    companion object{
        fun prewarm(context:Context){SharedVlcEngine.get(context)}
    }

    override val duration: Long get() = if (released) 0L else player.length.coerceAtLeast(0L)
    override val currentPosition: Long get() = if (released) 0L else player.time.coerceAtLeast(0L)
    override fun seekTo(position: Long) {
        if (!released && player.isSeekable) player.setTime(position.coerceIn(0L, duration))
    }

    fun resumeFrom(position: Long) { resumeAt = position.coerceAtLeast(0) }
    fun setPlaybackRate(rate: Float) {
        playbackRate = rate
        if (!released) runCatching { player.setRate(rate) }
    }
    fun setDisplayMode(mode: String) {
        displayMode = mode
        if (!released && attached) runCatching {
            player.setVideoScale(when(mode) {
                "铺满" -> MediaPlayer.ScaleType.SURFACE_FILL
                "裁剪填充" -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
                else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
            })
        }
    }

    fun observe(onReady: () -> Unit, onFailure: () -> Unit, onAspect: (Float) -> Unit, onEnded: () -> Unit = {}) {
        if (released) return
        player.setEventListener { event ->
            if (released) return@setEventListener
            when (event.type) {
                MediaPlayer.Event.Vout, MediaPlayer.Event.Playing, MediaPlayer.Event.SeekableChanged -> {
                    if (resumeAt > 0L && player.isSeekable && duration > 0L) {
                        val target = resumeAt; resumeAt = 0L; seekTo(target)
                    }
                    if (event.type == MediaPlayer.Event.Playing) setPlaybackRate(playbackRate)
                    val track = player.currentVideoTrack
                    if (track != null && track.width > 0 && track.height > 0) {
                        val sar = if (track.sarDen > 0 && track.sarNum > 0) track.sarNum.toFloat() / track.sarDen else 1f
                        onAspect(track.width * sar / track.height)
                        onReady()
                    } else if (event.type == MediaPlayer.Event.Vout) onReady()
                }
                MediaPlayer.Event.EncounteredError -> { failed=true;onFailure() }
                MediaPlayer.Event.EndReached -> if (!loop) onEnded() else if (wantedPlaying && !failed) {
                    // Most media loop using input-repeat. Restart if the demuxer reports EOF.
                    player.stop()
                    player.play()
                }
            }
        }
    }
    fun attach(layout: VLCVideoLayout,textureView:Boolean=false) {
        if (released || attached) return
        player.attachViews(layout, null, true, textureView)
        attached = true
        setDisplayMode(displayMode)
        if (wantedPlaying && !failed) player.play()
    }
    fun detach() {
        if (released || !attached) return
        player.pause()
        player.detachViews()
        attached = false
    }
    fun setPlaying(playing: Boolean) {
        wantedPlaying = playing
        if (released || !attached || failed) return
        if (playing) player.play() else player.pause()
    }
    fun release() {
        if (released) return
        released = true
        runCatching { player.setEventListener(null) }
        runCatching { player.stop() }
        if (attached) runCatching { player.detachViews() }
        runCatching { player.release() }
        runCatching { descriptor?.close() }
    }
}

@Composable
internal fun VlcSurface(playback: VlcPlayback, modifier: Modifier = Modifier, textureView:Boolean=false, onView: (android.view.View) -> Unit = {}) {
    key(playback,textureView){
        AndroidView(
            factory = { context -> VLCVideoLayout(context).also { playback.attach(it,textureView); onView(it) } },
            onRelease = { playback.detach() },
            modifier = modifier,
        )
    }
}
