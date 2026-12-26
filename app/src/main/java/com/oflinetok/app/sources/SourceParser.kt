package com.oflinetok.app.sources

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * TVBoxOSC-style playback model ported from the open-source TVBox scheme:
 * - config `parses[]` / `flags[]` (global parse APIs and VIP platform flags);
 * - per-site `playUrl` (parser hint: `json:...`, `parse:名称`, or a play-page prefix);
 * - `playerContent` result (`parse` / `jx` / `url` / `header`);
 * - type 1 JSON parse API (`GET parser + URLEncoder.encode(url)`) and type 0 page sniffing.
 *
 * Only declared HTTP(S) parse APIs and the system WebView are used. No remote JAR / DEX /
 * QuickJS / Python plugin is downloaded or executed.
 */
internal data class SourceParseRule(
    val name:String="",
    val type:Int=0,
    val url:String="",
    val flags:List<String> = emptyList(),
    val ext:String=""
){
    fun json()=JSONObject().put("name",name).put("type",type).put("url",url).put("flags",JSONArray(flags)).put("ext",ext)
    companion object{
        fun parse(o:JSONObject?):SourceParseRule?{
            if(o==null)return null
            val url=o.optString("url").trim()
            if(url.isBlank()||url.length>2048)return null
            val rawExt=o.opt("ext")
            val extJson=when(rawExt){
                is JSONObject->rawExt
                is String->runCatching{JSONObject(rawExt)}.getOrNull()
                else->null
            }
            val flagArray=extJson?.optJSONArray("flag")
            val flags=if(flagArray==null)emptyList() else (0 until minOf(flagArray.length(),64)).mapNotNull{flagArray.optString(it).trim().takeIf(String::isNotBlank)}.distinct()
            return SourceParseRule(o.optString("name").trim().take(128),o.optInt("type",0).coerceIn(0,9),url,flags,extJson?.toString()?:(rawExt as? String).orEmpty())
        }
        fun list(array:JSONArray?):List<SourceParseRule> = (0 until minOf(array?.length()?:0,80)).mapNotNull{parse(array?.optJSONObject(it))}
    }
}

internal data class SourceParserConfig(val parses:List<SourceParseRule> = emptyList(),val flags:List<String> = emptyList()){
    val isEmpty get()=parses.isEmpty()&&flags.isEmpty()
    fun json()=JSONObject().put("parses",JSONArray().apply{parses.forEach{put(it.json())}}).put("flags",JSONArray(flags))
    companion object{
        fun parse(root:JSONObject?):SourceParserConfig{
            if(root==null)return SourceParserConfig()
            val flagArray=root.optJSONArray("flags")
            val flags=if(flagArray==null)emptyList() else (0 until minOf(flagArray.length(),80)).mapNotNull{flagArray.optString(it).trim().takeIf(String::isNotBlank)}.distinct()
            return SourceParserConfig(SourceParseRule.list(root.optJSONArray("parses")),flags)
        }
        fun parseArray(array:JSONArray?):List<SourceParseRule> = (0 until minOf(array?.length()?:0,80)).mapNotNull{i->array?.optJSONObject(i)?.let{SourceParseRule.parse(it)}}
        fun parseStringArray(array:JSONArray?):List<String> = if(array==null)emptyList() else (0 until minOf(array.length(),80)).mapNotNull{array.optString(it).trim().takeIf(String::isNotBlank)}.distinct()
        fun parseJson(raw:String?):SourceParserConfig=runCatching{parse(JSONObject(requireNotNull(raw)))}.getOrDefault(SourceParserConfig())
    }
}

/** Candidate handed to the parse chain, mirroring TVBoxOSC `playerContent` + `initParse`. */
internal data class PlayCandidate(
    val url:String,
    val flag:String="",
    val headers:Map<String,String> = emptyMap(),
    val playUrlHint:String="",
    val parse:Boolean=false,
    val jx:Boolean=false,
    /** 插件通过 SpiderApi.webParse() 明确要求宿主用网页嗅探解析该页面。 */
    val webParse:Boolean=false
)

/** SpiderApi.webParse() 生成的 proxy://webparse?flag=...&url=<base64url> 解析结果。 */
internal data class WebParseTarget(val pageUrl:String,val flag:String)

internal data class ParseOutcome(val url:String,val headers:Map<String,String> = emptyMap(),val needsSniff:Boolean=false)

/** Pure TVBoxOSC playback-address rules; Android UI/WebView code stays in [SourcePlayResolver]. */
internal object TvBoxPlay{
    // Same media-URL pattern as TVBoxOSC DefaultConfig.snifferMatch / isVideoFormat().
    private val videoPattern=Regex(
        "http((?!http).){12,}?\\.(m3u8|mp4|flv|avi|mkv|rm|wmv|mpg|m4a|mp3|aac|mpd)\\?.*|"+
        "http((?!http).){12,}\\.(m3u8|mp4|flv|avi|mkv|rm|wmv|mpg|m4a|mp3|aac|mpd)|"+
        "http((?!http).)*?video/tos*|"+
        "http((?!http).){20,}?/m3u8\\?pt=m3u8.*|"+
        "http((?!http).)*?default\\.ixigua\\.com/.*|"+
        "http((?!http).)*?dycdn-tos\\.pstatp[^\\?]*|"+
        "http.*?/player/m3u8play\\.php\\?url=.*|"+
        "http.*?/player/.*?[pP]lay\\.php\\?url=.*|"+
        "http.*?/playlist/m3u8/\\?vid=.*|"+
        "http.*?\\.php\\?type=m3u8&.*|"+
        "http.*?/download\\.aspx\\?.*|"+
        "http.*?/api/up_api.php\\?.*|"+
        "https.*?\\.66yk\\.cn.*|"+
        "http((?!http).)*?netease\\.com/file/.*",
        RegexOption.IGNORE_CASE
    )

    fun isVideoUrl(url:String):Boolean{
        val u=SourceAddress.parse(url)?:return false
        if(u.encodedPath.isBlank())return false
        return videoPattern.containsMatchIn(url)
    }

    private fun headerKey(headers:MutableMap<String,String>,name:String,value:String){
        val key=name.trim().take(128)
        val v=value.trim().take(2048)
        if(key.isBlank()||v.isBlank()||v.any{it=='\n'||it=='\r'})return
        headers.keys.firstOrNull{it.equals(key,true)}?.let{headers.remove(it)}
        headers[key]=v
    }

    fun headersOf(o:JSONObject?):Map<String,String>{
        if(o==null)return emptyMap()
        val result=linkedMapOf<String,String>()
        fun read(raw:Any?){
            val json=when(raw){
                is JSONObject->raw
                is String->runCatching{JSONObject(raw.trim())}.getOrNull()
                else->null
            }?:return
            json.keys().forEach{k->headerKey(result,k,json.optString(k))}
        }
        read(o.opt("header"));read(o.opt("headers"))
        headerKey(result,"User-Agent",o.optString("user-agent"))
        headerKey(result,"Referer",o.optString("referer"))
        return result
    }

    fun mergeHeaders(base:Map<String,String>,extra:Map<String,String>):Map<String,String>{
        val result=linkedMapOf<String,String>()
        (base.entries+extra.entries).forEach{(k,v)->headerKey(result,k,v)}
        return result
    }

    /**
     * TVBox parsers can be hosted by a different origin from the movie site.
     * User-Agent / Referer are safe compatibility hints; credentials must not
     * be forwarded to an unrelated parser/CDN by default.
     */
    fun scopedHeaders(headers:Map<String,String>,fromUrl:String,toUrl:String):Map<String,String>{
        val from=SourceAddress.origin(fromUrl)
        val to=SourceAddress.origin(toUrl)
        if(from.isNotBlank()&&from==to)return headers
        val transferable=setOf("user-agent","referer","accept","accept-language","range")
        return headers.filterKeys{it.lowercase(Locale.ROOT) in transferable}
    }

    /** TVBoxOSC `jsonParse()`: accepts `{"data":{"url":...}}`, `{"url":...}`, plain URL text. */
    fun jsonParse(originalUrl:String,raw:String):ParseOutcome?{
        val text=raw.trim().removePrefix("\uFEFF")
        if(text.isEmpty())return null
        if(!text.startsWith("{")){
            val url=text.substringBefore('\n').trim()
            return if(url.startsWith("http://",true)||url.startsWith("https://",true))ParseOutcome(url.take(4096)) else null
        }
        val root=runCatching{JSONObject(text)}.getOrNull()?:return null
        val data=root.optJSONObject("data")?:root
        var url=data.optString("url").trim().ifBlank{root.optString("url").trim()}
        if(url.startsWith("//"))url="https:"+url
        var sniff=false
        if(url.startsWith("video://",true)){url=url.substring(8);sniff=true}
        if(url.isBlank()||url.length>8192)return null
        if(!(url.startsWith("http://",true)||url.startsWith("https://",true)||url.startsWith("data:application",true)))return null
        val headers=mergeHeaders(headersOf(root),headersOf(data))
        val parse=data.optInt("parse",root.optInt("parse",0))==1
        return ParseOutcome(url,headers,sniff||parse)
    }

    /** TVBoxOSC parser type 1: parse API base + URLEncoder.encode(videoUrl). */
    fun parseApiUrl(ruleUrl:String,target:String):String{
        val encoded=URLEncoder.encode(target,"UTF-8")
        return if(ruleUrl.contains("{url}"))ruleUrl.replace("{url}",encoded) else ruleUrl+encoded
    }

    /** TVBoxOSC parser type 0: load play-page prefix + page URL in WebView. */
    fun sniffPageUrl(ruleUrl:String,target:String):String{
        val base=ruleUrl.trim()
        return when{
            base.isBlank()->target
            base.contains("{url}")->base.replace("{url}",target)
            base.startsWith("http://",true)||base.startsWith("https://",true)||base.startsWith("/")->base+target
            else->target
        }
    }

    /** CMS (type 0/1) rule from TVBoxOSC SourceViewModel.getPlay(). */
    fun cmsCandidate(url:String,flag:String,sitePlayUrl:String,cms:Boolean):PlayCandidate{
        val hint=sitePlayUrl.trim()
        val http=url.startsWith("http://",true)||url.startsWith("https://",true)
        if(!http)return PlayCandidate(url,flag)
        val parse=hint.isNotBlank()||(cms&&!isVideoUrl(url))
        return PlayCandidate(url,flag,emptyMap(),hint,parse,false)
    }

    /**
     * 解析 SpiderApi.webParse() 生成的代理标记：proxy://webparse?flag=...&url=<base64url>。
     * 兼容标准/URL 安全两种 Base64 及缺少 '=' 补位的情况；只接受 http(s) 页面地址。
     */
    fun decodeWebParse(raw:String):WebParseTarget?{
        val value=raw.trim()
        if(!value.startsWith("proxy://webparse",true)&&!value.startsWith("proxy:webparse",true))return null
        val query=value.substringAfter('?',"")
        if(query.isBlank())return null
        var encoded="";var flag=""
        for(part in query.split('&')){
            val i=part.indexOf('=');if(i<=0)continue
            val k=part.substring(0,i).lowercase(Locale.ROOT);val v=part.substring(i+1)
            if(k=="url")encoded=v else if(k=="flag")flag=v
        }
        if(encoded.isBlank())return null
        val text=runCatching{
            var s=if(encoded.contains('%'))java.net.URLDecoder.decode(encoded,"UTF-8") else encoded
            s=s.trim().replace('-','+').replace('_','/').trimEnd('=')
            val pad=(4-s.length%4)%4
            String(java.util.Base64.getDecoder().decode(s+"=".repeat(pad)),Charsets.UTF_8).trim()
        }.getOrNull().orEmpty()
        if(text.isBlank()||text.length>8192||!(text.startsWith("http://",true)||text.startsWith("https://",true)))return null
        val decodedFlag=runCatching{if(flag.contains('%'))java.net.URLDecoder.decode(flag,"UTF-8") else flag}.getOrDefault("").trim().take(128)
        return WebParseTarget(text,decodedFlag)
    }

    /** Normalizes a Type-4 / spider `playerContent` JSON like TVBoxOSC normalizePlayerResult(). */
    fun runtimeCandidate(json:JSONObject):PlayCandidate?{
        val raw=json.opt("url")
        fun usable(v:String)=v.startsWith("http://",true)||v.startsWith("https://",true)||v.startsWith("video://",true)||v.startsWith("proxy://webparse",true)
        var url=when(raw){
            is JSONArray->{
                // TVBox quality list: [name1, url1, name2, url2, ...]
                var picked=""
                var i=1
                while(i<raw.length()){val v=raw.optString(i).trim();if(usable(v)){picked=v;break};i+=2}
                if(picked.isBlank())picked=(0 until raw.length()).map{raw.optString(it).trim()}.firstOrNull{usable(it)}.orEmpty()
                picked
            }
            is String->{
                val s=raw.trim()
                if(s.startsWith("["))runCatching{
                    val a=JSONArray(s);var picked="";var i=1
                    while(i<a.length()){val v=a.optString(i).trim();if(usable(v)){picked=v;break};i+=2}
                    picked
                }.getOrDefault(s) else s
            }
            else->""
        }
        url=url.trim()
        if(url.isBlank())return null
        // 插件声明“该页面交给宿主网页嗅探”：解码成页面地址并标记 webParse，优先走 WebView 嗅探。
        decodeWebParse(url)?.let{target->
            val mergedFlag=target.flag.ifBlank{json.optString("flag").trim()}
            return PlayCandidate(target.pageUrl,mergedFlag,headersOf(json),"",true,false,true)
        }
        var parse=json.has("parse")&&json.optInt("parse",0)==1
        if(url.startsWith("video://",true)){url=url.substring(8);parse=true}
        if(!(url.startsWith("http://",true)||url.startsWith("https://",true)))return null
        val playUrl=json.optString("playUrl").trim()
        val jx=json.optInt("jx",0)==1
        // 本地 /proxy 代理地址本身就是要播放/转发的地址，不能再送进解析器或 WebView。
        val localProxy=(url.startsWith("http://127.0.0.1:",true)||url.startsWith("http://localhost:",true))&&url.contains("/proxy",true)
        if(!json.has("parse")&&playUrl.isBlank()&&!localProxy&&!isVideoUrl(url))parse=true
        return PlayCandidate(url,json.optString("flag").trim(),headersOf(json),playUrl,parse||jx,jx,false)
    }

    /**
     * Picks the parser list exactly like TVBoxOSC `initParse()`:
     * `json:` → JSON parser, `parse:名称` → named parser, other site playUrl → page sniff,
     * otherwise JSON parsers first, WebView sniffers last (flag-matched rules first).
     */
    fun selectRules(parsers:List<SourceParseRule>,flag:String,playUrlHint:String,jx:Boolean):List<SourceParseRule>{
        val hint=playUrlHint.trim()
        if(hint.startsWith("json:")){
            val u=hint.removePrefix("json:").trim()
            return if(u.isBlank())emptyList() else listOf(SourceParseRule("JSON解析",1,u))
        }
        if(hint.startsWith("parse:")){
            val name=hint.removePrefix("parse:").trim()
            return parsers.filter{it.name==name}
        }
        if(hint.isNotBlank()&&hint !in setOf("0","1","web"))return listOf(SourceParseRule("站点解析",0,hint))
        val usable=parsers.filter{it.type==1||it.type==0}
        if(usable.isEmpty())return emptyList()
        val flagged=if(flag.isBlank())emptyList() else usable.filter{it.flags.isNotEmpty()&&it.flags.contains(flag)}
        val ordered=if(flagged.isNotEmpty())flagged+usable.filter{it !in flagged}else usable
        return (ordered.filter{it.type==1}+ordered.filter{it.type==0}).distinctBy{it.name to it.url}
    }
}
