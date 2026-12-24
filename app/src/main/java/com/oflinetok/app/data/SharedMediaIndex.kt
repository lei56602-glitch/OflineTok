package com.oflinetok.app.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.os.storage.StorageManager
import java.io.File

/** One shared-storage traversal for both media collections. Never visits other apps' private data. */
internal object SharedMediaIndex {
    @Volatile private var scanner:StorageScanner?=null
    private val initLock=Any()
    private var lastRoots:List<String> = emptyList()
    private var lastResult:List<StorageScanner.FoundVideo> = emptyList()
    private var scannedAt=0L
    @Suppress("DEPRECATION")
    fun roots(context:Context):List<File>{
        val primary=Environment.getExternalStorageDirectory()
        val secondary=context.getExternalFilesDirs(null).drop(1).mapNotNull{dir->
            dir?.absolutePath?.substringBefore("/Android/data/")?.let(::File)
        }
        val volumes=if(Build.VERSION.SDK_INT>=30)runCatching{
            context.getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty().mapNotNull{it.directory}
        }.getOrDefault(emptyList()) else emptyList()
        return (listOf(primary)+secondary+volumes).distinctBy{it.absolutePath}.filter{it.isDirectory}
    }
    private fun index(context:Context):StorageScanner=scanner?:synchronized(initLock){
        scanner?:StorageScanner(File(context.filesDir,"shared_media_index_v2.bin"),
            StorageScanner.VIDEO_EXTENSIONS+StorageScanner.IMAGE_EXTENSIONS,1L).also{scanner=it}
    }
    fun cached(context:Context):List<StorageScanner.FoundVideo>{
        if(!VideoRepository.canScanAllFiles())return emptyList()
        return index(context).cached(roots(context))
    }
    @Synchronized fun fresh(context:Context):List<StorageScanner.FoundVideo>{
        if(!VideoRepository.canScanAllFiles())return emptyList()
        val roots=roots(context)
        val paths=roots.map{it.absolutePath}
        // Image/video screens requesting a refresh together reuse the same finished traversal.
        if(scannedAt!=0L&&paths==lastRoots&&SystemClock.elapsedRealtime()-scannedAt<1200L)return lastResult
        return index(context).scan(roots).also{lastResult=it;lastRoots=paths;scannedAt=SystemClock.elapsedRealtime()}
    }
    fun isVideo(found:StorageScanner.FoundVideo)=found.file.extension.lowercase() in StorageScanner.VIDEO_EXTENSIONS
    fun isImage(found:StorageScanner.FoundVideo)=found.file.extension.lowercase() in StorageScanner.IMAGE_EXTENSIONS
}
