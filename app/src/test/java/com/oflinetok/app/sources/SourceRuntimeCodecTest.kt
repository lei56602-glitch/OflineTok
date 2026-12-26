package com.oflinetok.app.sources
import org.junit.Test
import org.junit.Assert.*
import org.json.*

class SourceRuntimeCodecTest{
    private val id="12345678-abcd-abcd-abcd-123456789abc"
    @Test fun catalogueAndOpaqueEpisode(){
        val old=MediaSource("local","测试","",SourceKind.Film,emptyList(),runtimeId=id)
        val result=SourceRuntimeCodec.catalog(old,JSONObject("""{"class":[{"type_name":"短剧","type_id":"2"}],"list":[{"vod_id":"abc","vod_name":"样片","type_name":"短剧","vod_pic":"https://example.invalid/cover.webp"}],"page":1,"pagecount":2}"""),1,"")
        assertEquals("2",result.categories["短剧"])
        assertEquals(2,result.pageCount)
        val row=result.items.single()
        assertEquals(SourceKind.Drama,row.kind)
        assertEquals("https://example.invalid/cover.webp",row.cover)
        val detail=SourceRuntimeCodec.detail(row,id,JSONObject().put("list",JSONArray().put(JSONObject().put("vod_id","abc").put("vod_play_from","线路一").put("vod_play_url","第1集"+'$'+"opaque-id"))))
        assertEquals(Triple(id,"线路一","opaque-id"),SourceRuntimeCodec.decode(detail.episodes.single().lines.single().url))
    }
    @Test fun fongMiArtworkRetainsRelativeAndNestedPoster() {
        val source=MediaSource("local","影视","",SourceKind.Film,emptyList(),
            origin="https://example.org/config/dj.json",runtimeId=id)
        val catalog=JSONObject("""{"list":[{"vod_id":"ep1","vod_name":"剧集","vod_pic":"../posters/episode.webp"}]}""")
        val item=SourceRuntimeCodec.catalog(source,catalog,1,"").items.single()
        assertEquals("https://example.org/posters/episode.webp",item.cover)
        val details=JSONObject().put("list",JSONArray().put(JSONObject()
            .put("vod_id","ep1")
            .put("poster",JSONObject().put("url","./covers/detail.jpg"))
            .put("vod_play_from","主线")
            .put("vod_play_url","第一集"+36.toChar()+"stream-id")))
        val detail=SourceRuntimeCodec.detail(item,id,details,source.origin)
        assertEquals("https://example.org/config/covers/detail.jpg",detail.cover)
        assertTrue(detail.episodes.isNotEmpty())
    }
    @Test fun fongMiSingleDetailWithoutMatchingVodIdCanStillOpenEpisodes(){
        val source=SourceMedia("movie","示例短剧",kind=SourceKind.Drama,episodes=emptyList(),remoteId="catalog-id")
        val single=JSONObject().put("list",JSONArray().put(JSONObject()
            .put("vod_name","示例短剧")
            .put("vod_play_from","主线")
            .put("vod_play_url","第1集"+36.toChar()+"play-opaque")))
        val detail=SourceRuntimeCodec.detail(source,id,single)
        assertEquals("示例短剧",detail.title)
        assertEquals(1,detail.episodes.size)
        assertEquals("play-opaque",SourceRuntimeCodec.decode(detail.episodes.single().lines.single().url).third)
        val ambiguous=JSONObject().put("list",JSONArray().put(JSONObject().put("vod_id","unrelated-1"))
            .put(JSONObject().put("vod_id","unrelated-2")))
        assertTrue(runCatching{SourceRuntimeCodec.detail(source,id,ambiguous)}.isFailure)
    }
    @Test fun acceptsCatVodSingleObjectAndNestedDetail(){
        val old=MediaSource("local","短剧","",SourceKind.Drama,emptyList(),runtimeId=id)
        val single=JSONObject().put("list",JSONObject().put("vod_id","one")
            .put("vod_name","第一部").put("vod_pic","https://img.invalid/a.webp"))
        val item=SourceRuntimeCodec.catalog(old,single,1,"").items.single()
        assertEquals("one",item.remoteId)
        assertEquals("https://img.invalid/a.webp",item.cover)
        val raw=JSONObject().put("data",JSONObject().put("list",JSONArray().put(JSONObject()
            .put("vod_id","one").put("vod_name","第一部")
            .put("vod_play_from","主线").put("vod_play_url","第1集"+36.toChar()+"media-id"))))
        val detail=SourceRuntimeCodec.detail(item,id,raw)
        assertEquals(1,detail.episodes.size)
        assertEquals("media-id",SourceRuntimeCodec.decode(detail.episodes.single().lines.single().url).third)
        val root=JSONObject().put("vod_id","one").put("vod_name","第一部")
            .put("vod_play_from","主线").put("vod_play_url","第2集"+36.toChar()+"media-two")
        assertEquals("media-two",SourceRuntimeCodec.decode(
            SourceRuntimeCodec.detail(item,id,root).episodes.single().lines.single().url).third)
    }

    @Test fun stickyAutoSelectedCategorySurvivesLaterPagesAndRespectsFilters(){
        val source=MediaSource("local","演示影视","",SourceKind.Film,emptyList(),
            runtimeId=id,categories=mapOf("热门" to "empty","短剧" to "short","电影" to "film"))
        val first=JSONObject("""{"class":[{"type_name":"热门","type_id":"empty"},{"type_name":"短剧","type_id":"short"},{"type_name":"电影","type_id":"film"}],
            "list":[{"vod_id":"one","vod_name":"演示短剧","type_name":"短剧"}],
            "page":1,"pagecount":3,"_xiaoliFallbackCategory":"short"}""")
        val initial=SourceRuntimeCodec.catalog(source,first,1,"")
        assertEquals("short",initial.runtimeAutoCategory)
        assertEquals("",SourceRuntimeCodec.categoryForRequest(initial,1,"",""))
        assertEquals("short",SourceRuntimeCodec.categoryForRequest(initial,2,"",""))
        assertEquals("film",SourceRuntimeCodec.categoryForRequest(initial,2,"电影",""))
        assertEquals("",SourceRuntimeCodec.categoryForRequest(initial,2,"","演示"))
        assertEquals("",SourceRuntimeCodec.categoryForRequest(source,2,"",""))
        val second=SourceRuntimeCodec.catalog(initial,JSONObject("""{"list":[{"vod_id":"two","vod_name":"后续集"}],"page":2,"pagecount":3}"""),2,"")
        assertEquals("short",second.runtimeAutoCategory)
        assertEquals("short",SourceRuntimeCodec.categoryForRequest(second,3,"",""))
        // Refreshing an unfiltered first page with no fallback clears a stale selection.
        val refreshed=SourceRuntimeCodec.catalog(second,JSONObject("""{"list":[{"vod_id":"new","vod_name":"热门新剧"}]}"""),1,"")
        assertEquals("",refreshed.runtimeAutoCategory)
        assertEquals("",SourceRuntimeCodec.categoryForRequest(refreshed,2,"",""))
    }

    @Test fun quickJsArtworkUsesScriptOriginNotConfigLocation() {
        val source=MediaSource("script","同步JS目录","https://scripts.example.invalid/plugins/demo.js",
            SourceKind.Film,emptyList(),origin="https://config.example.invalid/root/config.json",
            engine=SourceEngine.JavaScript,runtimeId=id)
        val result=SourceRuntimeCodec.catalog(source,JSONObject("""{"list":[
            {"vod_id":"d1","vod_name":"短剧演示","vod_pic":"./covers/hero.webp"}]}"""),1,"")
        assertEquals("https://scripts.example.invalid/plugins/covers/hero.webp",result.items.single().cover)
    }

    @Test fun directMediaOnly(){
        assertEquals("https://example.invalid/test.mp4",SourceRuntimeCodec.playUrl(JSONObject("""{"parse":0,"url":"https://example.invalid/test.mp4"}""")))
        for(raw in listOf("""{"parse":1,"url":"https://example.invalid/"}""","""{"parse":0,"url":"file:///data/private"}""","""{"parse":0,"url":"https://example.invalid/","header":{"Cookie":"secret"}}""")){
            assertTrue(runCatching{SourceRuntimeCodec.playUrl(JSONObject(raw))}.isFailure)
        }
    }
}
