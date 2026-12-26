package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourceConfigPathsTest {
    private val base="https://raw.githubusercontent.com/lege0001/TVbox/main/TV/dj.json"

    @Test fun relativeSpiderJarAndExtBecomeAbsoluteLikeFongMi(){
        val text="""{"spider":"./jar/xyqxbpq.jar","sites":[{"key":"a","api":"csp_XBPQ","ext":"./json/乾坤短剧.json"}],"wallpaper":"../img/bg.jpg"}"""
        val root=JSONObject(SourceCatalog.resolveConfigPaths(base,text))
        assertEquals(SourceAddress.resolve(base,"./jar/xyqxbpq.jar")?.toString(),root.getString("spider"))
        assertEquals(SourceAddress.resolve(base,"./json/乾坤短剧.json")?.toString(),
            root.getJSONArray("sites").getJSONObject(0).getString("ext"))
        assertEquals(SourceAddress.resolve(base,"../img/bg.jpg")?.toString(),root.getString("wallpaper"))
    }

    @Test fun preservesScriptBodiesTitlesAndAbsoluteUrls(){
        val absolute="https://cdn.example.invalid/movie/../version/playlist.m3u8?ref=../test"
        val raw=JSONObject().put("spider","./jar/test.jar;md5;./sha.txt")
            .put("name","../请勿修改这段标题")
            .put("description","./这不是文件路径")
            .put("script","const a = '../keep/me';")
            .put("sites",org.json.JSONArray().put(JSONObject()
                .put("api","csp_Test").put("ext",JSONObject()
                    .put("url","./json/settings.json").put("description","../保持原文"))
                .put("cover",absolute)))
        val root=JSONObject(SourceCatalog.resolveConfigPaths(base,raw.toString()))
        assertEquals("../请勿修改这段标题",root.getString("name"))
        assertEquals("./这不是文件路径",root.getString("description"))
        assertEquals("const a = '../keep/me';",root.getString("script"))
        assertEquals(absolute,root.getJSONArray("sites").getJSONObject(0).getString("cover"))
        val spec=root.getString("spider").split(";md5;")
        assertEquals(SourceAddress.resolve(base,"./jar/test.jar")?.toString(),spec[0])
        assertEquals(SourceAddress.resolve(base,"./sha.txt")?.toString(),spec[1])
        val nested=root.getJSONArray("sites").getJSONObject(0).getJSONObject("ext")
        assertEquals(SourceAddress.resolve(base,"./json/settings.json")?.toString(),nested.getString("url"))
        assertEquals("../保持原文",nested.getString("description"))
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
