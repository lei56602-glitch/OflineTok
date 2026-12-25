package com.oflinetok.app.sources

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SourceLocalPathTest{
    @get:Rule val tmp=TemporaryFolder()

    @Test fun recognisesTypedFilePathsButNotUrls(){
        assertTrue(SourceLocalPath.looksLike("Download/hongguo_tvbox_minimal(1).json"))
        assertTrue(SourceLocalPath.looksLike("/sdcard/Download/config.json"))
        assertTrue(SourceLocalPath.looksLike("storage/emulated/0/tv.json"))
        assertFalse(SourceLocalPath.looksLike("file.json"))
        assertTrue(SourceLocalPath.looksLike("sub\\tv.m3u"))
        assertFalse(SourceLocalPath.looksLike("https://example.invalid/config.json"))
        assertFalse(SourceLocalPath.looksLike("http://example.invalid/tv"))
        assertFalse(SourceLocalPath.looksLike("rtmp://live.invalid/app/s"))
        assertFalse(SourceLocalPath.looksLike(""))
        assertFalse(SourceLocalPath.looksLike("just words"))
        assertFalse(SourceLocalPath.looksLike("config.json"))
    }

    @Test fun titleFallsBackToFileName(){
        assertEquals("hongguo_tvbox_minimal(1)",SourceLocalPath.titleOf("Download/hongguo_tvbox_minimal(1).json",""))
        assertEquals("自定义名称",SourceLocalPath.titleOf("/sdcard/a.json","自定义名称"))
        assertEquals("x",SourceLocalPath.titleOf("x.json",""))
    }

    @Test fun candidatesCoverSdCardAndAppRoots(){
        val root=tmp.newFolder("files")
        val list=SourceLocalPath.candidates(listOf(root),"Download/a.json").map{it.path}
        assertTrue(list.contains("Download/a.json"))
        assertTrue(list.contains("/storage/emulated/0/Download/a.json"))
        assertTrue(list.contains("/sdcard/Download/a.json"))
        assertTrue(list.contains(File(root,"Download/a.json").path))
        assertFalse(list.contains("/storage/emulated/0/Download/Download/a.json"))
        val abs=SourceLocalPath.candidates(listOf(root),"/sdcard/b.json").map{it.path}
        assertEquals("/sdcard/b.json",abs.first())
    }

    @Test fun readsFileUnderRootAndStripsBom(){
        val root=tmp.newFolder("ext")
        val f=File(root,"tv.json");f.writeText("\uFEFF{\"sites\":[]}")
        assertEquals("{\"sites\":[]}",SourceLocalPath.read(listOf(root),"tv.json"))
        assertNull(SourceLocalPath.read(listOf(root),"missing.json"))
        assertNull(SourceLocalPath.read(listOf(root),"tv.json",maxBytes=2))
    }
}
