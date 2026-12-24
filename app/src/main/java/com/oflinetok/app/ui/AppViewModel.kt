package com.oflinetok.app.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import com.oflinetok.app.data.BackupManager
import com.oflinetok.app.data.DuplicateFinder
import com.oflinetok.app.data.MetaStore
import com.oflinetok.app.data.mergedWith
import com.oflinetok.app.data.VideoItem
import com.oflinetok.app.data.VideoMeta
import com.oflinetok.app.data.VideoRepository
import com.oflinetok.app.data.normalizeTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A feed opened from search or the library, e.g. "all videos tagged #cats".
 * showHidden plays blocked videos too (used by Me → Hidden).
 */
data class FeedRequest(
    val title: String,
    val items: List<VideoItem>,
    val startIndex: Int,
    val showHidden: Boolean = false,
    val external: Boolean = false,
)

/** An extra copy of a video that is hidden because [original] is already shown. */
data class DuplicateCopy(val copy: VideoItem, val original: VideoItem?)

data class TagCount(val tag: String, val count: Int)

data class BackupStatus(val lastSavedAt: Long, val error: String? = null)

/** Shown in a dialog after the user restores a backup file. */
data class RestoreMessage(val title: String, val body: String)

data class FolderCount(val folder: String, val count: Int)

/**
 * What the Home feed shows when its filter tab is active. Within a group any match counts
 * (#cats or #dogs); when both groups are set a video must match each (#cats from Camera).
 */
data class FeedFilter(val tags: Set<String> = emptySet(), val folders: Set<String> = emptySet()) {
    val isEmpty: Boolean get() = tags.isEmpty() && folders.isEmpty()

    /** [aiTags] are the AI's tags for this video; they count like the user's own. */
    fun matches(video: VideoItem, meta: VideoMeta?, aiTags: List<String>? = null): Boolean =
        (tags.isEmpty() || meta?.tags.orEmpty().any { it in tags } || aiTags.orEmpty().any { it in tags }) &&
            (folders.isEmpty() || video.folder in folders)
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = VideoRepository(app)
    private val metaStore = MetaStore(app)
    private val saveLock = Mutex()
    private val prefs = app.getSharedPreferences("feed", Context.MODE_PRIVATE)
    private val history = app.getSharedPreferences("playback_history", Context.MODE_PRIVATE)
    private var restoreHomeOnce = true
    private fun historyKey(video: VideoItem) = "${video.uri}|${video.size}"
    fun resumePosition(video: VideoItem): Long =
        if (video.externalReadOnly) 0L else history.getLong(historyKey(video), 0L)
    fun savePlaybackPosition(video: VideoItem, position: Long, duration: Long) {
        if (video.externalReadOnly || duration <= 0 || position < 0) return
        val saved = if (position < 1000L || duration - position < 1500L) 0L else position
        history.edit().putLong(historyKey(video), saved).apply()
    }
    fun rememberHomeVideo(video: VideoItem) {
        history.edit().putLong("home_video", video.id).apply()
    }
    private val _watchRevision=MutableStateFlow(0)
    val watchRevision: StateFlow<Int> = _watchRevision
    fun recentlyPlayed(video: VideoItem): Long = history.getLong("recent:${video.id}", 0L)
    fun markPlayed(video: VideoItem) {
        if (!video.externalReadOnly) {
            history.edit().putLong("recent:${video.id}", System.currentTimeMillis()).apply()
            _watchRevision.value++
        }
    }
    private val backup = BackupManager(app)
    private val duplicateFinder = DuplicateFinder(app.contentResolver)
    private var exportJob: Job? = null

    private val _backupStatus = MutableStateFlow(BackupStatus(backup.lastBackupAt))
    val backupStatus: StateFlow<BackupStatus> = _backupStatus.asStateFlow()

    private val _restoreMessage = MutableStateFlow<RestoreMessage?>(null)
    val restoreMessage: StateFlow<RestoreMessage?> = _restoreMessage.asStateFlow()

    /** Every video found, including blocked ones and duplicate copies. */
    private val _videos = MutableStateFlow<List<VideoItem>>(emptyList())
    val videos: StateFlow<List<VideoItem>> = _videos.asStateFlow()

    /** Hidden duplicate copy id → id of the copy that stays visible. */
    private val _duplicates = MutableStateFlow<Map<Long, Long>>(emptyMap())

    private val _hideDuplicates = MutableStateFlow(prefs.getBoolean("hideDuplicates", true))
    val hideDuplicates: StateFlow<Boolean> = _hideDuplicates.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** The background storage walk / duplicate check is running. */
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val duplicatesFile = java.io.File(app.filesDir, "duplicates.tsv")
    private var scanJob: Job? = null
    private var lastScanAt = 0L
    private var fileChangeEpoch = 0L
    private val pendingRenames = mutableListOf<VideoItem>()
    private var lastDuplicateCheck: List<Long>? = null

    private val _meta = MutableStateFlow<Map<Long, VideoMeta>>(emptyMap())
    val meta: StateFlow<Map<Long, VideoMeta>> = _meta.asStateFlow()

    private val _openedFeed = MutableStateFlow<FeedRequest?>(null)
    val openedFeed: StateFlow<FeedRequest?> = _openedFeed.asStateFlow()

    /** The endless, randomly ordered "For You" feed. Grows as the user scrolls. */
    val mainFeed = mutableStateListOf<VideoItem>()
    var mainFeedPage = 0

    /** Bumped on every reshuffle so the feed UI restarts from the top. */
    var feedVersion by mutableIntStateOf(0)
        private set

    /** The saved Home filter; kept even while the "For You" tab is showing. */
    private val _feedFilter = MutableStateFlow(
        FeedFilter(
            tags = prefs.getStringSet("tags", null).orEmpty().toSet(),
            folders = prefs.getStringSet("folders", null).orEmpty().toSet(),
        ),
    )
    val feedFilter: StateFlow<FeedFilter> = _feedFilter.asStateFlow()

    /** True when Home shows the filtered feed instead of all videos. */
    private val _filterActive = MutableStateFlow(
        prefs.getBoolean("active", false) && !_feedFilter.value.isEmpty,
    )
    val filterActive: StateFlow<Boolean> = _filterActive.asStateFlow()

    /** What the app shows everywhere: no blocked videos and (unless turned off) no duplicate copies. */
    val visibleVideos: StateFlow<List<VideoItem>> =
        combine(_videos, _meta, _duplicates, _hideDuplicates) { videos, meta, dups, hide ->
            visible(videos, meta, dups, hide)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val blockedVideos: StateFlow<List<VideoItem>> = combine(_videos, _meta) { videos, meta ->
        videos.filter { meta[it.id]?.blocked == true }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val duplicateCopies: StateFlow<List<DuplicateCopy>> = combine(_videos, _duplicates) { videos, dups ->
        val byId = videos.associateBy { it.id }
        videos.filter { it.id in dups }.map { DuplicateCopy(it, byId[dups[it.id]]) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every gallery folder with its number of videos, largest first. */
    val allFolders: StateFlow<List<FolderCount>> = visibleVideos.map { videos ->
        videos.mapNotNull { it.folder }
            .groupingBy { it }.eachCount()
            .map { FolderCount(it.key, it.value) }
            .sortedWith(compareByDescending<FolderCount> { it.count }.thenBy { it.folder.lowercase() })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The AI's tags per video, pushed in from [AiViewModel]. Kept apart from the user's tags. */
    private val _aiTags = MutableStateFlow<Map<Long, List<String>>>(emptyMap())
    val aiTags: StateFlow<Map<Long, List<String>>> = _aiTags.asStateFlow()

    fun setAiTags(tags: Map<Long, List<String>>) {
        _aiTags.value = tags
    }

    /** AI tags the user never wants to see. */
    private val _neverAi = MutableStateFlow(prefs.getStringSet("neverAi", null).orEmpty().toSet())
    val neverAiTags: StateFlow<Set<String>> = _neverAi.asStateFlow()

    /** Changes only when tags or AI rejections change (not on likes), to know when to re-tag. */
    val tagSignature: StateFlow<Int> = _meta.map { all ->
        all.entries.fold(0) { acc, (id, m) -> acc + (id.hashCode() * 31 + m.tags.hashCode()) * 31 + m.rejectedAi.hashCode() }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** Every AI tag on a visible video, most used first. */
    val allAiTags: StateFlow<List<TagCount>> = combine(visibleVideos, _aiTags) { videos, ai ->
        videos.flatMap { ai[it.id].orEmpty() }
            .groupingBy { it }.eachCount()
            .map { TagCount(it.key, it.value) }
            .sortedWith(compareByDescending<TagCount> { it.count }.thenBy { it.tag })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The user's tags plus the AI's, for searching. */
    fun allTagsOf(id: Long): Set<String> = metaFor(id).tags + _aiTags.value[id].orEmpty()

    /** "Right": the AI tag becomes one of the user's tags. */
    fun confirmAiTag(id: Long, tag: String) = edit(id) { it.copy(tags = it.tags + tag, rejectedAi = it.rejectedAi - tag) }

    /** "Wrong": hide it on this video; the AI also stops giving it to near-identical videos. */
    fun rejectAiTag(id: Long, tag: String) = edit(id) { it.copy(rejectedAi = it.rejectedAi + tag) }

    fun setNeverAiTag(tag: String, never: Boolean) {
        _neverAi.update { if (never) it + tag else it - tag }
        prefs.edit().putStringSet("neverAi", _neverAi.value).apply()
    }

    /** Every tag used on a video that still exists, most used first. */
    val allTags: StateFlow<List<TagCount>> = combine(visibleVideos, _meta) { videos, meta ->
        videos.flatMap { meta[it.id]?.tags.orEmpty() }
            .groupingBy { it }.eachCount()
            .map { TagCount(it.key, it.value) }
            .sortedWith(compareByDescending<TagCount> { it.count }.thenBy { it.tag })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val metaLoad = viewModelScope.launch {
        _meta.value = withContext(Dispatchers.IO) { metaStore.load() }
    }

    /**
     * Two stages so the feed appears quickly:
     *  1. Gallery videos plus what the last storage walk and duplicate check found (fast).
     *  2. In the background: walk storage again (on launch, or when [forceScan]) and re-check
     *     duplicates. New finds join the feed's next round instead of reshuffling it.
     */
    fun load(forceScan: Boolean = false) {
        if (_loading.value) return
        viewModelScope.launch {
            _loading.value = true
            val epoch = fileChangeEpoch
            metaLoad.join() // A tag-filtered feed needs the tags before it can shuffle.
            val canScan = VideoRepository.canScanAllFiles()
            val indexed = withContext(Dispatchers.IO) { runCatching { repository.queryMediaStore() }.getOrDefault(emptyList()) }
            val cached = if (canScan) withContext(Dispatchers.IO) { repository.cachedScan().filter { !forceScan || it.uri.path?.let { path -> java.io.File(path).isFile } == true } } else emptyList()
            val savedDups = if (_duplicates.value.isEmpty()) {
                withContext(Dispatchers.IO) { DuplicateFinder.load(duplicatesFile) }
            } else {
                _duplicates.value
            }
            val quick = repository.merge(indexed, cached)
            val ids = quick.mapTo(HashSet()) { it.id }
            if (epoch == fileChangeEpoch) applyVideos(quick, savedDups.filter { (copy, keep) -> copy in ids && keep in ids }, reshuffle = true)
            _loading.value = false
            _loaded.value = true
            scheduleExport() // Also creates the first backup for tags made before backups existed.

            val needScan = canScan && (forceScan || System.currentTimeMillis() - lastScanAt > SCAN_INTERVAL_MS)
            if (scanJob?.isActive == true) return@launch
            if (!needScan && quick.map { it.id } == lastDuplicateCheck) return@launch
            scanJob = launch {
                _scanning.value = true
                try {
                    val full = withContext(Dispatchers.IO) {
                        val scanned = if (needScan) repository.freshScan() else cached
                        repository.merge(indexed, scanned)
                    }
                    // Publish new files before the optional duplicate fingerprint pass.
                    if (epoch == fileChangeEpoch) {
                        val fullIds = full.mapTo(HashSet()) { it.id }
                        applyVideos(full, _duplicates.value.filter { (copy, keep) -> copy in fullIds && keep in fullIds }, reshuffle = false)
                    }
                    val dups = withContext(Dispatchers.IO) {
                        runCatching { duplicateFinder.find(full, _meta.value) }.getOrDefault(emptyMap())
                    }
                    if (needScan) lastScanAt = System.currentTimeMillis()
                    lastDuplicateCheck = full.map { it.id }
                    withContext(Dispatchers.IO) { DuplicateFinder.save(duplicatesFile, dups) }
                    if (epoch == fileChangeEpoch) applyVideos(full, dups, reshuffle = false)
                } finally {
                    _scanning.value = false
                }
            }
        }
    }

    /** Swaps in a new video list. Reshuffles only when asked (or the feed is empty), never mid-scroll. */
    private fun applyVideos(list: List<VideoItem>, dups: Map<Long, Long>, reshuffle: Boolean) {
        val before = visibleNow().map { it.id }
        val migration = pendingRenames.iterator()
        var migrated = false
        while (migration.hasNext()) {
            val old = migration.next()
            val actual = list.firstOrNull { it.id == old.id && it.fileName == old.fileName }
                ?: list.firstOrNull { it.fileName == old.fileName && it.path.trim('/') == old.path.trim('/') && it.size == old.size }
            if (actual != null) {
                if (actual.id != old.id) {
                    val previous = _meta.value[old.id]
                    if (previous != null) {
                        _meta.update { (it - old.id) + (actual.id to previous) }
                        migrated = true
                    }
                }
                migration.remove()
            }
        }
        if (migrated) persist()
        _videos.value = list
        _duplicates.value = dups
        val changed = visibleNow().map { it.id } != before
        if ((reshuffle && changed) || mainFeed.isEmpty()) reshuffle()
    }

    private fun visible(
        videos: List<VideoItem>,
        meta: Map<Long, VideoMeta>,
        dups: Map<Long, Long>,
        hideDups: Boolean,
    ) = videos.filter { meta[it.id]?.blocked != true && !(hideDups && it.id in dups) }

    /** Computed directly, not from [visibleVideos], which updates a moment later. */
    private fun visibleNow() = visible(_videos.value, _meta.value, _duplicates.value, _hideDuplicates.value)

    /** The videos the Home feed draws from right now. */
    private fun feedSource(): List<VideoItem> {
        val all = visibleNow()
        if (!_filterActive.value) return all
        val filter = _feedFilter.value
        val meta = _meta.value
        val ai = _aiTags.value
        return all.filter { filter.matches(it, meta[it.id], ai[it.id]) }
    }

    fun setHideDuplicates(hide: Boolean) {
        _hideDuplicates.value = hide
        prefs.edit().putBoolean("hideDuplicates", hide).apply()
        reshuffle()
    }

    /** Switches Home between "For You" (all videos) and the saved filter. */
    fun setFilterActive(active: Boolean) {
        val value = active && !_feedFilter.value.isEmpty
        if (value == _filterActive.value) return
        _filterActive.value = value
        prefs.edit().putBoolean("active", value).apply()
        reshuffle()
    }

    /** Saves a new filter and shows it; an empty filter falls back to "For You". */
    fun applyFeedFilter(filter: FeedFilter) {
        _feedFilter.value = filter
        _filterActive.value = !filter.isEmpty
        prefs.edit()
            .putStringSet("tags", filter.tags)
            .putStringSet("folders", filter.folders)
            .putBoolean("active", !filter.isEmpty)
            .apply()
        reshuffle()
    }

    fun saveVideoFilter(filter:FeedFilter){
        if(_filterActive.value)setFilterActive(false)
        applyFeedFilterKeepingTab(filter)
    }

    fun reshuffle() {
        mainFeed.clear()
        mainFeed.addAll(feedSource().shuffled())
        if (restoreHomeOnce && mainFeed.isNotEmpty()) {
            val last = history.getLong("home_video", Long.MIN_VALUE)
            mainFeedPage = mainFeed.indexOfFirst { it.id == last }.coerceAtLeast(0)
            restoreHomeOnce = false
        } else mainFeedPage = 0
        feedVersion++
    }

    /**
     * Appends another random round of videos when the user nears the end of the feed.
     * visibleCount is the feed's length on screen, which excludes videos blocked since it was built.
     */
    fun extendMainFeed(page: Int, visibleCount: Int) {
        val all = feedSource()
        if (all.isEmpty() || page < visibleCount - 3) return
        var next = all.shuffled()
        // Avoid showing the same video twice in a row across rounds.
        if (all.size > 1 && next.first().id == mainFeed.lastOrNull()?.id) {
            next = next.drop(1) + next.first()
        }
        mainFeed.addAll(next)
    }

    fun metaFor(id: Long): VideoMeta = _meta.value[id] ?: VideoMeta()

    fun toggleLike(id: Long) = edit(id) { it.copy(liked = !it.liked) }

    fun like(id: Long) = edit(id) { it.copy(liked = true) }

    fun toggleFavorite(id: Long) = edit(id) { it.copy(favorite = !it.favorite) }

    /** Feeds hide blocked videos on the fly, so Undo puts the video back in place. */
    fun setBlocked(id: Long, blocked: Boolean) = edit(id) { it.copy(blocked = blocked) }

    fun addTag(id: Long, raw: String) {
        val tag = normalizeTag(raw) ?: return
        edit(id) { it.copy(tags = it.tags + tag) }
    }

    fun removeTag(id: Long, tag: String) = edit(id) { it.copy(tags = it.tags - tag) }

    /** Renames a tag on every video, merging it into an existing tag if needed. */
    fun renameTag(from: String, toRaw: String) {
        val to = normalizeTag(toRaw) ?: return
        if (from == to) return
        _meta.update { all ->
            all.mapValues { (_, m) ->
                if (from in m.tags) m.copy(tags = m.tags - from + to) else m
            }
        }
        persist()
        _feedFilter.value.let { f ->
            if (from in f.tags) applyFeedFilterKeepingTab(f.copy(tags = f.tags - from + to))
        }
    }

    fun deleteTag(tag: String) {
        _meta.update { all -> all.mapValues { (_, m) -> m.copy(tags = m.tags - tag) } }
        persist()
        _feedFilter.value.let { f ->
            if (tag in f.tags) applyFeedFilterKeepingTab(f.copy(tags = f.tags - tag))
        }
    }

    /** Updates the saved filter after a tag rename/delete without switching tabs. */
    private fun applyFeedFilterKeepingTab(filter: FeedFilter) {
        if (_filterActive.value) {
            applyFeedFilter(filter)
            return
        }
        _feedFilter.value = filter
        prefs.edit()
            .putStringSet("tags", filter.tags)
            .putStringSet("folders", filter.folders)
            .apply()
    }

    fun openFeed(
        title: String,
        items: List<VideoItem>,
        startIndex: Int,
        showHidden: Boolean = false,
        external: Boolean = false,
    ) {
        if (items.isEmpty()) return
        _openedFeed.value = FeedRequest(title, items, startIndex.coerceIn(items.indices), showHidden, external)
    }

    /** Called only after Android or the filesystem has confirmed the operation. */
    fun onVideoFileChanged(old: VideoItem, newName: String?, rescan:Boolean=true) {
        fileChangeEpoch++
        val replacement = newName?.let { name ->
            val newUri = if (old.uri.scheme == "file") {
                val oldFile = java.io.File(requireNotNull(old.uri.path))
                Uri.fromFile(java.io.File(oldFile.parentFile, name))
            } else old.uri
            val id = if (newUri.scheme == "file") VideoRepository.stableId(requireNotNull(newUri.path)) else old.id
            old.copy(id = id, uri = newUri, name = name.substringBeforeLast('.'), fileName = name,
                absolutePath = old.absolutePath?.let { java.io.File(java.io.File(it).parentFile, name).absolutePath })
        }
        val previous = _meta.value[old.id]
        _meta.update { map ->
            if (replacement != null && previous != null) (map - old.id) + (replacement.id to previous)
            else map - old.id
        }
        if (replacement != null) pendingRenames.add(replacement)
        _duplicates.update { map -> map.filter { it.key != old.id && it.value != old.id } }
        fun replace(items: List<VideoItem>) = items.mapNotNull { if (it.id == old.id) replacement else it }
        _videos.update { replace(it) }
        val next = replace(mainFeed.toList())
        mainFeed.clear()
        mainFeed.addAll(next)
        mainFeedPage = mainFeedPage.coerceIn(0, (next.size - 1).coerceAtLeast(0))
        feedVersion++
        _openedFeed.value?.let { request ->
            val updated = replace(request.items)
            _openedFeed.value = if (updated.isEmpty()) null else request.copy(items = updated, startIndex = request.startIndex.coerceIn(updated.indices))
        }
        persist()
        if(rescan) refreshAfterFileOperations()
    }
    fun refreshAfterFileOperations(){
        viewModelScope.launch{
            while(_loading.value||_scanning.value)delay(50)
            load(forceScan=true)
        }
    }

    fun closeFeed() {
        _openedFeed.value = null
    }

    private fun edit(id: Long, change: (VideoMeta) -> VideoMeta) {
        _meta.update { all -> all + (id to change(all[id] ?: VideoMeta())) }
        persist()
    }

    /** Debounced, so a burst of edits writes the backup file once. */
    private fun scheduleExport() {
        if (!_loaded.value || _meta.value.values.all { it.isEmpty }) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            delay(2000)
            runExport()
        }
    }

    /** Writes a pending backup right away, e.g. when the app goes to the background. */
    fun flushExport() {
        if (exportJob?.isActive != true) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch { runExport() }
    }

    fun exportNow() {
        exportJob?.cancel()
        exportJob = viewModelScope.launch { runExport() }
    }

    private suspend fun runExport() {
        val videos = _videos.value
        val meta = _meta.value
        val result = withContext(Dispatchers.IO) { runCatching { backup.export(videos, meta) } }
        _backupStatus.value = result.fold(
            onSuccess = { BackupStatus(backup.lastBackupAt) },
            onFailure = { BackupStatus(backup.lastBackupAt, it.message ?: "无法写入备份") },
        )
    }

    /** Merges a backup file into the current tags; nothing existing is removed. */
    fun restore(uri: Uri) {
        viewModelScope.launch {
            val videos = _videos.value
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val entries = backup.read(uri)
                    entries.size to BackupManager.match(entries, videos)
                }
            }
            result.onSuccess { (total, matched) ->
                if (matched.isNotEmpty()) {
                    _meta.update { all ->
                        all + matched.mapValues { (id, m) -> all[id]?.mergedWith(m) ?: m }
                    }
                    persist()
                }
                val missing = total - matched.size
                _restoreMessage.value = RestoreMessage(
                    title = if (matched.isEmpty()) "没有恢复内容" else "标签已恢复",
                    body = buildString {
                        append("已从备份恢复 ${matched.size}/$total 个视频的标签。")
                        if (missing > 0) {
                            append(" 有 $missing 个视频未找到，可能已删除、重命名或移动。")
                        }
                    },
                )
            }.onFailure {
                _restoreMessage.value = RestoreMessage(
                    "恢复失败",
                    it.message?.takeIf { m -> "OflineTok" in m } ?: "无法读取该备份文件。",
                )
            }
        }
    }

    fun dismissRestoreMessage() {
        _restoreMessage.value = null
    }

    private companion object {
        /** A storage walk is repeated on resume at most this often (and on every launch). */
        const val SCAN_INTERVAL_MS = 5 * 60 * 1000L
    }

    private fun persist() {
        scheduleExport()
        viewModelScope.launch(Dispatchers.IO) {
            // Reading the latest value inside the lock means the final write always wins.
            saveLock.withLock { metaStore.save(_meta.value) }
        }
    }
}
