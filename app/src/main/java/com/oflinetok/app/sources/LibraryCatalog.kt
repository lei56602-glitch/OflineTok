package com.oflinetok.app.sources

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.ArrayDeque

/** Read-only connectors. Only the address selected by the user is queried. */
internal object LibraryCatalog{
    private const val MAX_ITEMS=1500
    private const val MAX_DIRECTORIES=32
    private val videoExtensions=setOf("mp4","mkv","webm","avi","mov","flv","wmv","rmvb","ts","m2ts","mpg","mpeg","m4v","3gp","m3u8","mpd","vob","asf")
    private val xmlType="text/xml; charset=utf-8".toMediaType()
    fun isVideo(address:String)=runCatching{URI(address).path.orEmpty().substringAfterLast('.').lowercase() in videoExtensions}.getOrDefault(false)
    fun media(id:String,title:String,url:String,kind:SourceKind=SourceKind.Library,cover:String="",category:String="",description:String=""):SourceMedia=
        SourceMedia(id,title,cover,category,description,kind,listOf(SourceEpisode("播放",listOf(SourceLine("原始媒体",url)))))
    fun load(name:String,raw:String,id:String,link:LibraryLink,access:SourceAccess):List<MediaSource>{
        val a=access.configured(raw,link.protocol.name)
        if(link.protocol!=LibraryProtocol.Smb&&link.endpoint.startsWith("http://")&&listOf(a.authorization,a.cookie,a.token,a.username,a.password).any{it.isNotBlank()}&&!(a.allowLanHttp&&SourceAccess.isLanHttp(link.endpoint)&&link.protocol!=LibraryProtocol.Xtream))
            error("此连接包含授权凭证，请使用 HTTPS；可信局域网可在高级参数显式允许 HTTP")
        val client=SourceHttp.client(a,followRedirects=false,metadata=true)
        val title=name.ifBlank{link.protocol.label+" · "+(runCatching{URI(link.endpoint).host}.getOrNull()?:"媒体库")}
        val items=when(link.protocol){
            LibraryProtocol.WebDav->webDav(link.endpoint){address->
                SourceHttp.metadata(client,Request.Builder().url(address).header("Depth","1").method("PROPFIND",
                    """<?xml version="1.0"?><D:propfind xmlns:D="DAV:"><D:prop><D:displayname/><D:resourcetype/><D:getcontenttype/></D:prop></D:propfind>""".toRequestBody(xmlType)).build())
            }
            LibraryProtocol.Smb->SmbConnector.list(link.endpoint,a)
            LibraryProtocol.Jellyfin,LibraryProtocol.Emby->jellyfin(link.endpoint,link.protocol){url->getJson(client,url)}
            LibraryProtocol.Plex->plex(link.endpoint){url->getJson(client,url)}
            LibraryProtocol.Dlna->dlna(link.endpoint,
                {url->SourceHttp.metadata(client,Request.Builder().url(url).build())},
                {url,action,body->SourceHttp.metadata(client,Request.Builder().url(url).header("SOAPACTION","\""+action+"\"").post(body.toRequestBody(xmlType)).build())})
            LibraryProtocol.Xtream->XtreamCatalog.catalog(link.endpoint,a){url->SourceHttp.metadata(client,Request.Builder().url(url).build())}
            LibraryProtocol.XPath->XPathCatalog.read(link.endpoint,SourceHttp.metadata(client,Request.Builder().url(link.endpoint).build()))
        }
        require(items.isNotEmpty()){"目录连接成功，但没有发现可播放的视频；请检查共享目录或账号权限"}
        val kind=if(link.protocol==LibraryProtocol.Xtream)null else if(link.protocol==LibraryProtocol.XPath)SourceKind.Film else SourceKind.Library
        return listOf(MediaSource(id,title,raw,kind,items,origin=raw))
    }
    private fun getJson(client:okhttp3.OkHttpClient,url:String)=JSONObject(SourceHttp.metadata(client,Request.Builder().url(url).header("Accept","application/json").build()))
    private fun resolveHttp(base:String,raw:String):String?=runCatching{
        val resolved=base.toHttpUrl().resolve(raw)?:return null
        require(resolved.username.isBlank()&&resolved.password.isBlank())
        resolved.toString()
    }.getOrNull()
    private fun sameOrigin(base:String,raw:String):String?=resolveHttp(base,raw)?.takeIf{SourceAccess.originOf(it)==SourceAccess.originOf(base)}
    private fun directory(raw:String)=raw.trimEnd('/')+"/"
    private fun label(url:String)=runCatching{url.toHttpUrl().pathSegments.lastOrNull{it.isNotBlank()}.orEmpty()}.getOrDefault("视频")
    data class DavEntry(val url:String,val title:String,val directory:Boolean,val video:Boolean)
    fun davEntries(base:String,xml:String):List<DavEntry>{
        val root=SourceXml.parse(xml)
        require(root.localName=="multistatus"||root.nodeName.endsWith("multistatus")){"服务器不是 WebDAV 多状态响应"}
        return SourceXml.descendants(root,"response").mapNotNull{response->
            val href=SourceXml.text(response,"href")
            val url=sameOrigin(base,href)?:return@mapNotNull null
            if(href.isBlank()||url.trimEnd('/')==base.trimEnd('/'))return@mapNotNull null
            val prop=SourceXml.children(response,"propstat").firstOrNull{SourceXml.text(it,"status").contains(" 200 ")}
                ?.let{SourceXml.children(it,"prop").firstOrNull()}?:return@mapNotNull null
            val isDirectory=SourceXml.descendants(prop,"collection").isNotEmpty()
            val mime=SourceXml.text(prop,"getcontenttype")
            DavEntry(url,SourceXml.text(prop,"displayname").ifBlank{label(url)},isDirectory,mime.startsWith("video/")||isVideo(url))
        }
    }
    fun webDav(root:String,fetch:(String)->String):List<SourceMedia>{
        val initial=directory(root)
        val rootPath=initial.toHttpUrl().encodedPath
        val queue=ArrayDeque<Pair<String,Int>>();queue.add(initial to 0)
        val visited=mutableSetOf<String>();val items=linkedMapOf<String,SourceMedia>()
        while(queue.isNotEmpty()&&visited.size<MAX_DIRECTORIES&&items.size<MAX_ITEMS){
            val (folder,depth)=queue.removeFirst()
            if(!visited.add(folder))continue
            val xml=if(depth==0)fetch(folder)else runCatching{fetch(folder)}.getOrNull()?:continue
            for(e in davEntries(folder,xml)){
                if(!e.url.toHttpUrl().encodedPath.startsWith(rootPath))continue
                if(e.directory&&depth<3&&queue.size<MAX_DIRECTORIES)queue.add(directory(e.url) to depth+1)
                else if(e.video&&!e.directory&&items.size<MAX_ITEMS)items[e.url]=media(e.url,e.title,e.url,category=label(folder))
            }
        }
        return items.values.toList()
    }
    private fun serviceBase(raw:String,protocol:LibraryProtocol):HttpUrl{
        val url=raw.toHttpUrl()
        val clean=url.encodedPath.trimEnd('/').let{path->
            val pos=path.lowercase().indexOf("/web/")
            if(pos>=0)path.substring(0,pos)else path.removeSuffix("/web")
        }
        // Emby normally serves its API under /emby; explicit reverse-proxy paths are retained.
        val path=if(protocol==LibraryProtocol.Emby&&clean.isBlank())"/emby"else clean
        return url.newBuilder().encodedPath(path.trimEnd('/')+"/").query(null).build()
    }
    private fun append(base:HttpUrl,vararg parts:String):HttpUrl=base.newBuilder().apply{parts.forEach{addPathSegment(it)}}.build()
    fun jellyfin(raw:String,protocol:LibraryProtocol,fetch:(String)->JSONObject):List<SourceMedia>{
        val base=serviceBase(raw,protocol)
        val user=fetch(append(base,"Users","Me").toString()).optString("Id")
        require(user.isNotBlank()){"媒体库未返回当前用户，请检查 API 令牌"}
        val results=mutableListOf<SourceMedia>();var offset=0
        repeat(15){
            val query=append(base,"Items").newBuilder().addQueryParameter("UserId",user)
                .addQueryParameter("Recursive","true").addQueryParameter("IncludeItemTypes","Movie,Episode,Video")
                .addQueryParameter("Fields","Overview,MediaSources,MediaStreams").addQueryParameter("StartIndex",offset.toString())
                .addQueryParameter("Limit","100").addQueryParameter("SortBy","SortName").build()
            val envelope=runCatching{fetch(query.toString())}.getOrElse{failure->
                if(protocol!=LibraryProtocol.Emby&&!failure.message.orEmpty().contains("HTTP 404"))throw failure
                val old=append(base,"Users",user,"Items").newBuilder().encodedQuery(query.encodedQuery).build()
                fetch(old.toString())
            }
            val rows=envelope.optJSONArray("Items")?:error("媒体库没有返回 Items 目录")
            for(i in 0 until rows.length()){
                val row=rows.optJSONObject(i)?:continue
                val id=row.optString("Id");if(id.isBlank())continue
                val type=row.optString("Type")
                if(type !in setOf("Movie","Episode","Video"))continue
                val cover=if(row.optJSONObject("ImageTags")?.has("Primary")==true)append(base,"Items",id,"Images","Primary").newBuilder().addQueryParameter("maxWidth","420").build().toString()else ""
                val stream=append(base,"Videos",id,"stream").newBuilder().addQueryParameter("Static","true").build().toString()
                val category=when(type){"Movie"->"电影";"Episode"->row.optString("SeriesName","电视剧");else->"视频"}
                val title=row.optString("Name").ifBlank{"视频"}
                results.add(media(id,title,stream,cover=cover,category=category,description=row.optString("Overview")))
            }
            offset+=rows.length()
            if(rows.length()<100||offset>=envelope.optInt("TotalRecordCount",offset+1)||results.size>=MAX_ITEMS)return results.distinctBy{it.id}
        }
        return results.distinctBy{it.id}
    }
    fun plex(raw:String,fetch:(String)->JSONObject):List<SourceMedia>{
        val base=serviceBase(raw,LibraryProtocol.Plex)
        val sections=fetch(append(base,"library","sections").toString()).optJSONObject("MediaContainer")?.optJSONArray("Directory")?:error("Plex 未返回媒体库目录")
        val results=mutableListOf<SourceMedia>()
        fun scan(path:String,category:String,episode:Boolean=false){
            var offset=0
            repeat(10){
                val url=append(base,*path.split('/').filter{it.isNotBlank()}.toTypedArray()).newBuilder()
                    .apply{if(episode)addQueryParameter("type","4")}.addQueryParameter("X-Plex-Container-Start",offset.toString()).addQueryParameter("X-Plex-Container-Size","100").build()
                val response=fetch(url.toString()).optJSONObject("MediaContainer")?:return
                val rows=response.optJSONArray("Metadata")?:return
                for(i in 0 until rows.length()){
                    val row=rows.optJSONObject(i)?:continue
                    val type=row.optString("type")
                    if(type !in setOf("movie","episode","clip","video"))continue
                    val id=row.optString("ratingKey").ifBlank{row.optString("key")}
                    val parts=row.optJSONArray("Media")?:continue
                    val streams=mutableListOf<SourceLine>()
                    for(k in 0 until parts.length()){
                        val segments=parts.optJSONObject(k)?.optJSONArray("Part")?:continue
                        // One file per media version; multipart media is not incorrectly truncated.
                        if(segments.length()!=1)continue
                        val key=segments.optJSONObject(0)?.optString("key").orEmpty()
                        val address=sameOrigin(base.toString(),key)?.takeIf{key.isNotBlank()}?:continue
                        streams.add(SourceLine("原始媒体 "+(k+1),address))
                    }
                    if(streams.isEmpty())continue
                    results.add(SourceMedia(id,row.optString("title").ifBlank{"视频"},sameOrigin(base.toString(),row.optString("thumb"))?.takeIf{row.optString("thumb").isNotBlank()}.orEmpty(),
                        category,row.optString("summary"),SourceKind.Library,listOf(SourceEpisode("播放",streams.distinctBy{it.url}))))
                    if(results.size>=MAX_ITEMS)return
                }
                offset+=rows.length()
                if(rows.length()<100||offset>=response.optInt("totalSize",offset+1))return
            }
        }
        for(i in 0 until minOf(sections.length(),12)){
            val section=sections.optJSONObject(i)?:continue
            val key=section.optString("key");if(!key.matches(Regex("[0-9]+")))continue
            when(section.optString("type")){
                "movie"->scan("library/sections/"+key+"/all",section.optString("title","电影"))
                "show"->scan("library/sections/"+key+"/all",section.optString("title","电视剧"),true)
                "video"->scan("library/sections/"+key+"/all",section.optString("title","视频"))
            }
            if(results.size>=MAX_ITEMS)break
        }
        return results.distinctBy{it.id}
    }
    fun dlna(descriptionUrl:String,get:(String)->String,post:(String,String,String)->String):List<SourceMedia>{
        val description=SourceXml.parse(get(descriptionUrl))
        val service=SourceXml.descendants(description,"service").firstOrNull{SourceXml.text(it,"serviceType").contains(":ContentDirectory:")}
            ?:error("此设备描述没有 ContentDirectory 服务")
        val type=SourceXml.text(service,"serviceType")
        val urlBase=SourceXml.descendants(description,"URLBase").firstOrNull()?.textContent?.trim().orEmpty().ifBlank{descriptionUrl}
        val target=SourceXml.text(service,"controlURL");require(target.isNotBlank()){"DLNA 没有控制地址"}
        val control=resolveHttp(urlBase,target)?.takeIf{SourceAccess.originOf(it)==SourceAccess.originOf(descriptionUrl)}?:error("DLNA 控制地址无效或不在同一服务器")
        val queue=ArrayDeque<Pair<String,Int>>();queue.add("0" to 0)
        val visited=mutableSetOf<String>();val items=linkedMapOf<String,SourceMedia>()
        while(queue.isNotEmpty()&&visited.size<MAX_DIRECTORIES&&items.size<MAX_ITEMS){
            val (parent,depth)=queue.removeFirst();if(!visited.add(parent))continue
            var start=0
            for(page in 0 until 8){
                val body="""<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:Browse xmlns:u="SERVICE"><ObjectID>OBJECT</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>START</StartingIndex><RequestedCount>100</RequestedCount><SortCriteria/></u:Browse></s:Body></s:Envelope>"""
                    .replace("SERVICE",SourceXml.escape(type)).replace("OBJECT",SourceXml.escape(parent)).replace("START",start.toString())
                val response=SourceXml.parse(post(control,type+"#Browse",body))
                val result=SourceXml.descendants(response,"Result").firstOrNull()?.textContent?:error("DLNA 未返回目录")
                if(result.isBlank())break
                val didl=SourceXml.parse(result)
                for(container in SourceXml.children(didl,"container")){
                    val id=container.getAttribute("id")
                    if(id.isNotBlank()&&depth<3&&queue.size<MAX_DIRECTORIES)queue.add(id to depth+1)
                }
                for(row in SourceXml.children(didl,"item")){
                    val mediaClass=SourceXml.text(row,"class")
                    val res=SourceXml.children(row,"res").firstOrNull{it.getAttribute("protocolInfo").contains(":video/")||isVideo(it.textContent.trim())}?:continue
                    if(!mediaClass.contains("video",true)&&!res.getAttribute("protocolInfo").contains(":video/")&&!isVideo(res.textContent.trim()))continue
                    val address=resolveHttp(descriptionUrl,res.textContent.trim())?:continue
                    val id=row.getAttribute("id").ifBlank{address}
                    val cover=resolveHttp(descriptionUrl,SourceXml.text(row,"albumArtURI"))?.takeIf{SourceXml.text(row,"albumArtURI").isNotBlank()}.orEmpty()
                    if(items.size<MAX_ITEMS)items[id]=media(id,SourceXml.text(row,"title").ifBlank{"视频"},address,cover=cover,category="DLNA")
                }
                val count=SourceXml.descendants(response,"NumberReturned").firstOrNull()?.textContent?.toIntOrNull()?:0
                val total=SourceXml.descendants(response,"TotalMatches").firstOrNull()?.textContent?.toIntOrNull()?:0
                start+=count
                if(count<=0||start>=total)break
            }
        }
        return items.values.toList()
    }
}
