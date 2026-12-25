package com.oflinetok.app.sources

internal object SourceImportErrors{
    fun message(error:Throwable):String=when(error){
        is SourceHttpStatus->{
            val host=error.host.takeIf{it.isNotBlank()}?.let{"（"+it+"）"}.orEmpty()
            val via=if(error.redirects>0)"，已跳转 "+error.redirects+" 次"else ""
            when(error.status){
                401,403->"服务器拒绝访问"+host+"（HTTP "+error.status+"）"+via+"，请检查授权。"
                404->"请求返回 HTTP 404"+host+via+"。地址可能无效，或服务器/网络路由返回了不同结果。"
                else->"服务器返回 HTTP "+error.status+host+via+"，请稍后重试。"
            }
        }
        is java.net.SocketTimeoutException->"连接超时，请检查网络或稍后重试。"
        is java.net.UnknownHostException->"找不到服务器，请检查地址是否正确。"
        is javax.net.ssl.SSLException->"安全连接失败，请检查 HTTPS 证书或地址。"
        is java.net.ConnectException->"无法连接服务器，请检查地址和网络。"
        is org.json.JSONException->"返回的 JSON 格式不正确，请检查播放源。"
        else->{
            val raw=error.message.orEmpty()
            val code=Regex("HTTP ([0-9]{3})").find(raw)?.groupValues?.get(1)
            when(code){
                "401","403"->"服务器拒绝访问，请检查授权参数。"
                "404"->"服务器返回 HTTP 404，请检查地址或网络请求结果。"
                null->if(raw.any{it in '\u4e00'..'\u9fff'}&&!raw.contains("://")&&raw.length<=160)raw else"无法识别此播放源，请检查地址、格式或授权参数。"
                else->"服务器返回 HTTP $code，请检查播放源。"
            }
        }
    }
}
