package com.oflinetok.app.sources

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Final playable stream produced by the TVBoxOSC-style load chain. */
internal data class ResolvedStream(val url:String,val headers:Map<String,String> = emptyMap(),val via:String="")

internal object SourcePlayResolver{
    private const val CACHE_TTL_MS=120_000L
    private data class Cached(val stream:ResolvedStream,val at:Long)
    /** 短期解析结果缓存：短时间内切回刚解析过的线路可直接起播，失败结果不缓存。 */
    private val cache=LinkedHashMap<String,Cached>(16,0.75f,true)
    private fun cached(key:String):ResolvedStream?=synchronized(cache){
        val e=cache[key]?:return null
        if(System.currentTimeMillis()-e.at>CACHE_TTL_MS){cache.remove(key);return null}
        e.stream
    }
    private fun remember(key:String,stream:ResolvedStream){synchronized(cache){
        if(stream.url.isBlank())return
        cache[key]=Cached(stream,System.currentTimeMillis())
        while(cache.size>32){val it=cache.entries.iterator();if(it.hasNext()){it.next();it.remove()}else break}
    }}
    private val client=OkHttpClient.Builder()
        .connectTimeout(8,TimeUnit.SECONDS).readTimeout(10,TimeUnit.SECONDS).callTimeout(16,TimeUnit.SECONDS)
        .followRedirects(true).followSslRedirects(false).build()

    fun fetchText(url:String,headers:Map<String,String> = emptyMap(),referer:String=""):String{
        val target=SourceAddress.request(url)?:(if(url.startsWith("http://",true)||url.startsWith("https://",true))url.trim() else error("解析接口地址无效"))
        val builder=Request.Builder().url(target)
            .header("User-Agent","XiaoLiVideo/3.0 (TVBox-compatible)").header("Accept","application/json, text/plain, */*")
        headers.forEach{(k,v)->if(k.isNotBlank()&&v.isNotBlank()&&v.none{it=='\n'||it=='\r'})builder.header(k.take(128),v.take(2048))}
        if(referer.isNotBlank())builder.header("Referer",referer)
        client.newCall(builder.build()).execute().use{response->
            if(!response.isSuccessful)error("解析接口返回 HTTP "+response.code)
            val body=requireNotNull(response.body){"解析接口未返回内容"}
            return SourcePayload.readBytes(body.byteStream(),512*1024).toString(Charsets.UTF_8)
        }
    }

    /**
     * TVBoxOSC playback load chain: playerContent (`parse`/`jx`/`url`/`header`) → parser list
     * (`json:`, `parse:名称`, site `playUrl`) → type 1 JSON parse API → type 0 WebView sniffer.
     */
    suspend fun resolve(context:Context?,source:MediaSource?,line:SourceLine,access:SourceAccess):ResolvedStream{
        val key=line.url+"|"+source?.parseFlags.orEmpty().joinToString(",")
        cached(key)?.let{return it}
        val stream=resolveFresh(context,source,line,access)
        remember(key,stream)
        return stream
    }

    private suspend fun resolveFresh(context:Context?,source:MediaSource?,line:SourceLine,access:SourceAccess):ResolvedStream=withContext(Dispatchers.IO){
        val flag=line.flag.ifBlank{line.name}
        val candidate=when{
            line.url.startsWith(SourceRuntimeCodec.PREFIX)->{
                val ctx=requireNotNull(context){"缺少运行环境"}
                val json=SourceRuntimeClient.playerContent(ctx,line.url,source?.parseFlags.orEmpty())
                TvBoxPlay.runtimeCandidate(json)?.let{c->if(c.flag.isBlank())c.copy(flag=flag)else c}
                    ?:error("内置引擎没有返回可播放地址")
            }
            line.url.startsWith("xtream-item://")->PlayCandidate(XtreamCatalog.playback(line.url,access))
            else->{
                val raw=SourceAddress.request(line.url)?:line.url.trim()
                TvBoxPlay.cmsCandidate(raw,flag,source?.playUrl.orEmpty(),source?.cms==true)
            }
        }
        val http=candidate.url.startsWith("http://",true)||candidate.url.startsWith("https://",true)
        if(!http)return@withContext ResolvedStream(candidate.url,candidate.headers)
        if(candidate.parse.not()&&candidate.jx.not())return@withContext ResolvedStream(candidate.url,candidate.headers)
        // 插件通过 SpiderApi.webParse() 明确要求宿主网页解析：直接用 WebView 嗅探该页面并取媒体地址。
        if(candidate.webParse){
            if(context==null)error("当前环境无法启动网页解析")
            val sniffed=WebSniffResolver.sniff(context,candidate.url,candidate.headers,15000)
            if(sniffed!=null)return@withContext ResolvedStream(sniffed,withCookie(TvBoxPlay.scopedHeaders(candidate.headers,candidate.url,sniffed),sniffed),"网页解析")
            error("网页解析没有拿到视频地址")
        }
        val rules=TvBoxPlay.selectRules(source?.parsers.orEmpty(),flag,candidate.playUrlHint,candidate.jx)
        val errors=mutableListOf<String>()
        if(rules.isEmpty()){
            if(context!=null){
                val sniffed=WebSniffResolver.sniff(context,candidate.url,candidate.headers,15000)
                if(sniffed!=null)return@withContext ResolvedStream(sniffed,withCookie(TvBoxPlay.scopedHeaders(candidate.headers,candidate.url,sniffed),sniffed),"网页嗅探")
            }
            error("未配置可用的解析接口，页面中也没有嗅探到视频地址")
        }
        for(rule in rules){
            when(rule.type){
                1->{
                    val api=TvBoxPlay.parseApiUrl(rule.url,candidate.url)
                    val raw=runCatching{fetchText(api,TvBoxPlay.scopedHeaders(candidate.headers,candidate.url,api),referer=SourceAddress.origin(candidate.url))}
                        .getOrElse{errors.add("解析接口不可用（${rule.name.ifBlank{"JSON解析"}}）");continue}
                    val outcome=TvBoxPlay.jsonParse(candidate.url,raw)
                    if(outcome==null){errors.add("解析接口没有返回视频地址（${rule.name.ifBlank{"JSON解析"}}）");continue}
                    val headers=TvBoxPlay.mergeHeaders(TvBoxPlay.scopedHeaders(candidate.headers,candidate.url,outcome.url),outcome.headers)
                    if(!outcome.needsSniff)return@withContext ResolvedStream(outcome.url,headers,rule.name.ifBlank{"JSON解析"})
                    if(context!=null){
                        val sniffed=WebSniffResolver.sniff(context,outcome.url,headers,12000)
                        if(sniffed!=null)return@withContext ResolvedStream(sniffed,withCookie(TvBoxPlay.scopedHeaders(headers,outcome.url,sniffed),sniffed),"${rule.name.ifBlank{"解析"}}·网页嗅探")
                    }
                    errors.add("解析结果还需要网页嗅探（${rule.name.ifBlank{"解析"}}）")
                }
                0->{
                    if(context==null){errors.add("当前环境无法启动网页嗅探");continue}
                    val page=TvBoxPlay.sniffPageUrl(rule.url,candidate.url)
                    val sniffed=WebSniffResolver.sniff(context,page,TvBoxPlay.scopedHeaders(candidate.headers,candidate.url,page),15000)
                    if(sniffed!=null)return@withContext ResolvedStream(sniffed,withCookie(TvBoxPlay.scopedHeaders(candidate.headers,candidate.url,sniffed),sniffed),rule.name.ifBlank{"网页嗅探"})
                    errors.add("网页嗅探没有拿到视频地址（${rule.name.ifBlank{"网页嗅探"}}）")
                }
                else->errors.add("不支持的解析类型 ${rule.type}")
            }
        }
        // TVBoxOSC SuperParse also loads the original page in WebView when declared parsers fail.
        if(context!=null){
            val sniffed=runCatching{WebSniffResolver.sniff(context,candidate.url,candidate.headers,12000)}.getOrNull()
            if(sniffed!=null)return@withContext ResolvedStream(sniffed,withCookie(candidate.headers,sniffed),"网页嗅探")
        }
        error("解析失败："+(errors.firstOrNull()?:"没有可用的解析方式"))
    }

    private fun withCookie(headers:Map<String,String>,foundUrl:String):Map<String,String>{
        val cookie=WebSniffResolver.cookie(foundUrl)
        if(cookie.isNullOrBlank())return headers
        val merged=headers.toMutableMap()
        merged.keys.firstOrNull{it.equals("Cookie",true)}?.let{merged.remove(it)}
        merged["Cookie"]=cookie
        return merged
    }
}
