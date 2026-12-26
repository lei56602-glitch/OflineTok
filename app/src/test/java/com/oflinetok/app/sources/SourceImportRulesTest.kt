package com.oflinetok.app.sources

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourceImportRulesTest{
    @Test fun mixedTvBoxKeepsEveryVodSiteAndLiveSeparate(){
        val root=JSONObject().put("sites",JSONArray().apply{
            repeat(43){put(JSONObject().put("name","影视"+it).put("type",3).put("api","csp_example"+it))}
        }).put("lives",JSONArray().put(JSONObject().put("url","https://example.com/list.m3u")))
        val rows=SourceImportRules.inspect(root)
        assertEquals(43,rows.count{it.kind==SourceKind.Film&&it.state==SourceImportState.Unsupported})
        assertEquals(1,rows.count{it.kind==SourceKind.Live&&it.state==SourceImportState.Unverified})
    }
    @Test fun djJsonShowsAvailableXbpqJarButNotPythonAsUnverified(){
        val sites=JSONArray()
        repeat(37){i->sites.put(JSONObject().put("type",3).put("name","短剧"+i)
            .put("api","csp_XBPQ").put("ext","./json/短剧"+i+".json"))}
        repeat(3){i->sites.put(JSONObject().put("type",3).put("name","py短剧"+i)
            .put("api","./py/script"+i+".py"))}
        val root=JSONObject().put("spider","./jar/xyqxbpq.jar").put("sites",sites)
        val preview=SourceImportRules.inspect(root)
        assertEquals(37,preview.count{it.state==SourceImportState.Unverified})
        assertEquals(3,preview.count{it.state==SourceImportState.Unsupported})
        assertTrue(SourceImportRules.hasJarRuntime(JSONObject().put("api","csp_XBPQ"),root.getString("spider")))
        assertFalse(SourceImportRules.hasJarRuntime(JSONObject().put("api","csp_XBPQ"),""))
        assertFalse(SourceImportRules.hasJarRuntime(JSONObject().put("api","./py/script.py"),root.getString("spider")))
    }
    @Test fun cspSiteWithExplicitJarDoesNotRequireGlobalSpider(){
        val site=JSONObject().put("api","csp_Guard").put("jar","https://cdn.example.invalid/runtime.jar")
        val root=JSONObject().put("sites",JSONArray().put(site))
        assertEquals(SourceImportState.Unverified,SourceImportRules.inspect(root).single().state)
    }
    @Test fun separateDramaAndShortVideo(){
        assertEquals(SourceKind.Drama,SourceImportRules.siteKind(JSONObject().put("name","独立短剧")))
        assertEquals(SourceKind.Video,SourceImportRules.siteKind(JSONObject().put("name","短视频")))
        assertEquals(SourceKind.Library,SourceImportRules.siteKind(JSONObject().put("kind","webdav")))
    }
    @Test fun dataOnlyEndpointsAreRecognizedWithoutExecutingPlugins(){
        assertNull(SourceImportRules.siteEndpoint(JSONObject().put("type",3).put("api","csp_remote")))
        assertEquals(SourceImportState.Unverified,SourceImportRules.inspect(JSONObject().put("sites",org.json.JSONArray().put(JSONObject().put("type",3).put("api","csp_Douban"))))[0].state)
        assertNull(SourceImportRules.siteEndpoint(JSONObject().put("type",3).put("api","https://example.com/code.js")))
        assertEquals("https://example.com/api",SourceImportRules.siteEndpoint(JSONObject().put("type",4).put("api","https://example.com/api")))
    }
    @Test fun jsSitesAreRecognizedByApiNotByType(){
        // FongMi BaseLoader.isJs(): api contains .js, whatever "type" says.
        val site=JSONObject().put("name","短剧JS").put("api","https://cdn.example.invalid/drpy.js?ver=2")
        assertEquals(SourceEngine.JavaScript,SourceEngine.site(site))
        assertEquals(SourceEngine.JavaScript,SourceEngine.site(site.put("type",0)))
        assertEquals(SourceEngine.JavaScript,SourceEngine.site(site.put("api","./js/spider.mjs")))
        assertTrue(SourceImportRules.isJsApi("https://cdn.example.invalid/a.js"))
        assertTrue(SourceImportRules.isJsApi("https://cdn.example.invalid/a.js/v1"))
        assertFalse(SourceImportRules.isJsApi("https://cdn.example.invalid/api.json"))
        assertFalse(SourceImportRules.isJsApi("node:https://cdn.example.invalid/a.js"))
        val root=JSONObject().put("sites",JSONArray().put(JSONObject().put("name","JS站").put("api","https://cdn.example.invalid/a.js")))
        assertEquals(SourceImportState.Unverified,SourceImportRules.inspect(root).single().state)
    }
    @Test fun kindUsesCategoriesAndLiveKeywords(){
        assertEquals(SourceKind.Drama,SourceImportRules.siteKind(JSONObject().put("name","追剧")
            .put("categories",JSONArray().put("短剧").put("电影"))))
        assertEquals(SourceKind.Live,SourceImportRules.siteKind(JSONObject().put("name","央视频道")))
        assertEquals(SourceKind.Live,SourceImportRules.siteKind(JSONObject().put("name","某卫视")))
        assertEquals(SourceKind.Film,SourceImportRules.siteKind(JSONObject().put("name","热播剧集")
            .put("categories",JSONArray().put("电影").put("电视剧"))))
    }
    @Test fun headersStayOnAuthorizedOrigin(){
        val access=SourceAccess("https://example.com:443",authorization="Bearer test")
        assertEquals("Bearer test",access.headers("https://example.com/api")["Authorization"])
        assertTrue(access.headers("https://other.example.com/api").isEmpty())
        assertTrue(access.headers("http://example.com/api").isEmpty())
        assertTrue(access.headers("https://example.com:444/api").isEmpty())
    }
}
