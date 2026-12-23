package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourcePluginManifestTest {
    @Test fun detectsForeignScriptManifestWithoutExecutingIt(){
        val result=SourcePluginManifest.inspect(JSONObject("""{"plugins":[{"id":"one","url":"https://example.org/plugin.js"}]}"""),"")!!
        assertEquals(1,result.total)
        assertEquals(1,result.unsupported)
        assertTrue(result.adapters.isEmpty())
    }

    @Test fun acceptsOnlyExplicitDeclarativeAdapters(){
        val root=JSONObject("""{"schema":"xiaoli.source-adapter.v1","plugins":[
            {"id":"films","name":"Authorized catalog","format":"cms-json","api":"https://example.org/catalog","kind":"Film"},
            {"id":"live","format":"m3u","url":"https://example.org/live.m3u","kind":"Live"},
            {"id":"script","format":"playlist","url":"https://example.org/test.js"},
            {"id":"unknown","format":"execute","url":"https://example.org/api"},
            {"id":"unsafe","format":"direct","url":"file:///private/media.mp4"}
        ]}""")
        val result=SourcePluginManifest.inspect(root,"")!!
        assertEquals(5,result.total)
        assertEquals(3,result.unsupported)
        assertEquals(listOf("films","live"),result.adapters.map{it.key})
        assertEquals(SourcePluginManifest.Format.CMS_JSON,result.adapters.first().format)
    }

    @Test fun resolvesRelativeHttpsAndRejectsDuplicateIds(){
        val root=JSONObject("""{"schema":"xiaoli.source-adapter.v1","plugins":[
            {"id":"one","format":"media-json","api":"catalog.json"},
            {"id":"one","format":"direct","url":"https://example.org/video.mp4"}
        ]}""")
        val result=SourcePluginManifest.inspect(root,"https://example.org/config/index.json")!!
        assertEquals("https://example.org/config/catalog.json",result.adapters.single().endpoint)
        assertEquals(1,result.unsupported)
    }
}
