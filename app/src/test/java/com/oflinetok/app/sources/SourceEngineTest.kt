package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourceEngineTest{
    private val origin="http://example.invalid/config"
    private fun pending(id:String,name:String,key:String="")=MediaSource(id,name,"",SourceKind.Film,emptyList(),state=SourceImportState.Unsupported,origin=origin,stationKey=key,engine=SourceEngine.Csp)
    private fun media()=SourceMedia("movie","Authorized example",kind=SourceKind.Film,episodes=listOf(SourceEpisode("正片",listOf(SourceLine("官方线路","https://example.invalid/video.mp4")))))
    private fun feed(name:String,key:String="",origin:String=this.origin)=MediaSource("bridge-"+name,name,"https://provider.example.invalid/catalog",SourceKind.Film,listOf(media()),engine=SourceEngine.Bridge,bridgeTarget=SourceBridgeTarget(origin,key,name))

    @Test fun identifiesProtocolsWithoutLoadingExecutableCode(){
        fun engine(api:String,type:Int=3)=SourceEngine.site(JSONObject().put("api",api).put("type",type))
        assertEquals(SourceEngine.Csp,engine("csp_Example"))
        assertEquals(SourceEngine.RulePlugin,engine("csp_XBPQ"))
        assertEquals(SourceEngine.JavaScript,engine("./rules/example.js"))
        assertEquals(SourceEngine.JavaScript,engine("https://example.invalid/a.js?ver=2",0))
        assertEquals(SourceEngine.CmsJson,engine("https://example.invalid/api.json",1))
        assertEquals(SourceEngine.Node,engine("node:https://example.invalid/a.js",3))
        assertTrue(SourceEngine.Node.needsProvider)
        assertEquals(SourceEngine.Python,engine("https://example.invalid/a.py"))
        assertEquals(SourceEngine.Lua,engine("test.lua"))
        assertEquals(SourceEngine.Wasm,engine("test.wasm"))
        assertEquals(SourceEngine.CmsXml,engine("https://example.invalid/data",0))
        assertEquals(SourceEngine.CmsJson,engine("https://example.invalid/data",1))
        assertEquals(SourceEngine.NativeDouban,engine("csp_Douban"))
        assertEquals(SourceEngine.NativeDouban,engine("csp_YGP"))
        assertEquals(SourceEngine.Native360,engine("csp_SP360"))
        assertEquals(SourceEngine.Native360,engine("csp_Gz360"))
        assertEquals(SourceEngine.NativeBili,engine("csp_Bili"))
        assertEquals(SourceEngine.NativeHtml,SourceEngine.site(JSONObject().put("api","csp_Czsapp").put("type",3).put("ext","https://vod.example.invalid")))
        assertTrue(SourceEngine.Csp.needsProvider)
        assertFalse(SourceEngine.CmsJson.needsProvider)
        assertEquals(SourceKind.Plugin,SourceImportRules.siteKind(JSONObject().put("api","csp_Config").put("name","配置管理")))
        assertEquals(SourceKind.Drama,SourceImportRules.siteKind(JSONObject().put("api","csp_AppDrama2").put("name","干饭APP")))
        assertEquals(SourceKind.Video,SourceImportRules.siteKind(JSONObject().put("api","csp_SsspGuard").put("name","短视频")))
        assertEquals(SourceKind.Live,SourceImportRules.siteKind(JSONObject().put("api","csp_LiveGzGuard").put("name","看球")))
        assertEquals(SourceKind.Plugin,SourceImportRules.siteKind(JSONObject().put("api","csp_BpanSoGuard").put("name","盘他嘟嘟")))
        assertEquals(SourceKind.Live,SourceImportRules.siteKind(JSONObject().put("name","网络直播")))
    }

    @Test fun bridgeManifestOnlyAcceptsExplicitDataInterfaces(){
        val manifest=JSONObject("""{"schema":"xiaoli.source-bridge.v1","origin":"http://example.invalid/config","plugins":[
          {"id":"one","siteKey":"movie","siteName":"影视","format":"cms-json","api":"https://provider.example.invalid/catalog","kind":"Film"},
          {"id":"two","siteName":"错误","format":"media-json","api":"https://provider.example.invalid/code.py"},
          {"id":"three","siteName":"不安全","format":"cms-json","api":"http://provider.example.invalid/api"},
          {"id":"four","format":"cms-json","api":"https://provider.example.invalid/api"}
        ]}""")
        val r=requireNotNull(SourcePluginManifest.inspect(manifest,""))
        assertEquals(3,r.unsupported)
        assertEquals(SourceBridgeTarget(origin,"movie","影视"),r.adapters.single().target)
    }

    @Test fun preservesIdentityAndNeverCrossesPrivateBoundary(){
        val public=pending("public","站点 A","a")
        val private=pending("private","站点 A","a")
        val other=pending("other","其他","b")
        val result=SourceBridgeMerge.connect(listOf(public,private,other),listOf(feed("站点 A","a")),setOf("private"),false)
        assertEquals(listOf("public","private","other"),result.sources.map{it.id})
        assertEquals(SourceImportState.Ready,result.sources[0].state)
        assertEquals(SourceEngine.Bridge,result.sources[0].engine)
        assertNull(result.sources[0].bridgeTarget)
        assertEquals(private,result.sources[1])
        val hiddenResult=SourceBridgeMerge.connect(listOf(public,private,other),listOf(feed("站点 A","a")),setOf("private"),true)
        assertEquals("private",hiddenResult.connected.single().id)
        assertEquals(public,hiddenResult.sources[0])
    }

    @Test fun migratesOldUniqueNameButRejectsAmbiguousOrUnresolved(){
        val original=pending("legacy","旧站点")
        val result=SourceBridgeMerge.connect(listOf(original),listOf(feed("旧站点","new-key")),emptySet(),false)
        assertEquals("legacy",result.connected.single().id)
        assertEquals("new-key",result.connected.single().stationKey)
        assertThrows(IllegalArgumentException::class.java){
            SourceBridgeMerge.connect(listOf(original,original.copy(id="duplicate")),listOf(feed("旧站点")),emptySet(),false)
        }
        assertThrows(IllegalArgumentException::class.java){
            SourceBridgeMerge.connect(listOf(original),listOf(feed("旧站点").copy(state=SourceImportState.Failed)),emptySet(),false)
        }
        assertThrows(IllegalArgumentException::class.java){
            SourceBridgeMerge.connect(listOf(original),listOf(feed("旧站点",origin="http://else.invalid/config")),emptySet(),false)
        }
    }
}
