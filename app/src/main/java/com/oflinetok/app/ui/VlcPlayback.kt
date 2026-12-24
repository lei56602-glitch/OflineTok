package com.oflinetok.app.ui

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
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
    "amv", "nsv", "roq", "y4m", "ps", "m2p", "h264", "h265", "hevc", "avc", "mts", "m2ts", "m2t",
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
internal class VlcPlayback(private val context: Context, private val uri: Uri, secureDescriptor: ParcelFileDescriptor? = null, private val loop: Boolean = true) : PlaybackTimeline {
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
    private var softwareRetry=false
    private val main=android.os.Handler(android.os.Looper.getMainLooper())
    private val local=uri.scheme=="file"||uri.scheme=="content"||secureDescriptor!=null
    init {
        try{
            descriptor=secureDescriptor?:if(uri.scheme=="content")requireNotNull(context.contentResolver.openFileDescriptor(uri,"r"))else null
            configureMedia(hardware=true)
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
            // Prefer MediaCodec without forcing hardware on unsupported devices.
            media.setHWDecoderEnabled(hardware,false)
            // Keep local startup buffers short; do not use a local-file buffer for network streams.
            if(local)media.addOption(":file-caching=200")
            if(loop)media.addOption(":input-repeat=-1")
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
                MediaPlayer.Event.EncounteredError -> {
                    if(!softwareRetry){
                        softwareRetry=true
                        val position=maxOf(resumeAt,currentPosition)
                        main.post{
                            if(!released){
                                try{
                                    player.stop();configureMedia(hardware=false);resumeAt=position
                                    if(attached&&wantedPlaying)player.play()
                                }catch(_:Throwable){failed=true;onFailure()}
                            }
                        }
                    }else{failed=true;onFailure()}
                }
                MediaPlayer.Event.EndReached -> if (!loop) onEnded() else if (wantedPlaying && !failed) {
                    // Most media loop using input-repeat. Restart if the demuxer reports EOF.
                    player.stop()
                    player.play()
                }
            }
        }
    }
    fun attach(layout: VLCVideoLayout) {
        if (released || attached) return
        player.attachViews(layout, null, true, false)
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
internal fun VlcSurface(playback: VlcPlayback, modifier: Modifier = Modifier, onView: (android.view.View) -> Unit = {}) {
    AndroidView(
        factory = { context -> VLCVideoLayout(context).also { playback.attach(it); onView(it) } },
        onRelease = { playback.detach() },
        modifier = modifier,
    )
}
