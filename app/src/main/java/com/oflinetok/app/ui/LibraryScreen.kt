package com.oflinetok.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private data class LibraryTab(val title: String, val icon: ImageVector, val tint: Color)

private val libraryTabs = listOf(
    LibraryTab("收藏", Icons.Filled.Star, TokGold),
    LibraryTab("已点赞", Icons.Filled.Favorite, TokPink),
    LibraryTab("全部", Icons.Filled.Apps, Color.White),
    LibraryTab("隐藏", Icons.Filled.VisibilityOff, Color.White),
)

private const val HIDDEN_TAB = 3

@Composable
fun LibraryScreen(
    vm: AppViewModel,
    partialOnly: Boolean,
    allFilesAccess: Boolean,
    onManageAccess: () -> Unit,
    onOpenVault: () -> Unit = {},
) {
    val context = LocalContext.current
    var mediaManagement by remember{mutableStateOf(Build.VERSION.SDK_INT>=31&&MediaStore.canManageMedia(context))}
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME){
        mediaManagement=Build.VERSION.SDK_INT>=31&&MediaStore.canManageMedia(context)
    }
    var tapCount by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableStateOf(0L) }
    val uiPrefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var hideScanCard by remember { mutableStateOf(uiPrefs.getBoolean("hideScanCard", false)) }
    var showHelp by remember { mutableStateOf(false) }
    val videos by vm.visibleVideos.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showBackup by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    val updates: UpdateViewModel = viewModel()
    val restore = rememberRestoreLauncher(vm)

    val favorites = videos.filter { meta[it.id]?.favorite == true }
    val liked = videos.filter { meta[it.id]?.liked == true }
    val shown = when (tab) {
        0 -> favorites
        1 -> liked
        else -> videos
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MediaBackground)
            .statusBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Row(Modifier.align(Alignment.CenterStart)) {
                IconButton(onClick = { showBackup = true }) {
                    Icon(Icons.Filled.SettingsBackupRestore, "标签备份")
                }
                IconButton(onClick = { showAbout = true }) {
                    Icon(Icons.Outlined.Info, "关于与更新")
                }
            }
            Text(
                "小李视频",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.align(Alignment.Center).clickable {
                    val now = SystemClock.elapsedRealtime()
                    tapCount = if (now - lastTap <= 1600L) tapCount + 1 else 1
                    lastTap = now
                    if (tapCount >= 5) { tapCount = 0; onOpenVault() }
                },
            )
            Box(Modifier.align(Alignment.CenterEnd)) {
                if (loading || scanning) {
                    CircularProgressIndicator(Modifier.padding(12.dp).padding(2.dp), strokeWidth = 2.dp)
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal=12.dp,vertical=8.dp).background(MediaSurface,RoundedCornerShape(24.dp)).padding(vertical=16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Stat(videos.size, "视频")
            Stat(liked.size, "点赞")
            Stat(favorites.size, "收藏")
            Stat(allTags.size, "标签")
        }

        // Right after a reinstall there are no tags yet: point at the backup file.
        if (videos.isNotEmpty() && meta.values.all { it.isEmpty }) {
            Text(
                "重新安装了小李视频？点击从 Download/OflineTok 备份恢复标签。",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = restore)
                    .background(TokCyan.copy(alpha = 0.18f))
                    .padding(12.dp),
            )
        }

        if (!allFilesAccess && allFilesAccessNeeded && !hideScanCard) {
            MissingVideosCard(
                onAllow = { openAllFilesAccessSettings(context) },
                onHelp = { showHelp = true },
                onHide = {
                    hideScanCard = true
                    uiPrefs.edit().putBoolean("hideScanCard", true).apply()
                },
            )
        }

        if(Build.VERSION.SDK_INT>=31&&!mediaManagement){
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=5.dp)
                .background(MediaSurface,RoundedCornerShape(18.dp))
                .clickable{
                    val intent=Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA,Uri.parse("package:"+context.packageName))
                    runCatching{context.startActivity(intent)}.onFailure{
                        android.widget.Toast.makeText(context,"请在系统设置中开启媒体管理权限",android.widget.Toast.LENGTH_LONG).show()
                    }
                }.padding(horizontal=14.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    Text("单次确认删除",color=Color.White,style=MaterialTheme.typography.titleSmall)
                    Text("授权媒体管理后，系统允许时不再重复确认。",color=MediaMuted,style=MaterialTheme.typography.bodySmall)
                }
                Text("授权",color=MediaAccent,style=MaterialTheme.typography.labelLarge)
            }
        }

        if (partialOnly) {
            Text(
                "目前仅授权访问部分视频，点击选择更多或授权全部视频。",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onManageAccess)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(12.dp),
            )
        }

        TabRow(
            selectedTabIndex = tab,
            containerColor = MediaBackground,
            indicator = { positions ->
                TabRowDefaults.SecondaryIndicator(
                    Modifier.tabIndicatorOffset(positions[tab]),
                    color = MediaAccent,
                )
            },
        ) {
            libraryTabs.forEachIndexed { i, t ->
                Tab(
                    selected = tab == i,
                    onClick = { tab = i },
                    icon = { Icon(t.icon, t.title, tint = if (tab == i) t.tint else Color.Gray) },
                )
            }
        }

        if (tab == HIDDEN_TAB) {
            HiddenSection(vm)
        } else if (shown.isEmpty()) {
            when (tab) {
                0 -> EmptyMessage("暂无收藏", "点击视频上的星标即可收藏。")
                1 -> EmptyMessage("暂无点赞", "点击视频上的爱心即可点赞。")
                else -> EmptyMessage("未找到视频", "相册视频会自动显示在这里。")
            }
        } else {
            VideoGrid(
                videos = shown,
                meta = meta,
                onOpen = { index -> vm.openFeed(libraryTabs[tab].title, shown, index) },
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }

    if (showBackup) {
        BackupDialog(vm = vm, onRestore = restore, onDismiss = { showBackup = false })
    }
    if (showAbout) {
        AboutDialog(
            updates = updates,
            onMissingVideos = {
                showAbout = false
                showHelp = true
            },
            onDismiss = { showAbout = false },
        )
    }
    if (showHelp) {
        MissingVideosHelpDialog(onDismiss = { showHelp = false })
    }
}

@Composable
private fun Stat(value: Int, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
