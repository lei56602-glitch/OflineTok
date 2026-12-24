package com.oflinetok.app.gallery

import android.app.Activity
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import com.oflinetok.app.ui.BatchMedia
import com.oflinetok.app.ui.BatchMediaPanel
import com.oflinetok.app.ui.MediaHeader
import com.oflinetok.app.ui.MediaSearch
import com.oflinetok.app.ui.MediaRoundAction
import com.oflinetok.app.ui.MediaAccessSheet
import com.oflinetok.app.ui.MediaBackground
import com.oflinetok.app.ui.MediaSurface
import com.oflinetok.app.ui.MediaAccent
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.compose.AsyncImage
import coil.imageLoader
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun GalleryScreen(onViewerOpen: (Boolean) -> Unit) {
    val context = LocalContext.current
    var permitted by remember { mutableStateOf(hasPhotoPermission(context)) }
    var partial by remember { mutableStateOf(hasPartialPhotoAccess(context)) }
    var revision by remember { mutableIntStateOf(0) }
    var photos by remember { mutableStateOf<List<GalleryPhoto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var albumId by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<Uri?>(null) }
    val gridState = rememberLazyGridState()
    var manage by remember { mutableStateOf<GalleryPhoto?>(null) }
    var manageMode by remember{mutableStateOf("menu")}
    var accessSheet by remember{mutableStateOf(!permitted)}
    var editing by remember { mutableStateOf<GalleryPhoto?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("最新") }
    var sortOpen by remember { mutableStateOf(false) }
    val favoritePrefs = remember { context.getSharedPreferences("photo_favorites", android.content.Context.MODE_PRIVATE) }
    var favorites by remember { mutableStateOf(favoritePrefs.getStringSet("uris", emptySet()).orEmpty().toSet()) }
    var favoriteOnly by remember { mutableStateOf(false) }
    fun favorite(photo:GalleryPhoto) {
        val id=photo.uri.toString()
        favorites=if(id in favorites)favorites-id else favorites+id
        favoritePrefs.edit().putStringSet("uris",favorites).apply()
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = hasPhotoPermission(context)
        partial = hasPartialPhotoAccess(context)
        accessSheet=false
        revision++
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permitted = hasPhotoPermission(context)
        partial = hasPartialPhotoAccess(context)
        revision++
    }
    DisposableEffect(permitted) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { revision++ }
        }
        val registered = permitted && runCatching {
            context.contentResolver.registerContentObserver(GalleryRepository.collection, true, observer)
        }.isSuccess
        onDispose { if (registered) context.contentResolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(permitted, revision) {
        if (!permitted) {
            photos = emptyList()
            loading = false
            opened = null
            return@LaunchedEffect
        }
        if (photos.isEmpty()) loading = true
        delay(80)
        val quick=withContext(Dispatchers.IO){runCatching{GalleryRepository.photos(context,refresh=false)}}
        quick.onSuccess{photos=it;error=false}.onFailure{error=true}
        val fullScan=com.oflinetok.app.data.VideoRepository.canScanAllFiles()
        loading=fullScan&&photos.isEmpty()
        if(fullScan){
            val result=withContext(Dispatchers.IO){runCatching{GalleryRepository.photos(context,refresh=true)}}
            result.onSuccess{photos=it;error=false}.onFailure{if(photos.isEmpty())error=true}
        }
        loading=false
    }

    val viewerOpen = opened != null || editing != null
    val viewerCallback by rememberUpdatedState(onViewerOpen)
    LaunchedEffect(viewerOpen) { viewerCallback(viewerOpen) }
    DisposableEffect(Unit) { onDispose { viewerCallback(false) } }

    val albums = remember(photos) { photos.groupBy { it.albumId }.entries.sortedByDescending { it.value.size } }
    val shown = remember(photos, albumId, query, sort, favoriteOnly, favorites) {
        val filtered = photos.filter { (albumId == null || it.albumId == albumId) && it.name.contains(query.trim(), true) && (!favoriteOnly || it.uri.toString() in favorites) }
        when (sort) {
            "名称" -> filtered.sortedBy { it.name.lowercase() }
            "大小" -> filtered.sortedByDescending { it.size }
            "最早" -> filtered.sortedBy { it.dateAdded }
            else -> filtered.sortedByDescending { it.dateAdded }
        }
    }
    BackHandler(enabled = viewerOpen || albumId != null) {
        if (viewerOpen) opened = null else albumId = null
    }
    if (!permitted) {
        Box(Modifier.fillMaxSize().background(MediaBackground),contentAlignment=Alignment.Center){
            MediaRoundAction(Icons.Filled.PhotoLibrary,"授权访问图片",{accessSheet=true})
        }
    } else if (editing != null) {
        PhotoEditor(editing!!, onBack = { editing = null }, onSaved = { revision++; editing = null })
    } else if (viewerOpen && shown.isNotEmpty()) {
        PhotoViewer(shown, opened, onPage = { opened = it.uri }, onBack = { opened = null }, onManage = { manageMode="menu";manage = it }, onEdit = { editing = it }, favorites = favorites, onFavorite = { favorite(it) })
    } else {
        Column(Modifier.fillMaxSize().background(MediaBackground).statusBarsPadding()) {
            MediaHeader("图片",shown.size){
                if(partial)MediaRoundAction(Icons.Filled.LockOpen,"管理图片访问",{accessSheet=true})
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                MediaSearch(query,{query=it},Modifier.weight(1f),"搜索图片")
                Box{
                    MediaRoundAction(Icons.Filled.Sort,"排序",{sortOpen=true},active=sort!="最新")
                    DropdownMenu(expanded=sortOpen,onDismissRequest={sortOpen=false}){
                        listOf("最新","最早","名称","大小").forEach{option->
                            DropdownMenuItem(text={Text(option)},onClick={sort=option;sortOpen=false},trailingIcon={if(sort==option)Icon(Icons.Filled.Star,null,tint=MediaAccent)})
                        }
                    }
                }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(selected = albumId == null && !favoriteOnly, onClick = { albumId = null; favoriteOnly = false }, label = { Text("全部图片") }) }
                item { FilterChip(selected = favoriteOnly, onClick = { albumId = null; favoriteOnly = !favoriteOnly }, label = { Text("收藏") }) }
                items(albums, key = { it.key }) { album ->
                    FilterChip(selected = albumId == album.key && !favoriteOnly, onClick = { albumId = album.key; favoriteOnly = false },
                        label = { Text("${displayAlbumName(album.value.first().album)}（${album.value.size}）") })
                }
            }
            if (shown.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        loading -> CircularProgressIndicator()
                        error -> Text("读取图片失败，请检查图片权限")
                        else -> Text("暂无图片")
                    }
                }
            } else {
                val batchMedia=remember(shown){shown.map{BatchMedia(it.uri,it.name,it.mimeType)}}
                BatchMediaPanel(batchMedia, onRemoved = { uri ->
                    photos=photos.filterNot{it.uri==uri}
                    favorites=favorites-uri.toString();favoritePrefs.edit().putStringSet("uris",favorites).apply()
                }, onRefresh={revision++}, modifier=Modifier.weight(1f).fillMaxWidth(),onSingleAction={uri,mode->shown.firstOrNull{it.uri==uri}?.let{manageMode=mode;manage=it}}) { selected,toggle,gridModifier ->
                    PhotoGrid(shown,onOpen={opened=it.uri},onManage={manageMode="menu";manage=it},modifier=gridModifier,selected=selected,onToggle=toggle,state=gridState)
                }
            }
        }
    }
    if(accessSheet)MediaAccessSheet(photo=true,onDismiss={accessSheet=false},onRequest={accessSheet=false;launcher.launch(com.oflinetok.app.ui.mediaPermissions)},onSettings={accessSheet=false;context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",context.packageName,null)))})
    PhotoFileActions(
        photo = manage,
        initialMode=manageMode,
        onDismiss = { manage = null },
        onChanged = { photo, name ->
            if (name == null) {
                val previousIndex = shown.indexOfFirst { it.uri == photo.uri }
                val remaining = shown.filterNot { it.uri == photo.uri }
                photos = photos.filterNot { it.uri == photo.uri }
                favorites=favorites-photo.uri.toString();favoritePrefs.edit().putStringSet("uris",favorites).apply()
                if (opened == photo.uri) opened = remaining.getOrNull(previousIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0)))?.uri
            } else {
                photos = photos.map { if (it.uri == photo.uri) it.copy(name = name) else it }
            }
            revision++
        },
    )
}

@Composable
internal fun PhotoViewer(
    photos: List<GalleryPhoto>,
    opened: Uri?,
    onPage: (GalleryPhoto) -> Unit,
    onBack: () -> Unit,
    onManage: (GalleryPhoto) -> Unit,
    onEdit: (GalleryPhoto) -> Unit,
    favorites:Set<String> = emptySet(),
    onFavorite: ((GalleryPhoto)->Unit)? = null,
    manageAllowed:Boolean = true,
) {
    val context = LocalContext.current
    val initialPage=remember(photos){photos.indexOfFirst{it.uri==opened}.coerceAtLeast(0)}
    val state = rememberPagerState(initialPage=initialPage){photos.size}
    val configuration=LocalConfiguration.current
    val density=LocalDensity.current
    val viewport=remember(configuration.screenWidthDp,configuration.screenHeightDp,density.density){
        with(density){PreviewSize.forViewport(configuration.screenWidthDp.dp.roundToPx(),configuration.screenHeightDp.dp.roundToPx())}
    }
    val loader=context.imageLoader
    var chrome by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var details by remember { mutableStateOf(false) }
    val current = photos.getOrNull(state.settledPage) ?: photos.firstOrNull() ?: return
    LaunchedEffect(chrome,details,current.uri){if(chrome&&!details){kotlinx.coroutines.delay(3500);chrome=false}}
    val pageCallback by rememberUpdatedState(onPage)
    val backCallback by rememberUpdatedState(onBack)
    val transform = rememberTransformableState { zoom, pan, _ ->
        val next = (scale * zoom).coerceIn(1f, 5f)
        scale = next
        offset = if (next <= 1f) Offset.Zero else offset + pan
    }
    LaunchedEffect(state.settledPage, current.uri) {
        scale = 1f
        offset = Offset.Zero
        pageCallback(current)
    }
    LaunchedEffect(state.settledPage,photos,viewport){
        // Let the selected image obtain the decoder first, then warm only its immediate neighbours.
        delay(150)
        coroutineScope{
            listOf(state.settledPage-1,state.settledPage+1).mapNotNull{photos.getOrNull(it)}.forEach{photo->
                launch{loader.execute(photoPreviewRequest(context,photo,viewport,false))}
            }
        }
    }
    BackHandler {
        if (details) details = false
        else if (scale > 1f) { scale = 1f; offset = Offset.Zero }
        else backCallback()
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state=state,userScrollEnabled=scale<=1.01f,modifier=Modifier.fillMaxSize(),key={photos[it].uri.toString()}) { index ->
            val photo = photos.getOrNull(index) ?: return@HorizontalPager
            val selected = index == state.settledPage
            val zoomed=selected&&scale>=1.65f
            val request = remember(photo.uri,photo.dateModified,photo.size,viewport,zoomed){
                photoPreviewRequest(context,photo,viewport,zoomed)
            }
            Box(Modifier.fillMaxSize()
                .pointerInput(photo.uri) {
                    detectTapGestures(
                        onTap = { chrome = !chrome },
                        onDoubleTap = { scale = if (scale > 1f) 1f else 2.5f; offset = Offset.Zero },
                    )
                }
                .transformable(state = transform, canPan = { scale > 1.01f }),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(request, photo.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = if (selected) scale else 1f
                        scaleY = if (selected) scale else 1f
                        translationX = if (selected) offset.x else 0f
                        translationY = if (selected) offset.y else 0f
                    })
            }
        }
        androidx.compose.animation.AnimatedVisibility(visible=chrome,modifier=Modifier.align(Alignment.TopCenter),
            enter=androidx.compose.animation.fadeIn(),exit=androidx.compose.animation.fadeOut()){
            Row(Modifier.fillMaxWidth().statusBarsPadding()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha=.7f),Color.Transparent))).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(current.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${state.settledPage + 1}/${photos.size}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
                if(onFavorite!=null) IconButton(onClick={onFavorite(current)}) { Icon(if(current.uri.toString() in favorites) Icons.Filled.Star else Icons.Filled.StarBorder,"收藏图片",tint=Color.White) }
                IconButton(onClick = { onEdit(current) }) { Icon(Icons.Filled.Edit, "编辑图片", tint = Color.White) }
                IconButton(onClick = { details = true }) { Icon(Icons.Filled.Info, "图片信息", tint = Color.White) }
                IconButton(onClick = {
                    runCatching{
                        val uri=if(current.uri.scheme=="file")androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".files",java.io.File(requireNotNull(current.uri.path)))else current.uri
                        val share=Intent(Intent.ACTION_SEND).setType(current.mimeType).putExtra(Intent.EXTRA_STREAM,uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(share,"分享图片"))
                    }
                }) { Icon(Icons.Filled.Share, "分享图片", tint = Color.White) }
                if(manageAllowed) IconButton(onClick = { onManage(current) }) { Icon(Icons.Filled.MoreVert, "图片管理", tint = Color.White) }
            }
        }
    }
    if (details) AlertDialog(
        onDismissRequest = { details = false }, title = { Text("图片信息") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("文件名：${current.name}")
                Text("相册：${current.album}")
                androidx.compose.foundation.text.selection.SelectionContainer { Text("路径："+(current.absolutePath ?: current.uri.toString())) }
                Text("分辨率：${current.width} × ${current.height}")
                Text("大小：${String.format(Locale.CHINA, "%.2f", current.size / 1048576.0)} MB")
                Text("修改时间：${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(current.dateModified * 1000))}")
            }
        },
        confirmButton = { TextButton(onClick = { details = false }) { Text("确定") } },
    )
}

private fun displayAlbumName(name:String):String=when(name.lowercase(java.util.Locale.ROOT)){"camera"->"相机";"screenshots"->"截图";"download","downloads"->"下载";"pictures"->"图片";"dcim"->"相册";else->name}
