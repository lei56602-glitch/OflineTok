package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URLEncoder

class TvBoxPlayTest{
    @Test fun configParsesParseRulesFlagsAndSitePlayUrlHint(){
        val cfg=SourceParserConfig.parse(JSONObject("""{"flags":["qq","youku","qq"],"parses":[
            {"name":"虾米","type":1,"url":"https://api.invalid/parse?url="},
            {"name":"Web","type":0,"url":"https://web.invalid/play?url="},
            {"name":"限制","type":1,"url":"https://api.invalid/vip?url=","ext":{"flag":["qq"]}},
            {"name":"无地址","type":1,"url":""},
            {"name":"脚本","type":3,"url":"https://plug.invalid/a.js"}
        ]}"""))
        assertEquals(listOf("qq","youku"),cfg.flags)
        assertEquals(4,cfg.parses.size)
        assertEquals(listOf("qq"),cfg.parses[2].flags)
        assertEquals(3,cfg.parses[3].type)
        val restored=SourceParserConfig.parse(cfg.json())
        assertEquals(cfg,restored)
    }

    @Test fun recognisesTvBoxMediaAddresses(){
        assertTrue(TvBoxPlay.isVideoUrl("https://cdn.invalid/a/index.m3u8?token=1"))
        assertTrue(TvBoxPlay.isVideoUrl("https://cdn.invalid/a/movie.mp4"))
        assertTrue(TvBoxPlay.isVideoUrl("https://cdn.invalid/player/m3u8play.php?url=abc"))
        assertFalse(TvBoxPlay.isVideoUrl("https://v.qq.com/x/cover/abc.html"))
        assertFalse(TvBoxPlay.isVideoUrl("https://api.invalid/api.php/provide/vod/?ac=play&id=1"))
        assertFalse(TvBoxPlay.isVideoUrl("rtmp://live.invalid/app/stream"))
        assertFalse(TvBoxPlay.isVideoUrl("https://cdn.invalid/"))
    }

    @Test fun cmsParseDecisionMatchesTvBoxSourceViewModel(){
        val direct="https://cdn.invalid/2026/01/index.m3u8"
        val page="https://v.qq.com/x/cover/abc/xyz.html"
        assertFalse(TvBoxPlay.cmsCandidate(direct,"qq","",true).parse)
        assertTrue(TvBoxPlay.cmsCandidate(page,"qq","",true).parse)
        assertTrue("站点 playUrl 优先",TvBoxPlay.cmsCandidate(direct,"qq","https://web.invalid/play?url=",true).parse)
        assertFalse("非 CMS 播放列表不强行解析",TvBoxPlay.cmsCandidate(page,"主线","",false).parse)
        assertFalse(TvBoxPlay.cmsCandidate("rtmp://live.invalid/app/s","直播","",true).parse)
    }

    @Test fun parserSelectionFollowsTvBoxInitParseHint(){
        val parsers=listOf(
            SourceParseRule("通用1",1,"https://api.invalid/one?url="),
            SourceParseRule("Web",0,"https://web.invalid/play?url="),
            SourceParseRule("企鹅",1,"https://api.invalid/vip?url=",listOf("qq"))
        )
        assertEquals(listOf("JSON解析"),TvBoxPlay.selectRules(parsers,"qq","json:https://api.invalid/j?url=",false).map{it.name})
        assertEquals("https://api.invalid/j?url=",TvBoxPlay.selectRules(parsers,"qq","json:https://api.invalid/j?url=",false).single().url)
        assertEquals(listOf("企鹅"),TvBoxPlay.selectRules(parsers,"qq","parse:企鹅",false).map{it.name})
        assertEquals(listOf("站点解析"),TvBoxPlay.selectRules(parsers,"qq","https://web.invalid/custom?url=",false).map{it.name})
        assertEquals(0,TvBoxPlay.selectRules(parsers,"qq","https://web.invalid/custom?url=",false).single().type)
        val def=TvBoxPlay.selectRules(parsers,"qq","",false)
        assertEquals("企鹅",def.first().name)
        assertEquals(listOf("企鹅","通用1","Web"),def.map{it.name})
        val other=TvBoxPlay.selectRules(parsers,"kuyun","",false)
        assertEquals(listOf("通用1","企鹅","Web"),other.map{it.name})
        assertTrue(TvBoxPlay.selectRules(emptyList(),"qq","",false).isEmpty())
    }

    @Test fun parseApiEncodesTargetOrFillsPlaceholder(){
        val target="https://v.qq.com/x/cover/a.html?x=1"
        assertEquals("https://api.invalid/parse?url="+URLEncoder.encode(target,"UTF-8"),TvBoxPlay.parseApiUrl("https://api.invalid/parse?url=",target))
        assertEquals("https://api.invalid/p?u="+URLEncoder.encode(target,"UTF-8")+"&f=json",TvBoxPlay.parseApiUrl("https://api.invalid/p?u={url}&f=json",target))
        assertEquals("https://web.invalid/play?url=https://v.qq.com/x.html",TvBoxPlay.sniffPageUrl("https://web.invalid/play?url=","https://v.qq.com/x.html"))
        assertEquals("https://v.qq.com/x.html",TvBoxPlay.sniffPageUrl("","https://v.qq.com/x.html"))
    }

    @Test fun jsonParseHandlesDataWrapperHeadersAndVideoScheme(){
        val wrapped=TvBoxPlay.jsonParse("https://v.qq.com/x.html", """{"code":200,"data":{"url":"https://cdn.invalid/x.m3u8","header":{"Referer":"https://v.qq.com"}}}""")
        assertNotNull(wrapped)
        assertEquals("https://cdn.invalid/x.m3u8",wrapped!!.url)
        assertEquals("https://v.qq.com",wrapped.headers["Referer"])
        assertFalse(wrapped.needsSniff)

        val sniff=TvBoxPlay.jsonParse("https://v.qq.com/x.html", """{"parse":1,"url":"https://v.qq.com/x.html","user-agent":"TVBox/1.0","header":"{\"Cookie\":\"a=b\"}"}""")
        assertNotNull(sniff)
        assertTrue(sniff!!.needsSniff)
        assertEquals("TVBox/1.0",sniff.headers["User-Agent"])
        assertEquals("a=b",sniff.headers["Cookie"])

        val video=TvBoxPlay.jsonParse("https://v.qq.com/x.html", """{"url":"video://https://cdn.invalid/v.mp4"}""")
        assertEquals("https://cdn.invalid/v.mp4",video!!.url)
        assertTrue(video.needsSniff)

        val protocolRelative=TvBoxPlay.jsonParse("https://v.qq.com/x.html", """{"url":"//cdn.invalid/a.m3u8"}""")
        assertEquals("https://cdn.invalid/a.m3u8",protocolRelative!!.url)

        assertEquals("https://cdn.invalid/plain.m3u8",TvBoxPlay.jsonParse("https://v.qq.com/x.html","  https://cdn.invalid/plain.m3u8 " )!!.url)
        assertNull(TvBoxPlay.jsonParse("https://v.qq.com/x.html","""{"url":"file:///data/secret"}"""))
        assertNull(TvBoxPlay.jsonParse("https://v.qq.com/x.html","""{"code":403,"msg":"forbidden"}"""))
        assertNull(TvBoxPlay.jsonParse("https://v.qq.com/x.html",""))
    }

    @Test fun runtimeCandidateKeepsPlayerContentFields(){
        val qualities=JSONObject("""{"parse":0,"url":["高清","https://cdn.invalid/q.mp4","标清","https://cdn.invalid/s.mp4"]}""")
        assertEquals("https://cdn.invalid/q.mp4",TvBoxPlay.runtimeCandidate(qualities)!!.url)

        val needsParse=JSONObject("""{"parse":1,"jx":1,"url":"https://v.qq.com/x/cover/a.html","playUrl":"json:https://api.invalid/p?url=","header":{"Referer":"https://v.qq.com","Cookie":"k=v"}}""")
        val candidate=TvBoxPlay.runtimeCandidate(needsParse)!!
        assertTrue(candidate.parse)
        assertTrue(candidate.jx)
        assertEquals("json:https://api.invalid/p?url=",candidate.playUrlHint)
        assertEquals("https://v.qq.com",candidate.headers["Referer"])
        assertEquals("k=v",candidate.headers["Cookie"])

        val direct=JSONObject("""{"parse":0,"url":"https://cdn.invalid/a.mp4","header":{"Cookie":"secret"}}""")
        val directCandidate=TvBoxPlay.runtimeCandidate(direct)!!
        assertFalse(directCandidate.parse)
        assertEquals("secret",directCandidate.headers["Cookie"])

        val implicitWeb=JSONObject("""{"url":"https://v.qq.com/x.html"}""")
        assertTrue(TvBoxPlay.runtimeCandidate(implicitWeb)!!.parse)
        val implicitVideo=JSONObject("""{"url":"https://cdn.invalid/a.mp4"}""")
        assertFalse(TvBoxPlay.runtimeCandidate(implicitVideo)!!.parse)

        val scheme=JSONObject("""{"url":"video://https://cdn.invalid/a.mp4"}""")
        assertEquals("https://cdn.invalid/a.mp4",TvBoxPlay.runtimeCandidate(scheme)!!.url)
        assertTrue(TvBoxPlay.runtimeCandidate(scheme)!!.parse)

        assertNull(TvBoxPlay.runtimeCandidate(JSONObject("""{"url":"file:///data/private"}""")))
        assertNull(TvBoxPlay.runtimeCandidate(JSONObject("""{}""")))
    }

    @Test fun parserRequestsNeverLeakCrossOriginCookiesOrTokens(){
        val headers=mapOf("Cookie" to "session=secret", "Authorization" to "Bearer abc",
            "X-Emby-Token" to "secret-token","Referer" to "https://video.invalid/",
            "User-Agent" to "TVBox/1.0")
        val same=TvBoxPlay.scopedHeaders(headers,"https://video.invalid/watch","https://video.invalid/parse")
        assertEquals(headers,same)
        val other=TvBoxPlay.scopedHeaders(headers,"https://video.invalid/watch","https://parser.invalid/json")
        assertFalse(other.keys.any{it.equals("Cookie",true)||it.equals("Authorization",true)||it.equals("X-Emby-Token",true)})
        assertEquals("TVBox/1.0",other["User-Agent"])
        assertEquals("https://video.invalid/",other["Referer"])
        assertEquals(emptyMap<String,String>(),TvBoxPlay.scopedHeaders(mapOf("Cookie" to "secret"),"invalid","https://parser.invalid/"))
    }

    @Test fun webParseMarkerIsDecodedForSniffing(){
        val page="https://v.qq.com/x/cover/demo.html?x=1&y=2"
        val encoded=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(page.toByteArray(Charsets.UTF_8))
        val marker="proxy://webparse?flag=qq&url=$encoded"
        val decoded=TvBoxPlay.decodeWebParse(marker)
        assertNotNull(decoded)
        assertEquals(page,decoded!!.pageUrl)
        assertEquals("qq",decoded.flag)
        val candidate=TvBoxPlay.runtimeCandidate(JSONObject().put("parse",0).put("url",marker).put("header",JSONObject().put("Referer","https://v.qq.com")))
        assertNotNull(candidate)
        assertEquals(page,candidate!!.url)
        assertEquals("qq",candidate.flag)
        assertTrue(candidate.parse)
        assertTrue(candidate.webParse)
        assertEquals("https://v.qq.com",candidate.headers["Referer"])
        // 非 http(s) 页面与非法 Base64 一律拒绝
        val bad=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("file:///data/secret".toByteArray(Charsets.UTF_8))
        assertNull(TvBoxPlay.decodeWebParse("proxy://webparse?url=$bad"))
        assertNull(TvBoxPlay.decodeWebParse("proxy://webparse?url=%%%"))
        assertNull(TvBoxPlay.decodeWebParse("https://example.invalid/webparse?url=$encoded"))
        // 本地 /proxy 地址不进入解析链
        val local=JSONObject().put("url","http://127.0.0.1:9978/proxy?do=jar&siteKey=abc&id=1")
        val localCandidate=TvBoxPlay.runtimeCandidate(local)
        assertNotNull(localCandidate)
        assertFalse(localCandidate!!.parse)
        assertEquals("http://127.0.0.1:9978/proxy?do=jar&siteKey=abc&id=1",localCandidate.url)
    }

    @Test fun headerMergeOverridesCaseInsensitively(){
        val merged=TvBoxPlay.mergeHeaders(mapOf("Referer" to "https://old.invalid","User-Agent" to "A"),mapOf("referer" to "https://new.invalid","Cookie" to "x=y"))
        assertEquals("https://new.invalid",merged["referer"]?:merged["Referer"])
        assertEquals(1,merged.keys.count{it.equals("referer",true)})
        assertEquals("x=y",merged["Cookie"])
    }
}
