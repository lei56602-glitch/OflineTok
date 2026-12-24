package com.oflinetok.app.sources
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourceArtworkTest{
    @Test fun playlistAttributes(){
        val row="""#EXTINF:-1 tvg-id='c1' group-title="News, Live" logo='/logos/c1.svg',CCTV 1"""
        assertEquals("c1",SourceArtwork.attribute(row,"tvg-id"))
        assertEquals("CCTV 1",SourceArtwork.extInfTitle(row))
        assertEquals("https://example.org/logos/c1.svg",SourceArtwork.coverFromM3u("https://example.org/list.m3u",row))
    }
    @Test fun safeImageAddresses(){
        assertEquals("https://example.org/img/a.png?x=1&y=2",SourceArtwork.resolve("https://example.org/list/main.m3u","../img/a.png?x=1&amp;y=2"))
        assertEquals("https://cdn.example.org/a.svg",SourceArtwork.resolve("https://example.org/list","//cdn.example.org/a.svg"))
        assertEquals("",SourceArtwork.resolve("https://example.org/list","file:///private/a.png"))
        assertEquals("",SourceArtwork.resolve("https://example.org/list","javascript:alert(1)"))
    }
    @Test fun nestedArtworkAndTemplates(){
        val json=JSONObject("""{"channelLogo":{"url":"./logo.svg"}}""")
        assertEquals("https://example.org/api/logo.svg",SourceArtwork.jsonCover("https://example.org/api/channels",json))
        assertEquals("https://example.org/logo/CCTV%201.png",SourceArtwork.template("https://example.org/list","/logo/{name}.png","CCTV 1","c1"))
        assertEquals("cctv1",SourceArtwork.normalizedName("ＣＣＴＶ-1"))
    }
}
