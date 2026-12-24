package com.oflinetok.app.ui

import kotlinx.coroutines.delay
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.os.Build
import com.oflinetok.app.gallery.hasPhotoPermission
import com.oflinetok.app.sources.SourceScreen
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.CompositionLocalProvider
import com.oflinetok.app.vault.VaultHost
import com.oflinetok.app.vault.ImportSource
import com.oflinetok.app.vault.LocalVaultImport
import kotlinx.coroutines.withContext
import com.oflinetok.app.data.ExternalVideoRequest
import com.oflinetok.app.data.readExternalVideo
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PhotoLibrary
import com.oflinetok.app.gallery.GalleryScreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.oflinetok.app.data.VideoRepository

private enum class Tab(val label: String, val selected: ImageVector, val unselected: ImageVector) {
    Home("首页", Icons.Filled.Home, Icons.Outlined.Home),
    Videos("视频", Icons.Filled.List, Icons.Filled.List),
    Photos("图片", Icons.Filled.PhotoLibrary, Icons.Filled.PhotoLibrary),
    Search("播放源", Icons.Filled.LiveTv, Icons.Filled.LiveTv),
    Library("我的", Icons.Filled.Person, Icons.Outlined.Person),
}

@Composable
fun OflineTokRoot(
    vm: AppViewModel = viewModel(),
    updates: UpdateViewModel = viewModel(),
    externalRequest: ExternalVideoRequest? = null,
    onCloseExternal: () -> Unit = {},
) {
    val context = LocalContext.current
    LaunchedEffect(externalRequest) { if (externalRequest == null) updates.autoCheck() }
    if (updates.dialogOpen.collectAsStateWithLifecycle().value && externalRequest == null) UpdateDialog(updates)
    var permitted by remember { mutableStateOf(hasVideoPermission(context)) }
    var partialOnly by remember { mutableStateOf(hasPartialAccessOnly(context)) }
    var photoGranted by remember { mutableStateOf(hasPhotoPermission(context)) }
    var accessAttempted by rememberSaveable { mutableStateOf(context.getSharedPreferences("ui",0).getBoolean("media_access_requested",false)) }
    var allFilesPrompted by rememberSaveable{mutableStateOf(context.getSharedPreferences("ui",0).getBoolean("all_files_choice_v2",false))}
    fun rememberAllFilesChoice(){allFilesPrompted=true;context.getSharedPreferences("ui",0).edit().putBoolean("all_files_choice_v2",true).apply()}
    var mediaRevision by remember { mutableIntStateOf(0) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permitted = hasVideoPermission(context)
        partialOnly = hasPartialAccessOnly(context)
        photoGranted=hasPhotoPermission(context)
        accessAttempted=true
        context.getSharedPreferences("ui",0).edit().putBoolean("media_access_requested",true).apply()
        if (permitted) vm.load()
    }

    // Re-check on return: the user may have changed access in system settings.
    var allFiles by remember { mutableStateOf(VideoRepository.canScanAllFiles()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permitted = hasVideoPermission(context)
        partialOnly = hasPartialAccessOnly(context)
        // Just granted "All files access" in settings: search storage right away.
        photoGranted=hasPhotoPermission(context)
        val nowAllFiles = VideoRepository.canScanAllFiles()
        val gained = nowAllFiles && !allFiles
        allFiles = nowAllFiles
        if (permitted) {
            if(gained)vm.refreshAfterFileOperations() else vm.load()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flushExport() }

    vm.restoreMessage.collectAsStateWithLifecycle().value?.let { msg ->
        AlertDialog(
            onDismissRequest = vm::dismissRestoreMessage,
            title = { Text(msg.title) },
            text = { Text(msg.body) },
            confirmButton = { TextButton(onClick = vm::dismissRestoreMessage) { Text("确定") } },
        )
    }

    // MediaStore notifies the app when another app adds, removes or modifies a video.
    DisposableEffect(permitted){
        val resolver=context.contentResolver
        val observer=object:ContentObserver(Handler(Looper.getMainLooper())){
            override fun onChange(selfChange:Boolean){mediaRevision++}
        }
        val uri=if(Build.VERSION.SDK_INT>=29)MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val registered=permitted&&runCatching{resolver.registerContentObserver(uri,true,observer)}.isSuccess
        onDispose{if(registered)resolver.unregisterContentObserver(observer)}
    }
    LaunchedEffect(mediaRevision,permitted){
        if(permitted&&mediaRevision>0){delay(450);vm.refreshAfterFileOperations()}
    }
    // Do not start or index the retired AI search model.
    LaunchedEffect(Unit){vm.setAiTags(emptyMap())}
    val openedFeed by vm.openedFeed.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var externalError by remember(externalRequest) { mutableStateOf(false) }
    LaunchedEffect(externalRequest) {
        val request = externalRequest ?: return@LaunchedEffect
        tab = Tab.Videos
        val item = withContext(Dispatchers.IO) { readExternalVideo(context, request) }
        if (item == null) { externalError = true; return@LaunchedEffect }
        val known = vm.videos.value.firstOrNull { it.uri == item.uri || (item.absolutePath != null && it.absolutePath == item.absolutePath) }
        // Preserve the incoming granted URI, even if the gallery has another URI for the same file.
        val video = if (known != null && known.uri == item.uri) known else item
        vm.openFeed("外部视频", listOf(video), 0, showHidden = true, external = true)
    }

    var vaultOpen by remember { mutableStateOf(false) }
    var vaultSource by remember { mutableStateOf<ImportSource?>(null) }
    var photoViewerOpen by remember { mutableStateOf(false) }
    var sourceViewerOpen by remember { mutableStateOf(false) }
    var controlsHidden by remember { mutableStateOf(false) }
    var playbackHold by remember { mutableStateOf(false) }
    var playbackInteraction by remember { mutableIntStateOf(0) }
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var forcedLandscape by remember { mutableStateOf(false) }
    val activity = remember(context) {
        generateSequence(context) { current ->
            (current as? ContextWrapper)?.baseContext?.takeUnless { it === current }
        }.filterIsInstance<Activity>().firstOrNull()
    }
    val previousOrientation = remember(activity) { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    fun setLandscapeMode(enabled: Boolean) {
        activity?.requestedOrientation = if (enabled) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            previousOrientation
        }
        forcedLandscape = enabled
        controlsHidden = enabled
    }
    LaunchedEffect(tab, openedFeed) {
        if (forcedLandscape) setLandscapeMode(false)
        controlsHidden = openedFeed != null
        playbackHold=false
        if (tab != Tab.Photos) photoViewerOpen = false
        if (tab != Tab.Search) sourceViewerOpen = false
    }
    LaunchedEffect(openedFeed,controlsHidden,playbackHold,playbackInteraction){
        if(openedFeed!=null&&!controlsHidden&&!playbackHold){delay(3500);controlsHidden=true}
    }
    val immersive = openedFeed != null || controlsHidden || forcedLandscape || (tab == Tab.Photos && photoViewerOpen) || (tab == Tab.Search && sourceViewerOpen)
    DisposableEffect(activity, immersive) {
        val controller = activity?.let { WindowCompat.getInsetsController(it.window, it.window.decorView) }
        if (immersive) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (immersive) controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val toggleLandscape: () -> Unit = { setLandscapeMode(!forcedLandscape) }
    val closePlayback: () -> Unit = {
        if (forcedLandscape) setLandscapeMode(false)
        vm.closeFeed()
        if (externalRequest != null) onCloseExternal()
    }
    BackHandler(enabled = forcedLandscape || controlsHidden || openedFeed != null || tab != Tab.Home || externalRequest != null) {
        when {
            forcedLandscape -> setLandscapeMode(false)
            openedFeed != null || externalRequest != null -> closePlayback()
            controlsHidden -> controlsHidden = false
            else -> tab = Tab.Home
        }
    }

    CompositionLocalProvider(LocalVaultImport provides { source ->
        if (externalRequest == null) {
            if(forcedLandscape) setLandscapeMode(false)
            vm.closeFeed();vaultSource=source;vaultOpen=true
        }
    }) {
    VideoFileActions(vm) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!vaultOpen) Scaffold(
            containerColor = Color.Black,
            bottomBar = {
                if (!immersive && externalRequest == null) Surface(color=MediaBackground) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=8.dp,vertical=6.dp).background(MediaSurface,RoundedCornerShape(28.dp)).padding(4.dp),
                        horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
                    Tab.entries.forEach { t ->
                        val active=tab==t
                        val scale by animateFloatAsState(if(active)1f else .9f,spring(),label="navigation")
                        val tint by animateColorAsState(if(active)MediaAccent else MediaMuted,label="navTint")
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).clickable{
                            if(t==Tab.Home&&tab==Tab.Home)vm.reshuffle()
                            tab=t
                        }.padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Box(Modifier.width(48.dp).height(30.dp).graphicsLayer{scaleX=scale;scaleY=scale}
                                .background(if(active)Color(0xFF2C4652)else Color.Transparent,CircleShape),contentAlignment=Alignment.Center){
                                Icon(if(active)t.selected else t.unselected,t.label,tint=tint,modifier=Modifier.size(23.dp))
                            }
                            Text(t.label,color=tint,style=MaterialTheme.typography.labelSmall)
                        }
                    }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                if (externalRequest != null) {
                    if (!externalError && openedFeed == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正在打开视频…")
                    }
                } else if ((Build.VERSION.SDK_INT>=30&&!allFiles&&!allFilesPrompted) || (!accessAttempted && (!permitted || !photoGranted)) || (tab != Tab.Photos && tab != Tab.Search && !permitted)) {
                    PermissionScreen(onRequest = { rememberAllFilesChoice();launcher.launch(mediaPermissions) },
                        onAllFiles={rememberAllFilesChoice();openAllFilesAccessSettings(context)})
                } else {
                    val pageAlpha=remember(tab){Animatable(if(tab==Tab.Home)1f else .65f)}
                    LaunchedEffect(tab){pageAlpha.animateTo(1f,tween(180))}
                    Box(Modifier.fillMaxSize().graphicsLayer{alpha=pageAlpha.value}) { when (tab) {
                    Tab.Home -> HomeFeed(
                        vm, active = openedFeed == null,
                        controlsVisible = !controlsHidden, landscape = landscape,
                        onToggleControls = { controlsHidden = !controlsHidden },
                        onToggleLandscape = toggleLandscape,
                    )
                    Tab.Videos -> AllVideosScreen(vm)
                    Tab.Photos -> GalleryScreen(onViewerOpen = { photoViewerOpen = it })
                    Tab.Search -> SourceScreen(onViewerOpen={sourceViewerOpen=it},onOpenSecurity={tab=Tab.Library;vaultSource=null;vaultOpen=true})
                    Tab.Library -> LibraryScreen(
                        vm = vm,
                        partialOnly = partialOnly,
                        allFilesAccess = allFiles,
                        onManageAccess = { launcher.launch(mediaPermissions) },
                        onOpenVault = { vaultSource = null; vaultOpen = true },
                    )
                    } }
                }
            }
        }

        if (!vaultOpen && ((tab != Tab.Photos && permitted) || externalRequest != null)) openedFeed?.let { request ->
            OpenedFeed(
                vm, request, controlsVisible = !controlsHidden, landscape = landscape,
                onToggleControls = { controlsHidden = !controlsHidden;playbackInteraction++ },
                onToggleLandscape = toggleLandscape,
                onBack = closePlayback,
                onInteraction={playbackInteraction++},
                onHoldControls={playbackHold=it;playbackInteraction++},
            )
        }
        VaultHost(vm,vaultOpen,onClose={vaultOpen=false;vaultSource=null},initial=vaultSource)
        if (externalError) AlertDialog(
            onDismissRequest = closePlayback,
            title = { Text("无法打开视频") },
            text = { Text("文件不可访问，或不是受支持的视频类型。请从文件管理器重新打开。") },
            confirmButton = { TextButton(onClick = closePlayback) { Text("返回") } },
        )
    }
    }
    }
}

@Composable
private fun AllVideosScreen(vm: AppViewModel) {
    val allVideos by vm.visibleVideos.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val aiTags by vm.aiTags.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    val allAiTags by vm.allAiTags.collectAsStateWithLifecycle()
    val allFolders by vm.allFolders.collectAsStateWithLifecycle()
    val advanced by vm.feedFilter.collectAsStateWithLifecycle()
    var pickFilter by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf("最新") }
    var menu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    val folders = remember(allVideos) { allVideos.mapNotNull { it.path.takeIf { p -> p.isNotBlank() } }.distinct().sorted() }
    val videos = remember(allVideos, query, folder, sort, advanced, meta, aiTags) {
        val found = allVideos.filter { (folder == null || it.path == folder) && it.fileName.contains(query.trim(), true) && advanced.matches(it,meta[it.id],aiTags[it.id]) }
        when (sort) {
            "名称" -> found.sortedBy { it.fileName.lowercase() }
            "大小" -> found.sortedByDescending { it.size }
            "时长" -> found.sortedByDescending { it.durationMs }
            "最早" -> found.sortedBy { it.dateAdded }
            else -> found.sortedByDescending { it.dateAdded }
        }
    }
    val loading by vm.loading.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(MediaBackground).statusBarsPadding()) {
        MediaHeader("视频",videos.size)
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
            MediaSearch(query,{query=it},Modifier.weight(1f),"搜索视频")
            MediaRoundAction(Icons.Filled.FilterList,"筛选",{pickFilter=true},active=!advanced.isEmpty)
            Box{
                MediaRoundAction(Icons.Filled.Sort,"排序",{menu=true},active=sort!="最新")
                DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                    listOf("最新","最早","名称","大小","时长").forEach{option->DropdownMenuItem(text={Text(option)},onClick={sort=option;menu=false})}
                }
            }
            Box{
                MediaRoundAction(Icons.Filled.Folder,"文件夹",{folderMenu=true},active=folder!=null)
                DropdownMenu(expanded=folderMenu,onDismissRequest={folderMenu=false}){
                    DropdownMenuItem(text={Text("全部文件夹")},onClick={folder=null;folderMenu=false})
                    folders.forEach{option->DropdownMenuItem(text={Text(option)},onClick={folder=option;folderMenu=false})}
                }
            }
        }
        if (videos.isEmpty()) {
            EmptyMessage(
                if (loading || scanning) "正在扫描视频…" else "暂无视频",
                "授权后自动识别手机本地视频，无需手动导入。",
            )
        } else {
            VideoGrid(videos, meta, onOpen = { index -> vm.openFeed("全部视频", videos, index) })
        }
    }
    if(pickFilter)FeedFilterSheet(current=advanced,allTags=allTags,allAiTags=allAiTags,allFolders=allFolders,videos=allVideos,meta=meta,aiTags=aiTags,onApply={vm.saveVideoFilter(it);pickFilter=false},onDismiss={pickFilter=false})
}
