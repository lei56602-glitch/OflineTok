package com.oflinetok.app.sources
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class SourceFormatTest{
    @Test fun detectsExecutableExtensionsWithoutExecuting(){
        for(ext in listOf("js","jar","py","lua","wasm","dex","apk","so","zip")){
            assertTrue(ext,SourceFormat.byName("https://example.org/test."+ext+"?v=1").executable)
        }
        assertFalse(SourceFormat.byName("test.m3u8").executable)
    }
    @Test fun identifiesHtmlAndPlaylistContent(){
        assertEquals(SourceFormat.Type.WEB,SourceFormat.byContent("<!DOCTYPE html><html>"))
        assertEquals(SourceFormat.Type.M3U,SourceFormat.byContent("#EXTM3U"))
        assertEquals(SourceFormat.Type.PLS,SourceFormat.byContent("[playlist]"))
        assertEquals(SourceFormat.Type.KODI,SourceFormat.byContent("<addon id='test'/>"))
    }
    @Test fun scriptCatalogueMetadataOnly(){
        val entries=SourceFormat.pluginEntries(JSONObject("""{"plugins":[{"name":"Test","url":"https://example.org/test.js"},{"name":"Python","url":"https://example.org/test.py"}]}"""))
        assertEquals(listOf(SourceFormat.Type.JS,SourceFormat.Type.PY),entries.map{it.second})
    }
}
