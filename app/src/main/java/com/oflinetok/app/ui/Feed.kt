package com.oflinetok.app.ui

import android.view.ViewGroup
import android.view.View
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.abs
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.media3.common.VideoSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.oflinetok.app.data.VideoItem
import com.oflinetok.app.data.VideoMeta
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val overlayText = TextStyle(
    color = Color.White,
    shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 6f),
)

/** The endless, shuffled Home feed: all videos ("推荐") or the saved tag/folder filter. */
@Composable
fun HomeFeed(
    vm: AppViewModel, active: Boolean, controlsVisible: Boolean, landscape: Boolean,
    onToggleControls: () -> Unit, onToggleLandscape: () -> Unit,
) {
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val videos by vm.videos.collectAsStateWithLifecycle()
    val visibleVideos by vm.visibleVideos.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val filter by vm.feedFilter.collectAsStateWithLifecycle()
    val filterActive by vm.filterActive.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    val allFolders by vm.allFolders.collectAsStateWithLifecycle()
    val allAiTags by vm.allAiTags.collectAsStateWithLifecycle()
    val homeAiTags by vm.aiTags.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }

    val topBar: @Composable BoxScope.() -> Unit = {
        HomeTabs(
            filter = filter,
            filterActive = filterActive,
            onForYou = { if (filterActive) vm.setFilterActive(false) else vm.reshuffle() },
            onFilterTab = {
                // First tap switches to the saved filter; tapping it again (or with none saved) edits it.
                if (filterActive || filter.isEmpty) picking = true else vm.setFilterActive(true)
            },
            modifier = Modifier.align(Alignment.Center),
        )
        IconButton(onClick = vm::reshuffle, modifier = Modifier.align(Alignment.CenterEnd)) {
            Icon(Icons.Filled.Shuffle, "随机播放", tint = Color.White)
        }
    }

    when {
        !loaded -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        videos.isEmpty() -> EmptyMessage(
            "未找到视频",
            "拍摄或下载视频后返回，系统会自动识别。",
        )
        vm.mainFeed.isEmpty() -> Box(Modifier.fillMaxSize()) {
            // The filter matches nothing (e.g. its tags were removed), or every video is hidden.
            EmptyMessage(
                "暂无可播放视频",
                if (filterActive) "没有符合 ${filter.label()} 的视频，点击上方修改筛选。"
                else "所有视频已隐藏，请在我的 → 隐藏中查看。",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(52.dp)
                    .padding(horizontal = 4.dp),
                content = topBar,
            )
        }
        else -> key(vm.feedVersion) {
            VideoFeed(
                vm = vm,
                items = vm.mainFeed,
                initialPage = vm.mainFeedPage.coerceAtMost(vm.mainFeed.lastIndex),
                active = active && !picking,
                controlsVisible = controlsVisible, landscape = landscape,
                onToggleControls = onToggleControls, onToggleLandscape = onToggleLandscape,
                onPageSettled = { page, count ->
                    vm.mainFeedPage = page
                    vm.mainFeed.getOrNull(page)?.let(vm::rememberHomeVideo)
                    vm.extendMainFeed(page, count)
                },
                topBar = topBar,
            )
        }
    }

    if (picking) {
        FeedFilterSheet(
            current = filter,
            allTags = allTags,
            allAiTags = allAiTags,
            allFolders = allFolders,
            videos = visibleVideos,
            meta = meta,
            aiTags = homeAiTags,
            onApply = {
                vm.applyFeedFilter(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

/** TikTok-style "For You | #cats" switch at the top of Home. */
@Composable
private fun HomeTabs(
    filter: FeedFilter,
    filterActive: Boolean,
    onForYou: () -> Unit,
    onFilterTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.padding(horizontal = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HomeTab("推荐", selected = !filterActive, onClick = onForYou)
        Text("|", style = overlayText.copy(color = Color.White.copy(alpha = 0.4f), fontSize = 16.sp))
        HomeTab(filter.label(), selected = filterActive, onClick = onFilterTab, dropdown = true)
    }
}

@Composable
private fun HomeTab(label: String, selected: Boolean, onClick: () -> Unit, dropdown: Boolean = false) {
    Column(
        Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val color = if (selected) Color.White else Color.White.copy(alpha = 0.6f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = overlayText.copy(
                    color = color,
                    fontSize = 17.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 140.dp),
            )
            if (dropdown) {
                Icon(Icons.Filled.ArrowDropDown, "选择筛选条件", tint = color, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier
                .size(width = 24.dp, height = 2.dp)
                .background(if (selected) Color.White else Color.Transparent),
        )
    }
}

/** A finite feed opened from search, a tag, or the library. Shown above everything else. */
@Composable
fun OpenedFeed(
    vm: AppViewModel, request: FeedRequest, controlsVisible: Boolean, landscape: Boolean,
    onToggleControls: () -> Unit, onToggleLandscape: () -> Unit,
    onBack: () -> Unit = vm::closeFeed,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        key(request) {
            VideoFeed(
                vm = vm,
                items = request.items,
                initialPage = request.startIndex,
                active = true,
                controlsVisible = controlsVisible, landscape = landscape,
                onToggleControls = onToggleControls, onToggleLandscape = onToggleLandscape,
                showHidden = request.showHidden,
                onPageSettled = { _, _ -> },
            ) {
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color.White)
                }
                Text(
                    request.title,
                    style = overlayText.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 56.dp),
                )
            }
        }
    }
}

@Composable
private fun VideoFeed(
    vm: AppViewModel,
    items: List<VideoItem>,
    initialPage: Int,
    active: Boolean,
    onPageSettled: (page: Int, count: Int) -> Unit,
    showHidden: Boolean = false,
    controlsVisible: Boolean,
    landscape: Boolean,
    onToggleControls: () -> Unit,
    onToggleLandscape: () -> Unit,
    topBar: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    val aiTags by vm.aiTags.collectAsStateWithLifecycle()
    var aiTagMenu by remember { mutableStateOf<Pair<VideoItem, String>?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val manageFile = LocalVideoFileActions.current
    // Blocked videos drop out at once (and come back in place on Undo). items.size is a key so the
    // growing Home feed is re-read when new rounds are appended.
    val shown = remember(items, items.size, meta, showHidden) {
        if (showHidden) items.toList() else items.filter { meta[it.id]?.blocked != true }
    }
    val shownCount by rememberUpdatedState(shown.size)

    val player = remember {
        ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE }
    }
    var loadedVideo by remember { mutableStateOf<VideoItem?>(null) }
    DisposableEffect(player) { onDispose {
        loadedVideo?.let { video -> runCatching { vm.savePlaybackPosition(video, player.currentPosition, player.duration) } }
        player.release()
    } }

    // Pages are tracked so a newly settled page never inherits the previous page's state.
    var loadedPage by remember { mutableIntStateOf(-1) }
    var renderedPage by remember { mutableIntStateOf(-1) }
    var errorPage by remember { mutableIntStateOf(-1) }
    var videoAspect by remember { mutableFloatStateOf(0f) }
    var compatPage by remember { mutableIntStateOf(-1) }
    var compatReady by remember { mutableStateOf(false) }
    var compatFailed by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoAspect = if (videoSize.height > 0)
                    videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                else 0f
            }

            override fun onRenderedFirstFrame() {
                renderedPage = loadedPage
            }

            override fun onPlayerError(error: PlaybackException) {
                if (loadedPage >= 0) compatPage = loadedPage
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    val pagerState = rememberPagerState(initialPage.coerceAtLeast(0)) { shown.size }
    val settledPage = pagerState.settledPage
    val current = shown.getOrNull(settledPage)
    var userPaused by remember { mutableStateOf(false) }
    val settings = remember { context.getSharedPreferences("player_settings", android.content.Context.MODE_PRIVATE) }
    var speed by remember { mutableFloatStateOf(settings.getFloat("speed", 1f)) }
    var aspectMode by remember { mutableStateOf(settings.getString("aspect", "原始比例") ?: "原始比例") }
    var tagEditorFor by remember { mutableStateOf<VideoItem?>(null) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { onPageSettled(it, shownCount) }
    }

    LaunchedEffect(settledPage, current?.id) {
        loadedVideo?.let { video -> vm.savePlaybackPosition(video, player.currentPosition, player.duration) }
        loadedVideo = null
        userPaused = false
        loadedPage = settledPage
        renderedPage = -1
        errorPage = -1
        videoAspect = 0f
        compatReady = false
        compatFailed = false
        compatPage = -1
        if (current != null) {
            if (current.fileName.substringAfterLast('.').lowercase() in COMPAT_FIRST) {
                player.stop()
                compatPage = settledPage
            } else {
                loadedVideo = current
                player.setMediaItem(MediaItem.fromUri(current.uri), vm.resumePosition(current))
                player.prepare()
            }
        } else {
            player.stop()
        }
    }

    val useCompat = current != null && compatPage == settledPage && loadedPage == settledPage
    val compatible = remember(useCompat, current?.id, current?.uri) {
        if (useCompat && current != null) runCatching { VlcPlayback(context, current.uri).apply { resumeFrom(vm.resumePosition(current)) } }.getOrNull() else null
    }
    DisposableEffect(compatible) {
        onDispose {
            if (compatible != null && current != null) {
                runCatching { vm.savePlaybackPosition(current, compatible.currentPosition, compatible.duration) }
                compatible.release()
            }
        }
    }
    LaunchedEffect(useCompat, compatible) {
        if (useCompat) {
            player.stop()
            compatReady = false
            compatFailed = compatible == null
            compatible?.observe(
                onReady = { compatReady = true },
                onFailure = { compatFailed = true },
                onAspect = { videoAspect = it },
            )
        }
    }
    LaunchedEffect(speed, aspectMode, compatible) {
        player.setPlaybackSpeed(speed)
        compatible?.setPlaybackRate(speed)
        compatible?.setDisplayMode(aspectMode)
        settings.edit().putFloat("speed", speed).putString("aspect", aspectMode).apply()
    }
    val exoTimeline = remember(player) { ExoTimeline(player) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(active, resumed, userPaused, tagEditorFor, useCompat, compatible, compatFailed) {
        val playing = active && resumed && !userPaused && tagEditorFor == null
        player.playWhenReady = playing && !useCompat
        compatible?.setPlaying(playing && !compatFailed)
    }

    LaunchedEffect(current?.id, active, resumed, useCompat, compatible) {
        if (current != null && active && resumed) {
            vm.markPlayed(current)
            val timeline = if (useCompat) compatible else exoTimeline
            while (timeline != null) {
                delay(2000)
                if (useCompat || loadedVideo?.id == current.id)
                    vm.savePlaybackPosition(current, timeline.currentPosition, timeline.duration)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { page -> "$page-${shown.getOrNull(page)?.id}" },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = shown.getOrNull(page) ?: return@VerticalPager
            val isCurrent = page == settledPage
            VideoPage(
                item = item,
                meta = meta[item.id] ?: VideoMeta(),
                player = if (isCurrent && !useCompat) player else null,
                compatible = if (isCurrent && useCompat) compatible else null,
                timeline = if (!isCurrent) null else if (useCompat) compatible else exoTimeline,
                firstFrameRendered = isCurrent && if (useCompat) compatReady else renderedPage == page,
                playError = isCurrent && if (useCompat) compatFailed else errorPage == page,
                paused = isCurrent && userPaused,
                onTogglePause = { userPaused = !userPaused },
                speed = speed, onSpeed = { speed = it },
                aspectMode = aspectMode, onAspectMode = { aspectMode = it },
                onLike = { vm.toggleLike(item.id) },
                controlsVisible = controlsVisible,
                landscape = landscape,
                videoAspect = if (isCurrent) videoAspect else 0f,
                onToggleControls = onToggleControls,
                onToggleLandscape = onToggleLandscape,
                onFavorite = { vm.toggleFavorite(item.id) },
                onEditTags = { tagEditorFor = item },
                aiTags = aiTags[item.id].orEmpty(),
                onAiTagClick = { tag -> aiTagMenu = item to tag },
                onShare = { shareVideo(context, item) },
                onManageFile = { manageFile(item) },
                onToggleBlocked = {
                    val nowBlocked = !(meta[item.id]?.blocked ?: false)
                    vm.setBlocked(item.id, nowBlocked)
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        val result = snackbar.showSnackbar(
                            message = if (nowBlocked) "已隐藏视频，可在我的 → 隐藏中查看。" else "视频已恢复显示。",
                            actionLabel = "撤销",
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) vm.setBlocked(item.id, !nowBlocked)
                    }
                },
                onTagClick = { tag ->
                    val tagged = vm.visibleVideos.value.filter { tag in vm.allTagsOf(it.id) }.shuffled()
                    vm.openFeed("#$tag", tagged, 0)
                },
            )
        }

        if (controlsVisible) Box(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)))
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 4.dp),
            content = topBar,
        )

        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = 96.dp),
        )
    }

    tagEditorFor?.let { item ->
        TagEditorDialog(
            meta = meta[item.id] ?: VideoMeta(),
            allTags = allTags,
            onAdd = { vm.addTag(item.id, it) },
            onRemove = { vm.removeTag(item.id, it) },
            onDismiss = { tagEditorFor = null },
            aiTags = aiTags[item.id].orEmpty(),
            onConfirmAi = { vm.confirmAiTag(item.id, it) },
            onRejectAi = { vm.rejectAiTag(item.id, it) },
        )
    }

    aiTagMenu?.let { (item, tag) ->
        AiTagDialog(
            tag = tag,
            onRight = { vm.confirmAiTag(item.id, tag) },
            onWrong = { vm.rejectAiTag(item.id, tag) },
            onNever = { vm.setNeverAiTag(tag, true) },
            onShowAll = {
                val tagged = vm.visibleVideos.value.filter { tag in vm.allTagsOf(it.id) }.shuffled()
                vm.openFeed("\u2728 #$tag", tagged, 0)
            },
            onDismiss = { aiTagMenu = null },
        )
    }
}

@Composable
private fun VideoPage(
    item: VideoItem,
    meta: VideoMeta,
    player: ExoPlayer?,
    compatible: VlcPlayback?,
    timeline: PlaybackTimeline?,
    firstFrameRendered: Boolean,
    playError: Boolean,
    paused: Boolean,
    onTogglePause: () -> Unit,
    speed: Float,
    onSpeed: (Float) -> Unit,
    aspectMode: String,
    onAspectMode: (String) -> Unit,
    onLike: () -> Unit,
    controlsVisible: Boolean,
    landscape: Boolean,
    videoAspect: Float,
    onToggleControls: () -> Unit,
    onToggleLandscape: () -> Unit,
    onFavorite: () -> Unit,
    onEditTags: () -> Unit,
    aiTags: List<String>,
    onAiTagClick: (String) -> Unit,
    onShare: () -> Unit,
    onManageFile: () -> Unit,
    onToggleBlocked: () -> Unit,
    onTagClick: (String) -> Unit,
) {
    val toggleControls by rememberUpdatedState(onToggleControls)
    val togglePause by rememberUpdatedState(onTogglePause)
    var scrubPosition by remember(item.id) { mutableStateOf<Long?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controls = remember(context) { ScreenControls(context) }
    var adjustment by remember { mutableStateOf<String?>(null) }
    var adjustmentTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(adjustmentTick) { if (adjustment != null) { delay(1000); adjustment = null } }
    var playbackMenu by remember { mutableStateOf(false) }
    var surfaceRoot by remember(item.id) { mutableStateOf<View?>(null) }
    var capturing by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val screenHeight = maxHeight
        val screenWidth = maxWidth
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        this.player = player
                    }
                },
                update = { it.player = player; surfaceRoot = it; it.resizeMode = when(aspectMode) {
                    "铺满" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    "裁剪填充" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                } },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (compatible != null) VlcSurface(compatible, Modifier.fillMaxSize(), onView = { surfaceRoot = it })

        // Thumbnail covers the player until the first frame is drawn, so swipes never flash black.
        if (!firstFrameRendered) {
            AsyncImage(
                model = item.uri,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (timeline != null) Box(
            Modifier.fillMaxSize()
                .pointerInput(item.id, timeline) {
                    detectTapGestures(
                        onTap = { toggleControls() },
                        onDoubleTap = { togglePause() },
                    )
                }
                .pointerInput(item.id, timeline) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val side = when {
                            down.position.x < size.width * .16f -> -1
                            down.position.x > size.width * .84f -> 1
                            else -> 0
                        }
                        if (side == 0) return@awaitEachGesture
                        var claimed = false
                        val initial = if (side < 0) controls.brightness() else controls.volume()
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed || (change.isConsumed && !claimed)) break
                            val delta = change.position - down.position
                            if (!claimed && abs(delta.x) > viewConfiguration.touchSlop && abs(delta.x) > abs(delta.y)) break
                            if (!claimed && abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) claimed = true
                            if (claimed) {
                                change.consume()
                                val value = (initial - delta.y / size.height * 1.6f).coerceIn(0f, 1f)
                                if (side < 0) controls.setBrightness(value) else controls.setVolume(value)
                                adjustment = (if (side < 0) "亮度 " else "音量 ") + (value * 100).roundToInt() + "%"
                                adjustmentTick++
                            }
                        }
                    }
                }
                .pointerInput(item.id, timeline) {
                    var startPosition = 0L
                    var accumulated = 0f
                    var length = 0L
                    detectHorizontalDragGestures(
                        onDragStart = {
                            length = timeline.duration.coerceAtLeast(0L)
                            startPosition = timeline.currentPosition
                            accumulated = 0f
                            if (length > 0L) scrubPosition = startPosition
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            if (length > 0L && size.width > 0) {
                                accumulated += amount
                                val range = minOf(length, 120_000L)
                                scrubPosition = (startPosition + (accumulated / size.width * range).toLong())
                                    .coerceIn(0L, length)
                            }
                        },
                        onDragEnd = {
                            scrubPosition?.let { timeline.seekTo(it) }
                            scrubPosition = null
                        },
                        onDragCancel = { scrubPosition = null },
                    )
                },
        )

        if (playError) {
            Text(
                "无法播放此视频",
                style = overlayText,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (paused) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "已暂停",
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(96.dp),
            )
        }

        // Bottom shade for legibility of the caption.
        if (controlsVisible && !landscape) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(220.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))),
        )

        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, end = 88.dp, bottom = 22.dp),
        ) {
            item.folder?.let {
                Text("@$it", style = overlayText.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp))
                Spacer(Modifier.height(4.dp))
            }
            Text(
                item.name,
                style = overlayText.copy(fontSize = 14.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.tags.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta.tags.sorted().take(6).forEach { tag ->
                        Text(
                            "#$tag",
                            style = overlayText.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
                            maxLines = 1,
                            modifier = Modifier.clickable { onTagClick(tag) },
                        )
                    }
                }
            }
            if (aiTags.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    aiTags.forEach { tag ->
                        Text(
                            "\u2728#$tag",
                            style = overlayText.copy(color = TokCyan, fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                            maxLines = 1,
                            modifier = Modifier.clickable { onAiTagClick(tag) },
                        )
                    }
                }
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 8.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            SideAction(
                icon = if (meta.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                tint = if (meta.liked) TokPink else Color.White,
                label = if (meta.liked) "已点赞" else "点赞",
                onClick = onLike,
            )
            SideAction(
                icon = if (meta.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                tint = if (meta.favorite) TokGold else Color.White,
                label = "收藏",
                onClick = onFavorite,
            )
            SideAction(
                icon = Icons.Filled.Tag,
                tint = if (meta.tags.isNotEmpty()) TokCyan else Color.White,
                label = if (meta.tags.isEmpty()) "标签" else "${meta.tags.size} 个标签",
                onClick = onEditTags,
            )
            MoreActions(blocked = meta.blocked, onShare = onShare, onToggleBlocked = onToggleBlocked, onManageFile = onManageFile)
        }

        }
        if (controlsVisible && timeline != null) {
            SeekBar(player = timeline, modifier = Modifier.align(Alignment.BottomCenter))
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 56.dp, end = 8.dp)) {
                IconButton(onClick = { playbackMenu = true }) {
                    Icon(Icons.Filled.Settings, "播放设置", tint = Color.White)
                }
                DropdownMenu(expanded = playbackMenu, onDismissRequest = { playbackMenu = false }) {
                    Text("播放速度", modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium)
                    listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f).forEach { rate ->
                        DropdownMenuItem(text = { Text((if (speed == rate) "✓ " else "") + rate + " 倍") },
                            onClick = { onSpeed(rate); playbackMenu = false })
                    }
                    Text("画面比例", modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium)
                    listOf("原始比例", "铺满", "裁剪填充").forEach { mode ->
                        DropdownMenuItem(text = { Text((if (aspectMode == mode) "✓ " else "") + mode) },
                            onClick = { onAspectMode(mode); playbackMenu = false })
                    }
                    DropdownMenuItem(text = { Text("截帧保存图片") }, enabled = !capturing, onClick = {
                        playbackMenu = false
                        capturing = true
                        val root = surfaceRoot
                        val position = timeline.currentPosition
                        scope.launch {
                            val ok = captureVideoFrame(context, root, item, position)
                            capturing = false
                            android.widget.Toast.makeText(context, if (ok) "截图已保存到图片相册" else "此视频暂无法截帧", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    })
                }
            }
        }
        adjustment?.let { text ->
            Text(text, style = overlayText.copy(fontSize = 20.sp),
                modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = .75f), RoundedCornerShape(8.dp)).padding(12.dp))
        }
        // The exit control must remain available in immersive landscape, independently of other chrome.
        if ((landscape && (timeline != null || playError)) ||
            (controlsVisible && timeline != null && (videoAspect > 1.05f || (compatible != null && videoAspect <= 0f)))) {
                val buttonOffset = if (landscape) 0.dp else
                    ((screenHeight + screenWidth / videoAspect.coerceAtLeast(1.0f)) / 2 - 4.dp)
                        .coerceIn(0.dp, (screenHeight - 48.dp).coerceAtLeast(0.dp))
                IconButton(
                    onClick = onToggleLandscape,
                    modifier = if (landscape) Modifier.align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 28.dp)
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                        else Modifier.align(Alignment.TopCenter).offset(y = buttonOffset),
                ) {
                    Icon(
                        if (landscape) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        if (landscape) "返回竖屏" else "横屏全屏",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
        }
        scrubPosition?.let { position ->
            Text(
                "${formatDuration(position)} / ${formatDuration(timeline?.duration?.coerceAtLeast(0L) ?: 0L)}",
                modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp)).padding(12.dp),
                style = overlayText.copy(fontSize = 18.sp),
            )
        }
    }
}

/** What to do with an AI tag the user tapped. */
@Composable
private fun AiTagDialog(
    tag: String,
    onRight: () -> Unit,
    onWrong: () -> Unit,
    onNever: () -> Unit,
    onShowAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    fun then(action: () -> Unit): () -> Unit = {
        action()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("\u2728 #$tag") },
        text = {
            Column {
                Text(
                    "此标签由 AI 添加，与手动标签分开保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = then(onRight)) { Text("正确，设为我的标签") }
                TextButton(onClick = then(onWrong)) { Text("此视频标签不正确") }
                TextButton(onClick = then(onNever)) { Text("不再推荐 #$tag") }
                TextButton(onClick = then(onShowAll)) { Text("查看带有 #$tag 的所有视频") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** The ⋮ button: Share and "不再显示此视频". */
@Composable
private fun MoreActions(blocked: Boolean, onShare: () -> Unit, onToggleBlocked: () -> Unit, onManageFile: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SideAction(icon = Icons.Filled.MoreVert, tint = Color.White, label = "更多", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("重命名／彻底删除") }, onClick = { open = false; onManageFile() })
            DropdownMenuItem(
                text = { Text("分享") },
                leadingIcon = { Icon(Icons.Filled.Share, null) },
                onClick = {
                    open = false
                    onShare()
                },
            )
            DropdownMenuItem(
                text = { Text(if (blocked) "恢复显示此视频" else "不再显示此视频") },
                leadingIcon = {
                    Icon(if (blocked) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, null)
                },
                onClick = {
                    open = false
                    onToggleBlocked()
                },
            )
        }
    }
}

@Composable
private fun SideAction(icon: ImageVector, tint: Color, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(52.dp)) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(38.dp))
        }
        Text(label, style = overlayText.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** The heart that pops where the user double-tapped. */
@Composable
private fun BurstHeart(at: Offset) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(750)) }
    val p = progress.value
    if (p >= 1f) return
    val sizePx = with(LocalDensity.current) { 110.dp.toPx() }
    Icon(
        Icons.Filled.Favorite,
        contentDescription = null,
        tint = TokPink,
        modifier = Modifier
            .offset { IntOffset((at.x - sizePx / 2).roundToInt(), (at.y - sizePx / 2 - p * 120).roundToInt()) }
            .size(110.dp)
            .scale(if (p < 0.2f) 0.6f + p * 3f else 1.2f)
            .alpha(if (p < 0.6f) 1f else (1f - p) / 0.4f),
    )
}

/** Thin progress bar at the bottom; drag or tap on it to seek. */
@Composable
private fun SeekBar(player: PlaybackTimeline, modifier: Modifier = Modifier) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            delay(100)
        }
    }

    val fraction = when {
        dragging -> dragFraction
        duration > 0 -> (position.toFloat() / duration).coerceIn(0f, 1f)
        else -> 0f
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(20.dp)
            .pointerInput(player) {
                detectTapGestures { pos ->
                    if (duration > 0) player.seekTo((pos.x / size.width * duration).toLong())
                }
            }
            .pointerInput(player) {
                detectHorizontalDragGestures(
                    onDragStart = { pos ->
                        dragging = true
                        dragFraction = (pos.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        if (duration > 0) player.seekTo((dragFraction * duration).toLong())
                        scope.launch {
                            delay(150)
                            dragging = false
                        }
                    },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
        contentAlignment = Alignment.BottomStart,
    ) {
        val barHeight = if (dragging) 5.dp else 2.dp
        Box(
            Modifier
                .fillMaxWidth()
                .height(barHeight)
                .background(Color.White.copy(alpha = 0.25f)),
        )
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(barHeight)
                .background(Color.White.copy(alpha = if (dragging) 1f else 0.8f)),
        )
    }
}

@Composable
fun EmptyMessage(title: String, body: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            action()
        }
    }
}
