package com.oflinetok.app.sources

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** All optional authentication is confined to the chosen HTTPS origin, including redirects. */
internal object SourceHttp{
    private val scoped=setOf("Authorization","Cookie","Referer","X-Emby-Token","X-Plex-Token","X-Plex-Client-Identifier","User-Agent")
    fun client(access:SourceAccess,followRedirects:Boolean=true,metadata:Boolean=false,extraHeaders:Map<String,String> = emptyMap(),extraOrigin:String=""):OkHttpClient=OkHttpClient.Builder()
        .connectTimeout(8,TimeUnit.SECONDS).readTimeout(if(metadata)12 else 30,TimeUnit.SECONDS)
        .apply{if(metadata)callTimeout(20,TimeUnit.SECONDS)}
        .followRedirects(followRedirects).followSslRedirects(false)
        .addNetworkInterceptor{chain->
            val old=chain.request()
            val request=old.newBuilder()
            scoped.forEach{request.removeHeader(it)}
            request.header("User-Agent","XiaoLiVideo/3.0")
            access.headers(old.url.toString()).forEach{(k,v)->request.header(k,v)}
            if(extraHeaders.isNotEmpty()){
                val sameOrigin=extraOrigin.isNotBlank()&&SourceAddress.origin(old.url.toString())==extraOrigin
                extraHeaders.forEach{(k,v)->
                    if(k.isBlank()||v.isBlank())return@forEach
                    val sensitive=k.equals("Cookie",true)||k.equals("Authorization",true)||k.equals("Proxy-Authorization",true)
                    if(!sensitive||sameOrigin)request.header(k.take(128),v.take(2048))
                }
            }
            chain.proceed(request.build())
        }.build()
    fun metadata(client:OkHttpClient,request:Request):String=client.newCall(request).execute().use{response->
        require(response.isSuccessful){"服务器返回 HTTP "+response.code}
        val body=requireNotNull(response.body){"接口未返回内容"}
        require(body.contentLength()<=SourcePayload.MAX_BYTES){"播放源文件过大"}
        SourcePayload.readBytes(body.byteStream()).toString(Charsets.UTF_8)
    }
}
