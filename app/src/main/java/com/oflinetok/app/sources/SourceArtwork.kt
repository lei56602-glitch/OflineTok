package com.oflinetok.app.sources

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Resolve only image addresses explicitly declared by a playlist or its programme guide. */
internal object SourceArtwork {
    val coverKeys=listOf("cover","poster","logo","tvg-logo","tvg_logo","tvgLogo","tvg-logo-url","tvg_logo_url",
        "logoUrl","logo_url","channelLogo","channel_logo","channelIcon","icon","thumbnail","thumb","thumbnail_url",
        "thumb_url","image","imageUrl","image_url","coverUrl","cover_url","posterUrl","poster_url","vod_pic","pic","pic_url",
        "picture","img","img_url")
    private val schemePattern=Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val attributePatterns=java.util.concurrent.ConcurrentHashMap<String,Regex>()
    fun resolve(base:String,raw:String):String{
        val value=raw.trim().removeSurrounding("\"").removeSurrounding("'").replace("&amp;","&")
        if(value.isBlank()||value.equals("null",true)||value.equals("none",true)||value=="-"||
            value.startsWith("#")||value.any{it=='\r'||it=='\n'})return ""
        return runCatching{
            val url=when{
                value.startsWith("//")->URL((if(base.startsWith("http:",true))"http:"else"https:")+value)
                schemePattern.containsMatchIn(value)->URL(value)
                base.isNotBlank()->URL(URL(base),value)
                else->return ""
            }
            url.toExternalForm().takeIf{url.protocol.lowercase(Locale.ROOT) in setOf("http","https")&&
                url.host.isNotBlank()&&url.userInfo==null}.orEmpty()
        }.getOrDefault("")
    }
    fun attribute(s:String,key:String):String{
        val pattern=attributePatterns.computeIfAbsent(key){
            Regex("(?:^|\\s)"+Regex.escape(key)+"\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,]+))",RegexOption.IGNORE_CASE)
        }
        return pattern.find(s)?.groupValues?.drop(1)?.firstOrNull{it.isNotEmpty()}.orEmpty()
    }
    fun extInfTitle(line:String):String{
        var quote:Char?=null
        for(i in line.indices){
            val c=line[i]
            if(quote!=null){if(c==quote)quote=null}
            else if(c=='"'||c=='\'')quote=c
            else if(c==',')return line.substring(i+1).trim()
        }
        return ""
    }
    fun coverFromM3u(base:String,line:String):String{
        return listOf("tvg-logo","tvg_logo","tvg-logo-url","logo","logo-url","logo_url","cover","poster","image","thumbnail")
            .firstNotNullOfOrNull{key->resolve(base,attribute(line,key)).takeIf{it.isNotBlank()}}.orEmpty()
    }
    private fun candidate(base:String,value:Any?,depth:Int):String{
        if(depth>2)return ""
        return when(value){
            is String->resolve(base,value)
            is JSONObject->(listOf("url","src","path","uri")+coverKeys).firstNotNullOfOrNull{
                candidate(base,value.opt(it),depth+1).takeIf{it.isNotBlank()}
            }.orEmpty()
            is JSONArray->(0 until value.length().coerceAtMost(8)).firstNotNullOfOrNull{
                candidate(base,value.opt(it),depth+1).takeIf{it.isNotBlank()}
            }.orEmpty()
            else->""
        }
    }
    fun jsonCover(base:String,o:JSONObject):String=coverKeys.firstNotNullOfOrNull{
        candidate(base,o.opt(it),0).takeIf{it.isNotBlank()}
    }.orEmpty()
    fun template(base:String,raw:String,title:String,id:String):String{
        fun encoded(value:String)=URLEncoder.encode(value,"UTF-8").replace("+","%20")
        val expanded=raw.replace("{name}",encoded(title)).replace("{channel}",encoded(title))
            .replace("{id}",encoded(id.ifBlank{title})).replace("{tvg-id}",encoded(id.ifBlank{title}))
        if(expanded.contains('{')||expanded.contains('}'))return ""
        return resolve(base,expanded)
    }
    fun normalizedName(s:String):String=Normalizer.normalize(s,Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[\\s_\\-]+"),"").trim()
}
