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
    @Test fun directMediaOnly(){
        assertEquals("https://example.invalid/test.mp4",SourceRuntimeCodec.playUrl(JSONObject("""{"parse":0,"url":"https://example.invalid/test.mp4"}""")))
        for(raw in listOf("""{"parse":1,"url":"https://example.invalid/"}""","""{"parse":0,"url":"file:///data/private"}""","""{"parse":0,"url":"https://example.invalid/","header":{"Cookie":"secret"}}""")){
            assertTrue(runCatching{SourceRuntimeCodec.playUrl(JSONObject(raw))}.isFailure)
        }
    }
}
