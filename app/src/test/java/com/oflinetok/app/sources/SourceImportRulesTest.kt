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
    @Test fun headersStayOnAuthorizedOrigin(){
        val access=SourceAccess("https://example.com:443",authorization="Bearer test")
        assertEquals("Bearer test",access.headers("https://example.com/api")["Authorization"])
        assertTrue(access.headers("https://other.example.com/api").isEmpty())
        assertTrue(access.headers("http://example.com/api").isEmpty())
        assertTrue(access.headers("https://example.com:444/api").isEmpty())
    }
}
