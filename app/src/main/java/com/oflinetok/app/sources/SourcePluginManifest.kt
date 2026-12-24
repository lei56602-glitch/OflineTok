package com.oflinetok.app.sources

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Data-only adapter registry. An entry names an already implemented protocol;
 * it never loads or executes third-party JS, JAR, DEX or native libraries.
 */
internal object SourcePluginManifest {
    enum class Format {
        CMS_JSON, CMS_XML, PLAYLIST, MEDIA_JSON, DIRECT;
        companion object {
            fun parse(value:String):Format?=when(value.trim().lowercase(Locale.ROOT)){
                "cms-json","json-cms"->CMS_JSON
                "cms-xml","xml-cms"->CMS_XML
                "playlist","m3u","m3u8","txt","pls","xspf"->PLAYLIST
                "media-json","catalog-json"->MEDIA_JSON
                "direct","media"->DIRECT
                else->null
            }
        }
    }
    data class Adapter(val key:String,val name:String,val format:Format,val endpoint:String,
        val kind:String,val categories:List<String>,val target:SourceBridgeTarget?=null)
    data class Result(val adapters:List<Adapter>,val unsupported:Int,val total:Int)

    private fun address(base:String,value:String):String?=runCatching{
        if(value.isBlank())return null
        val raw=URI(value.trim())
        val uri=if(raw.isAbsolute)raw else URI(base).resolve(raw)
        // The new plugin contract is HTTPS-only. Existing media import retains its old policy.
        require(uri.scheme.equals("https",true)&&!uri.host.isNullOrBlank()&&uri.userInfo==null)
        val path=uri.path.orEmpty().lowercase(Locale.ROOT)
        require(!SourceFormat.byName(path).executable&&!path.endsWith(".html")&&!path.endsWith(".htm"))
        uri.toASCIIString()
    }.getOrNull()

    fun inspect(root:JSONObject,base:String):Result?{
        val array=root.optJSONArray("plugins")?:return null
        val schema=root.optString("schema")
        // Unknown plugin ecosystems remain metadata only; format names are not guessed.
        val bridge=schema=="xiaoli.source-bridge.v1"
        if(!bridge&&schema!="xiaoli.source-adapter.v1")return Result(emptyList(),array.length(),array.length())
        val accepted=mutableListOf<Adapter>()
        var unsupported=0
        val seen=hashSetOf<String>()
        for(index in 0 until array.length().coerceAtMost(100)){
            val item=array.optJSONObject(index)
            if(item==null){unsupported++;continue}
            val format=Format.parse(item.optString("format"))
            val endpoint=address(base,item.optString("api").ifBlank{item.optString("url")})
            val key=item.optString("id").trim().ifBlank{"adapter-${index+1}"}
            val target=if(bridge)SourceBridgeTarget.from(root.optString("origin"),item.optString("siteKey"),item.optString("siteName"))else null
            if(format==null||endpoint==null||bridge&&target==null||!seen.add(key)){unsupported++;continue}
            val categories=item.optJSONArray("categories")?.let{a->
                (0 until a.length().coerceAtMost(200)).map{a.optString(it).trim()}.filter{it.isNotBlank()}.distinct()
            }.orEmpty()
            accepted.add(Adapter(key,item.optString("name").ifBlank{key},format,endpoint,item.optString("kind"),categories,target))
        }
        return Result(accepted,unsupported+(array.length()-100).coerceAtLeast(0),array.length())
    }
}
