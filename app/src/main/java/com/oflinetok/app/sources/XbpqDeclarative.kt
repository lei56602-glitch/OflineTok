package com.oflinetok.app.sources

import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * Safe data-only subset of XBPQ: no JavaScript, Python, remote DEX or code execution.
 * Complex expressions remain the responsibility of an explicitly authorized engine.
 */
internal object XbpqDeclarative {
    private const val MAX_HTML = 2 * 1024 * 1024
    private const val MAX_ITEMS = 160
    private const val MAX_EPISODES = 600

    private fun instruction(raw:String):Pair<String,String> {
        val value=raw.trim()
        require(value.length in 3..300 && value.contains("&&") &&
            !value.contains("[替换:") && !value.contains("urlDecode(",true) &&
            !value.contains("js:",true) && !value.contains("eval(",true) &&
            !value.contains("function(",true)){"规则需要脚本或复杂指令，不能使用声明式引擎"}
        val start=value.substringBefore("&&")
        val end=value.substringAfter("&&")
        require(start.isNotEmpty()&&end.isNotEmpty()){"规则缺少起止标识"}
        return start to end
    }

    fun supported(rule:JSONObject):Boolean=runCatching {
        require(rule.optString("主页url").startsWith("http",true)){"没有主页"}
        listOf("数组","标题","链接","播放数组","播放列表","播放链接")
            .forEach{instruction(rule.optString(it))}
        require(SourceAddress.request(rule.optString("主页url"))!=null){"主页 URL 无效"}
        true
    }.getOrDefault(false)

    private fun pieces(text:String,pattern:String,limit:Int):List<String> {
        require(text.length<=MAX_HTML){"HTML 过大"}
        val (start,end)=instruction(pattern)
        val out=ArrayList<String>()
        var pos=0
        while(pos<text.length&&out.size<limit) {
            val from=text.indexOf(start,pos)
            if(from<0)break
            val stop=text.indexOf(end,from+start.length)
            if(stop<0)break
            val until=stop+end.length
            if(until-from<=24_000)out.add(text.substring(from,until))
            pos=until
        }
        return out
    }

    private fun read(fragment:String,pattern:String):String {
        if(pattern.isBlank())return ""
        val (rawStart,end)=instruction(pattern)
        val concat=rawStart.endsWith("+")
        val start=rawStart.removeSuffix("+")
        val from=fragment.indexOf(start)
        if(from<0)return ""
        val begin=from+start.length
        val finish=fragment.indexOf(end,begin)
        if(finish<0||finish-begin>8000)return ""
        val extracted=fragment.substring(begin,finish)
        return ((if(concat)start else "")+extracted).trim()
    }

    private fun label(text:String)=Jsoup.parseBodyFragment(text).text().trim().take(256)
    private fun address(base:String,text:String):String=SourceAddress.resolve(base,text.trim())?.toString().orEmpty()

    fun categories(rule:JSONObject):Map<String,String> {
        val names=rule.optString("分类").split("&").map(String::trim).filter(String::isNotBlank).take(80)
        val values=rule.optString("分类值").split("&").map(String::trim)
        return names.mapIndexed{i,name->
            name to values.getOrNull(i)?.takeUnless{it=="*"||it.isBlank()}?.take(120).orEmpty().ifBlank{name}
        }.toMap()
    }

    fun pageUrl(rule:JSONObject,page:Int,group:String="",query:String=""):String {
        require(page in 1..10000){"页码无效"}
        val home=rule.optString("主页url")
        val template=when {
            query.isNotBlank()->rule.optString("搜索url").takeIf{it.isNotBlank()}
                ?:error("该规则没有声明式搜索地址")
            group.isNotBlank()||page>1->rule.optString("分类url").takeIf{it.isNotBlank()}
                ?:if(page==1)home else error("该规则未提供分页地址")
            else->home
        }
        val value=template
            .replace("{cateId}",URLEncoder.encode(categories(rule)[group].orEmpty(),"UTF-8"))
            .replace("{catePg}",page.toString())
            .replace("{year}","")
            .replace("{pg}",page.toString())
            .replace("{wd}",URLEncoder.encode(query.take(100),"UTF-8"))
        require(!value.contains("{")&&!value.contains("}")&&
            !value.contains("javascript:",true)){"该分类模板包含无法处理的参数"}
        return SourceAddress.request(value)?:error("XBPQ 页面 URL 无效")
    }

    fun catalog(source:MediaSource,rule:JSONObject,html:String,htmlUrl:String,page:Int,group:String):MediaSource {
        require(supported(rule)){"该 XBPQ 规则需要完整的插件引擎"}
        val fragments=pieces(html,rule.getString("数组"),MAX_ITEMS)
        val list=fragments.mapNotNull{snippet->
            val title=label(read(snippet,rule.getString("标题")))
            val url=address(htmlUrl,read(snippet,rule.getString("链接")))
            if(title.isBlank()||url.isBlank())null else {
                val cover=runCatching{address(htmlUrl,read(snippet,rule.optString("图片")))}.getOrDefault("")
                SourceMedia(url,title,cover,group,kind=source.kind?:SourceKind.Film,
                    episodes=emptyList(),remoteId=url)
            }
        }.distinctBy{it.remoteId}
        val groups=categories(rule)
        return source.copy(items=list,categories=groups,categoryNames=groups.keys.toList(),
            page=page,pageCount=if(list.size>=MAX_ITEMS)page+1 else page,cms=true,
            state=SourceImportState.Ready,notice="")
    }

    fun detail(item:SourceMedia,rule:JSONObject,html:String,htmlUrl:String):SourceMedia {
        require(supported(rule)){"该 XBPQ 规则需要完整的插件引擎"}
        val blocks=pieces(html,rule.getString("播放数组"),24)
        val groups=linkedMapOf<String,MutableList<SourceLine>>()
        var index=0
        for((g,block) in blocks.withIndex()) {
            val episodes=pieces(block,rule.getString("播放列表"),MAX_EPISODES)
            for(snippet in episodes) {
                index++
                val title=runCatching{label(read(snippet,rule.optString("播放标题")))}.getOrDefault("")
                    .ifBlank{"第"+index+"集"}
                val url=address(htmlUrl,read(snippet,rule.getString("播放链接")))
                if(url.isNotBlank())groups.getOrPut(title){mutableListOf()}
                    .add(SourceLine("线路"+(g+1),url,flag="线路"+(g+1)))
            }
        }
        require(groups.isNotEmpty()){"页面没有可识别的剧集，可能需要脚本解析"}
        return item.copy(episodes=groups.map{(name,lines)->SourceEpisode(name,lines.distinctBy{it.url})})
    }
}
