package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourceBrowsePolicyTest {
    private fun movie(title:String="示例电影",year:String="",kind:SourceKind=SourceKind.Film) =
        SourceMedia("movie",title,kind=kind,episodes=listOf(SourceEpisode("正片",listOf(SourceLine("线路一","https://example.invalid/sample.mp4")))),metadata=SourceMetadata(year=year))
    private fun station(id:String,state:SourceImportState=SourceImportState.Ready,items:List<SourceMedia> = listOf(movie())) =
        MediaSource(id,id,"https://example.invalid/",SourceKind.Film,items,state=state)
    @Test fun pendingDirectoriesNeverEnterPosterGrid(){
        assertFalse(SourceBrowsePolicy.stationAvailable(station("pending",SourceImportState.Unsupported),SourceKind.Film))
        assertFalse(SourceBrowsePolicy.stationAvailable(station("failed",SourceImportState.Failed),SourceKind.Film))
        assertFalse(SourceBrowsePolicy.itemAvailable(movie(kind=SourceKind.Plugin)))
        assertTrue(SourceBrowsePolicy.stationAvailable(station("ready"),SourceKind.Film))
        assertFalse(SourceBrowsePolicy.stationAvailable(station("empty",items=emptyList()),SourceKind.Film))
    }
    @Test fun registeredRuntimeStationIsListedBeforeItsCatalogLoads(){
        val pending=MediaSource("runtime","待加载站点","",SourceKind.Film,emptyList(),state=SourceImportState.Ready,
            runtimeId="00000000-0000-0000-0000-000000000001",runtimeVersion=2,cms=true)
        assertTrue(pending.lazyCatalogSource)
        assertTrue(pending.pendingCatalogLoad)
        assertTrue(SourceBrowsePolicy.stationAvailable(pending,SourceKind.Film))
        val failed=pending.copy(notice="XBPQ 规则文件加载失败")
        assertTrue(failed.lazyCatalogSource)
        assertFalse(failed.pendingCatalogLoad)
        assertTrue(SourceBrowsePolicy.stationAvailable(failed,SourceKind.Film))
    }
    @Test fun defaultAndExplicitStationSelection(){
        val stations=listOf(station("a"),station("b"))
        assertEquals("a",SourceBrowsePolicy.selectedStation(stations,null))
        assertEquals("b",SourceBrowsePolicy.selectedStation(stations,"b"))
        assertEquals("a",SourceBrowsePolicy.selectedStation(stations,"deleted"))
        assertNull(SourceBrowsePolicy.selectedStation(stations,SourceBrowsePolicy.ALL_STATIONS))
    }
    @Test fun exactAlternativesRespectKindAndYear(){
        assertTrue(SourceBrowsePolicy.sameTitle(movie("示例·电影","2026"),movie("示例 电影","2026")))
        assertFalse(SourceBrowsePolicy.sameTitle(movie(year="2026"),movie(year="2025")))
        assertFalse(SourceBrowsePolicy.sameTitle(movie(),movie(kind=SourceKind.Drama)))
        assertFalse(SourceBrowsePolicy.sameTitle(movie(),movie("示例电影2")))
    }
    @Test fun layoutAndLineRetention(){
        assertEquals(3,SourceBrowsePolicy.columns(393,false))
        assertEquals(7,SourceBrowsePolicy.columns(850,true))
        assertEquals(4,SourceBrowsePolicy.columns(500,true))
        val episode=SourceEpisode("第二集",listOf(SourceLine("备用","https://example.invalid/a"),SourceLine("常用","https://example.invalid/b")))
        assertEquals(1,SourceBrowsePolicy.nextLineIndex("常用",episode))
        assertEquals(0,SourceBrowsePolicy.nextLineIndex("已失效",episode))
    }
    @Test fun episodeMergeRetainsProviderAlternatives(){
        val episodes=listOf(
            SourceEpisode("第1集",listOf(SourceLine("主线","https://example.invalid/1.m3u8"))),
            SourceEpisode("第1集",listOf(SourceLine("备线","https://example.invalid/1b.m3u8"))),
            SourceEpisode("第1集",listOf(SourceLine("主线","https://example.invalid/1.m3u8"))),
            SourceEpisode("第2集",listOf(SourceLine("主线","https://example.invalid/2.m3u8")))
        )
        val merged=SourceBrowsePolicy.mergeEpisodeLines(episodes)
        assertEquals(2,merged.size)
        assertEquals("第1集",merged[0].title)
        assertEquals(listOf("主线","备线"),merged[0].lines.map{it.name})
        assertEquals(1,SourceBrowsePolicy.nextLineIndex("备线",merged[0]))
        assertEquals("第2集",merged[1].title)
    }
    @Test fun failedLinesDoNotLoopAndExternalPagesAreSkipped(){
        val episode=SourceEpisode("第1集",listOf(
            SourceLine("主线","https://cdn.invalid/a.m3u8"),
            SourceLine("备用","https://cdn.invalid/b.m3u8"),
            SourceLine("重复地址","https://cdn.invalid/a.m3u8"),
            SourceLine("浏览器","https://web.invalid/watch",external=true),
            SourceLine("后备","https://cdn.invalid/c.m3u8")))
        assertEquals(1,SourceBrowsePolicy.nextUntriedLineIndex(episode,0,setOf("https://cdn.invalid/a.m3u8")))
        assertEquals(4,SourceBrowsePolicy.nextUntriedLineIndex(episode,1,setOf("https://cdn.invalid/a.m3u8","https://cdn.invalid/b.m3u8")))
        assertNull(SourceBrowsePolicy.nextUntriedLineIndex(episode,4,setOf("https://cdn.invalid/a.m3u8","https://cdn.invalid/b.m3u8","https://cdn.invalid/c.m3u8")))
        assertNull(SourceBrowsePolicy.nextUntriedLineIndex(SourceEpisode("仅一条",listOf(episode.lines.first())),0,emptySet()))
    }
    @Test fun autoplaySkipsEmptyAndBrowserOnlyEpisodes(){
        val episodes=listOf(
            SourceEpisode("第1集",listOf(SourceLine("主线","https://example.invalid/1.m3u8"))),
            SourceEpisode("第2集",emptyList()),
            SourceEpisode("第3集",listOf(SourceLine("网页","https://example.invalid/watch/3",external=true))),
            SourceEpisode("第4集",listOf(SourceLine("直链","https://example.invalid/4.m3u8")))
        )
        assertEquals(3,SourceBrowsePolicy.nextPlayableEpisodeIndex(0,episodes)?:-1)
        assertNull(SourceBrowsePolicy.nextPlayableEpisodeIndex(3,episodes))
    }
    @Test fun metadataDoesNotInventScore(){
        val meta=SourceMetadata.parse(JSONObject().put("vod_year","2026").put("vod_score","0").put("vod_actor","示例演员"))
        assertEquals("2026",meta.year);assertEquals("",meta.score);assertEquals("示例演员",meta.actors)
        assertEquals(meta,SourceMetadata.parse(meta.json()))
    }
}
