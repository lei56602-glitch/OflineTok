package com.oflinetok.app.sources

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * Normalize HTTP(S) transport addresses, not the original source identifier shown in the UI.
 * HttpUrl canonicalizes internationalized hosts and percent encodes non-ASCII path/query values.
 * Credentials embedded in URLs, malformed schemes and control characters are not accepted.
 */
internal object SourceAddress{
    private val absolute=Regex("^https?://",RegexOption.IGNORE_CASE)
    private val scheme=Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private fun clean(s:String)=s.trim().takeIf{it.isNotBlank()&&it.none{c->c=='\\'||c.code<32||c.code==127}}
    fun parse(raw:String):HttpUrl?{
        val value=clean(raw)?:return null
        if(!absolute.containsMatchIn(value))return null
        val authority=value.substringAfter("://").takeWhile{it!='/'&&it!='?'&&it!='#'}
        if(authority.isBlank()||authority.contains('@'))return null
        return value.toHttpUrlOrNull()?.takeIf{it.username.isEmpty()&&it.password.isEmpty()}
    }
    fun request(raw:String):String?=parse(raw)?.newBuilder()?.fragment(null)?.build()?.toString()
    fun resolve(base:String,value:String):HttpUrl?{
        val raw=clean(value)?:return null
        if(absolute.containsMatchIn(raw))return parse(raw)
        if(scheme.containsMatchIn(raw))return null
        val parent=parse(base)?:return null
        if(raw.startsWith("//"))return parse(parent.scheme+":"+raw)
        return parent.resolve(raw)?.takeIf{it.username.isEmpty()&&it.password.isEmpty()}
    }
    fun redirect(base:String,location:String):String?{
        val previous=parse(base)?:return null
        val next=resolve(base,location)?:return null
        // Do not downgrade secured catalogue/cover requests during a redirect.
        if(previous.isHttps&&!next.isHttps)return null
        return next.newBuilder().fragment(null).build().toString()
    }
    fun sameEndpoint(a:String,b:String):Boolean{
        if(a.isBlank()||b.isBlank())return false
        val x=request(a);val y=request(b)
        return if(x!=null&&y!=null)x==y else a.trim()==b.trim()
    }
    fun origin(raw:String):String{
        val u=parse(raw)?:return ""
        val host=if(u.host.contains(':'))"[${u.host}]"else u.host
        return "${u.scheme}://$host:${u.port}"
    }
    fun diagnosticHost(raw:String):String=parse(raw)?.host.orEmpty()
}

/** Status/host are safe diagnostics: never include path, query, cookies or credentials. */
internal class SourceHttpStatus(val status:Int,val host:String,val redirects:Int):IOException("服务器返回 HTTP "+status)
