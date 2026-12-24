package com.oflinetok.app.sources

internal object SourceImportErrors{
    fun message(error:Throwable):String=when(error){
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
                "404"->"地址不存在（HTTP 404），请检查链接。"
                null->if(raw.any{it in '\u4e00'..'\u9fff'}&&!raw.contains("://")&&raw.length<=160)raw else"无法识别此播放源，请检查地址、格式或授权参数。"
                else->"服务器返回 HTTP $code，请检查播放源。"
            }
        }
    }
}
