package com.oflinetok.app.sources

import org.junit.Assert.*
import org.junit.Test

class SourceConfigPathsTest{
    private val base="https://raw.githubusercontent.com/lege0001/TVbox/main/TV/dj.json"
    @Test fun relativeSpiderJarAndExtBecomeAbsoluteLikeFongMi(){
        val text="""{"spider":"./jar/xyqxbpq.jar","sites":[{"key":"a","api":"csp_XBPQ","ext":"./json/乾坤短剧.json"}],"wallpaper":"../img/bg.jpg"}"""
        val fixed=SourceCatalog.resolveConfigPaths(base,text)
        assertTrue(fixed.contains("\"https://raw.githubusercontent.com/lege0001/TVbox/main/TV/jar/xyqxbpq.jar\""))
        assertTrue(fixed.contains("\"https://raw.githubusercontent.com/lege0001/TVbox/main/TV/json/乾坤短剧.json\""))
        assertTrue(fixed.contains("\"https://raw.githubusercontent.com/lege0001/TVbox/main/img/bg.jpg\""))
        assertFalse(fixed.contains("./"))
    }
    @Test fun absoluteEntriesAndLocalBaseAreUntouched(){
        val absolute="""{"spider":"https://example.com/a.jar","sites":[{"api":"https://example.com/api.php/provide/vod/"}]}"""
        assertEquals(absolute,SourceCatalog.resolveConfigPaths(base,absolute))
        val local="""{"spider":"./jar/a.jar"}"""
        assertEquals(local,SourceCatalog.resolveConfigPaths("file:///sdcard/dj.json",local))
        val playlist="[playlist]\\nfile1=./a.mp4"
        assertEquals(playlist,SourceCatalog.resolveConfigPaths(base,playlist))
    }
}
