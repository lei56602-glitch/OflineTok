package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class XbpqDeclarativeTest {
    private val rule=JSONObject("""
    {"主页url":"https://example.invalid/drama",
     "分类url":"https://example.invalid/drama?type={cateId}&page={catePg}&year={year}",
     "分类":"古装&悬疑","分类值":"costume&mystery",
     "数组":"<article&&</article>","标题":"title=\"&&\"",
     "图片":"data-src=\"&&\"","链接":"href=\"&&\"",
     "播放数组":"<section&&</section>",
     "播放列表":"<a&&</a>","播放链接":"href=\"&&\"",
     "播放标题":">&&</a>"}
    """)

    @Test fun parsesCatalogCategoriesRelativeCoversAndDetailsWithoutExecutablePlugins(){
        assertTrue(XbpqDeclarative.supported(rule))
        val catalog="""<article title="春风短剧"><a href="/voddetail/one.html">
          <img data-src="/covers/one.webp"/></a></article>
          <article title="第二部"><a href="./voddetail/two.html"><img data-src="https://cdn.example.invalid/two.jpg"/></a></article>"""
        val original=MediaSource("local","授权短剧","https://example.invalid/rules.json",
            SourceKind.Drama,emptyList(),engine=SourceEngine.RulePlugin,cms=true)
        val found=XbpqDeclarative.catalog(original,rule,catalog,"https://example.invalid/drama/index.html",1,"")
        assertEquals(2,found.items.size)
        assertEquals("春风短剧",found.items.first().title)
        assertEquals("https://example.invalid/voddetail/one.html",found.items.first().remoteId)
        assertEquals("https://example.invalid/covers/one.webp",found.items.first().cover)
        assertEquals(SourceKind.Drama,found.items.first().kind)
        assertEquals("mystery",found.categories["悬疑"])
        val detail="""<section class="play-list">
           <a href="/play/1.html">第一集</a><a href="/play/2.html">第二集</a>
           </section>"""
        val item=XbpqDeclarative.detail(found.items.first(),rule,detail,
            "https://example.invalid/voddetail/one.html")
        assertEquals(listOf("第一集","第二集"),item.episodes.map{it.title})
        assertEquals("https://example.invalid/play/1.html",item.episodes.first().lines.single().url)
        assertTrue(item.episodes.first().lines.single().url.startsWith("https://"))
    }

    @Test fun buildsCategoryAndSearchUrlsWithoutExecutingScripts(){
        assertEquals("https://example.invalid/drama",XbpqDeclarative.pageUrl(rule,1))
        assertEquals("https://example.invalid/drama?type=mystery&page=2&year=",
            XbpqDeclarative.pageUrl(rule,2,"悬疑"))
        assertTrue(runCatching{XbpqDeclarative.pageUrl(rule,2,"")}.isSuccess)
        assertTrue(runCatching{XbpqDeclarative.pageUrl(rule,1,"","关键词")}.isFailure)
    }

    @Test fun complexOrMaliciousExpressionsAreNeverEvaluated(){
        for(expression in listOf("urlDecode(var p&&)","[替换:x>y]&&<",
            "eval(malicious)&&body","js:run&&body")){
            val modified=JSONObject(rule.toString()).put("播放链接",expression)
            assertFalse(XbpqDeclarative.supported(modified))
            assertTrue(runCatching{XbpqDeclarative.detail(
                SourceMedia("a","a",kind=SourceKind.Drama,episodes=emptyList()),
                modified,"<section><a href='/x'>test</a></section>","https://example.invalid/")}.isFailure)
        }
    }

    @Test fun rejectsNonHttpLinksAndRequiresEpisodeList(){
        val sample="""<article title="危险"><a href="javascript:alert(1)">
        <img data-src="file:///data/secret"/></a></article>"""
        val old=MediaSource("s","短剧","https://example.invalid/rules.json",
            SourceKind.Drama,emptyList())
        assertTrue(XbpqDeclarative.catalog(old,rule,sample,"https://example.invalid/",1,"").items.isEmpty())
        val item=SourceMedia("a","没有选集",kind=SourceKind.Drama,episodes=emptyList())
        assertTrue(runCatching{XbpqDeclarative.detail(item,rule,"<body>empty</body>",
            "https://example.invalid/")}.isFailure)
    }
}
