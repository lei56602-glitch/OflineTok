package com.oflinetok.app.sources

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** Explicit subscription credentials; credentials never become part of saved media rows. */
internal object XtreamCatalog{
    private fun base(raw:String):HttpUrl{
        val u=raw.toHttpUrl()
        val path=u.encodedPath.removeSuffix("player_api.php").trimEnd('/')+"/"
        return u.newBuilder().encodedPath(path).query(null).fragment(null).build()
    }
    private fun api(raw:String,a:SourceAccess,action:String="",series:String=""):String{
        require(a.username.isNotBlank()&&a.password.isNotBlank()){"请在高级授权参数填写 Xtream 账号和密码"}
        require(raw.startsWith("https://")){"Xtream 凭证必须通过 HTTPS 连接"}
        return base(raw).newBuilder().addPathSegment("player_api.php").addQueryParameter("username",a.username)
            .addQueryParameter("password",a.password).apply{
                if(action.isNotBlank())addQueryParameter("action",action)
                if(series.isNotBlank())addQueryParameter("series_id",series)
            }.build().toString()
    }
    private fun marker(type:String,id:String,ext:String):String{
        require(id.matches(Regex("[0-9]{1,18}"))&&ext.matches(Regex("[a-zA-Z0-9]{1,6}")))
        return "xtream-item://media/"+type+"/"+id+"."+ext.lowercase()
    }
    fun playback(marker:String,a:SourceAccess):String{
        require(a.protocol==LibraryProtocol.Xtream.name&&a.endpoint.startsWith("https://")&&a.username.isNotBlank()&&a.password.isNotBlank()){"Xtream 授权参数缺失，请重新编辑播放源"}
        val uri=java.net.URI(marker)
        val parts=uri.path.orEmpty().trim('/').split('/')
        require(uri.scheme=="xtream-item"&&uri.host=="media"&&parts.size==2&&parts.first() in setOf("live","movie","series")&&parts.last().matches(Regex("[0-9]{1,18}\\.[a-zA-Z0-9]{1,6}")))
        // Built only in memory immediately before playback; never persisted/logged.
        return base(a.endpoint).newBuilder().addPathSegment(parts[0]).addPathSegment(a.username).addPathSegment(a.password).addPathSegment(parts[1]).build().toString()
    }
    fun catalog(raw:String,a:SourceAccess,fetch:(String)->String):List<SourceMedia>{
        val profile=JSONObject(fetch(api(raw,a))).optJSONObject("user_info")?:error("Xtream 登录响应无效")
        require(profile.optString("auth")=="1"||profile.optBoolean("auth")){"Xtream 账号或密码错误"}
        val results=mutableListOf<SourceMedia>()
        for((kind,prefix,idKey) in listOf(Triple(SourceKind.Live,"live","stream_id"),Triple(SourceKind.Film,"vod","stream_id"),Triple(SourceKind.Film,"series","series_id"))){
            val cats=runCatching{JSONArray(fetch(api(raw,a,"get_"+prefix+"_categories")))}.getOrDefault(JSONArray())
            val names=(0 until cats.length()).mapNotNull{i->cats.optJSONObject(i)?.let{it.optString("category_id") to it.optString("category_name")}}.toMap()
            val rows=runCatching{JSONArray(fetch(api(raw,a,"get_"+prefix+(if(prefix=="series")""else"_streams"))))}.getOrNull()?:continue
            for(i in 0 until minOf(rows.length(),1500)){
                val row=rows.optJSONObject(i)?:continue
                val id=row.optString(idKey);if(!id.matches(Regex("[0-9]{1,18}")))continue
                val category=names[row.optString("category_id")].orEmpty().ifBlank{when(prefix){"live"->"电视直播";"series"->"电视剧";else->"电影"}}
                val k=if(kind==SourceKind.Live)kind else SourceImportRules.categoryKind(category)
                val name=row.optString("name").ifBlank{"视频"}
                val cover=row.optString("stream_icon").ifBlank{row.optString("cover")}.takeIf{url->url.startsWith("https://")&&!url.contains(a.password)&&!url.contains("password=",true)}.orEmpty()
                val remote=prefix+":"+id
                if(prefix=="series")results.add(SourceMedia(remote,name,cover,category,row.optString("plot"),k,emptyList(),remoteId=remote))
                else{
                    val ext=if(prefix=="live")"ts"else row.optString("container_extension").takeIf{it.matches(Regex("[a-zA-Z0-9]{1,6}"))}?:"mp4"
                    results.add(LibraryCatalog.media(remote,name,marker(if(prefix=="live")"live"else"movie",id,ext),k,cover,category))
                }
            }
        }
        return results
    }
    fun detail(source:SourceMedia,a:SourceAccess,fetch:(String)->String):SourceMedia{
        require(source.remoteId.startsWith("series:")){"不是有效的 Xtream 剧集"}
        val id=source.remoteId.substringAfter(':')
        require(id.matches(Regex("[0-9]{1,18}")))
        val response=JSONObject(fetch(api(a.endpoint,a,"get_series_info",id)))
        val seasons=response.optJSONObject("episodes")?:error("没有读取到剧集")
        val episodes=mutableListOf<SourceEpisode>()
        for(season in seasons.keys().asSequence().sortedBy{it.toIntOrNull()?:Int.MAX_VALUE}){
            val rows=seasons.optJSONArray(season)?:continue
            for(i in 0 until rows.length()){
                if(episodes.size>=1500)break
                val row=rows.optJSONObject(i)?:continue
                val stream=row.optString("id");if(!stream.matches(Regex("[0-9]{1,18}")))continue
                val ext=row.optString("container_extension").takeIf{it.matches(Regex("[a-zA-Z0-9]{1,6}"))}?:"mp4"
                episodes.add(SourceEpisode(row.optString("title").ifBlank{"第 "+season+" 季 · "+(i+1)+" 集"},listOf(SourceLine("原始媒体",marker("series",stream,ext)))))
            }
        }
        require(episodes.isNotEmpty()){"没有发现可播放剧集"}
        return source.copy(episodes=episodes)
    }
}
