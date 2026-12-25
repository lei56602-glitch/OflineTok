package com.oflinetok.app.sources

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * TVBoxOSC type-0 parser: loads a play page in the system WebView and captures the first
 * media request (m3u8/mp4/flv...) through request interception plus a small JS hook.
 * The WebView is 1x1 px, never visible to the user, and destroyed after the lookup.
 */
internal object WebSniffResolver{
    private fun activityOf(context:Context):Activity?=
        generateSequence(context){(it as? ContextWrapper)?.baseContext?.takeUnless{c->c===it}}
            .filterIsInstance<Activity>().firstOrNull()

    fun looksLikeMedia(url:String):Boolean=
        (url.startsWith("http://",true)||url.startsWith("https://",true))&&TvBoxPlay.isVideoUrl(url)

    fun cookie(url:String):String?=runCatching{CookieManager.getInstance().getCookie(url)}.getOrNull()?.takeIf{it.isNotBlank()}

    private const val HOOK_JS = """
(function(){
  function isVideo(u){ try{ return typeof u==='string' && /^(https?:)\/\//i.test(u) && /(\.m3u8|\.mp4|\.flv|\.ts)(\?|$)|video\/tos|\/m3u8/i.test(u); }catch(e){ return false; } }
  function report(u){ try{ if(isVideo(u) && window.xlSniffer) window.xlSniffer.found(String(u)); }catch(e){} }
  try{
    var open=XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open=function(m,u){ report(String(u)); return open.apply(this,arguments); };
  }catch(e){}
  try{
    if(window.fetch){ var of=window.fetch; window.fetch=function(input){ try{ var u=(typeof input==='string')?input:((input&&input.url)||''); report(u); }catch(e){} return of.apply(this,arguments); }; }
  }catch(e){}
  try{
    var html=(document.documentElement&&document.documentElement.innerHTML)||'';
    var m=html.match(/https?:\/\/[^"'\s<>]+?\.(?:m3u8|mp4|flv)[^"'\s<>]*/gi)||[];
    for(var i=0;i<Math.min(m.length,8);i++){ report(m[i].replace(/\\\//g,'/')); }
  }catch(e){}
  try{
    var pick=['[class*=play]','[class*=Play]','[id*=play]','[id*=Play]','[class*=PlayBtn]','[class*=playBtn]','[data-action*=play]'];
    for(var j=0;j<pick.length;j++){
      var el=document.querySelector(pick[j]);
      if(el){ el.click(); break; }
    }
  }catch(e){}
})();
"""

    suspend fun sniff(context:Context,pageUrl:String,headers:Map<String,String> = emptyMap(),timeoutMs:Long = 15000L):String?{
        if(!(pageUrl.startsWith("http://",true)||pageUrl.startsWith("https://",true)))return null
        val found=withTimeoutOrNull(timeoutMs){
            withContext(Dispatchers.Main){
                suspendCancellableCoroutine<String?>{cont->
                    val done=AtomicBoolean(false)
                    var web:WebView?=null
                    fun finish(value:String?){
                        if(!done.compareAndSet(false,true))return
                        runCatching{
                            web?.stopLoading()
                            web?.loadUrl("about:blank")
                            (web?.parent as? ViewGroup)?.removeView(web)
                            web?.destroy()
                        }
                        web=null
                        if(cont.isActive)cont.resume(value)
                    }
                    cont.invokeOnCancellation{runCatching{finish(null)}}
                    try{
                        val host=activityOf(context)?:context
                        val view=WebView(host)
                        web=view
                        view.setBackgroundColor(0)
                        view.settings.apply{
                            javaScriptEnabled=true
                            domStorageEnabled=true
                            mediaPlaybackRequiresUserGesture=false
                            blockNetworkImage=true
                            cacheMode=WebSettings.LOAD_DEFAULT
                            mixedContentMode=WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            headers.entries.firstOrNull{it.key.equals("User-Agent",true)&&it.value.isNotBlank()}?.let{userAgentString=it.value}
                        }
                        view.addJavascriptInterface(object{
                            @JavascriptInterface fun found(raw:String?){val u=raw?.trim().orEmpty();if(looksLikeMedia(u))finish(u)}
                        },"xlSniffer")
                        view.webViewClient=object:WebViewClient(){
                            override fun shouldInterceptRequest(view:WebView?,request:WebResourceRequest?):WebResourceResponse?{
                                val url=request?.url?.toString().orEmpty()
                                if(looksLikeMedia(url)&&url!=pageUrl){
                                    finish(url)
                                    return WebResourceResponse("text/plain","utf-8",ByteArrayInputStream(ByteArray(0)))
                                }
                                return null
                            }
                            override fun onPageStarted(view:WebView?,url:String?,favicon:Bitmap?){}
                            override fun onPageFinished(view:WebView?,url:String?){
                                if(url.isNullOrBlank()||url=="about:blank")return
                                runCatching{view?.evaluateJavascript(HOOK_JS,null)}
                            }
                        }
                        val attachHeaders=linkedMapOf<String,String>()
                        headers.forEach{(k,v)->
                            if(k.equals("User-Agent",true)||k.equals("Referer",true)||k.equals("Cookie",true)||k.equals("Accept-Language",true))attachHeaders[k]=v
                        }
                        view.loadUrl(pageUrl,attachHeaders)
                        (host as? Activity)?.let{act->runCatching{act.addContentView(view,ViewGroup.LayoutParams(1,1))}}
                    }catch(e:Throwable){finish(null)}
                }
            }
        }
        return found
    }
}
