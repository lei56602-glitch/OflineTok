package com.oflinetok.app.sources

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal enum class SourceKind(val label:String){
    Video("网络视频"),Live("电视直播"),Film("影视点播"),Drama("短剧"),Web("网页链接"),Plugin("插件管理");
    companion object{
        fun parse(s:String?):SourceKind?=entries.firstOrNull{it.name.equals(s,true)||it.label==s}
            ?:when(s?.lowercase()){
                "iptv","tv","直播","电视"->Live;"movie","vod","series","电影","电视剧"->Film
                "short","shortdrama","短剧"->Drama;"video","视频"->Video;else->null
            }
    }
}
internal data class SourceLine(val name:String,val url:String)
internal data class SourceEpisode(val title:String,val lines:List<SourceLine>)
internal data class SourceMedia(val id:String,val title:String,val cover:String="",val category:String="",val description:String="",val kind:SourceKind,
    val episodes:List<SourceEpisode>,val remoteId:String="",val channelId:String="",val externalUrl:String="")
internal data class MediaSource(val id:String,val name:String,val url:String,val kind:SourceKind?,val items:List<SourceMedia>,val epg:String="",val cms:Boolean=false,val page:Int=1,val pageCount:Int=1,val categories:Map<String,String> = emptyMap(),val categoryNames:List<String> = emptyList())
internal object SourceCatalog{
    private const val MAX_BYTES=12*1024*1024
    private const val MAX_EPG_BYTES=32*1024*1024
    private const val MAX_ITEMS=30000
    fun allowed(url:String):Boolean=runCatching{
        val u=Uri.parse(url);u.scheme?.lowercase() in setOf("http","https")&&!u.host.isNullOrBlank()&&u.userInfo==null
    }.getOrDefault(false)
    fun playable(url:String):Boolean=runCatching{
        val u=Uri.parse(url);u.scheme?.lowercase() in setOf("http","https","rtsp","rtsps","rtmp","rtmps")&&!u.host.isNullOrBlank()&&u.userInfo==null
    }.getOrDefault(false)
    private fun resolve(base:String,value:String):String{
        val v=value.trim()
        if(v.isBlank()||v.startsWith("javascript:",true))return ""
        val result=if(playable(v))v else runCatching{URL(URL(base),v).toString()}.getOrDefault("")
        return result.takeIf(::playable).orEmpty()
    }
    private fun read(input:InputStream,maxBytes:Int=MAX_BYTES):String=input.use{raw->
        val buffered=raw.buffered(64*1024)
        buffered.mark(2)
        val gzip=buffered.read()==0x1f&&buffered.read()==0x8b
        buffered.reset()
        val src=if(gzip)java.util.zip.GZIPInputStream(buffered)else buffered
        src.use{
            val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(64*1024)
            while(true){val n=it.read(buffer);if(n<0)break;require(out.size()+n<=maxBytes){"播放源或节目单文件过大"};out.write(buffer,0,n)}
            out.toString("UTF-8").removePrefix("\uFEFF")
        }
    }
    fun readFile(context:Context,uri:Uri)=read(requireNotNull(context.contentResolver.openInputStream(uri)))
    private data class Response(val url:String,val text:String,val type:String)
    private fun fetch(initial:String,maxBytes:Int=MAX_BYTES):Response{
        require(allowed(initial)){"请输入有效的 HTTP 或 HTTPS 地址"}
        var address=initial
        repeat(5){
            val conn=URL(address).openConnection() as HttpURLConnection
            try{
                conn.instanceFollowRedirects=false
                conn.connectTimeout=12000;conn.readTimeout=18000
                conn.setRequestProperty("Accept","application/json, application/vnd.apple.mpegurl, audio/x-mpegurl, text/plain, */*")
                conn.setRequestProperty("User-Agent","XiaoLiVideo/3.0")
                val code=conn.responseCode
                if(code in 300..399){
                    address=resolve(address,conn.getHeaderField("Location").orEmpty())
                    require(allowed(address)){"无效跳转地址"}
                }else{
                    require(code in 200..299){"服务器返回 HTTP $code"}
                    val type=conn.contentType.orEmpty()
                    if(type.startsWith("video/")||type.startsWith("audio/")&&!type.contains("mpegurl"))
                        return Response(address,"",type)
                    return Response(address,read(conn.inputStream,maxBytes),type)
                }
            }finally{conn.disconnect()}
        }
        error("播放源跳转次数过多")
    }
    private fun direct(url:String):Boolean=Uri.parse(url).lastPathSegment.orEmpty().substringAfterLast('.').lowercase() in
        setOf("mp4","mkv","webm","avi","mov","flv","wmv","rmvb","ts","mpg","mpeg","mpd","m4v","3gp")
    fun load(name:String,url:String,kind:SourceKind?,id:String=UUID.randomUUID().toString()):MediaSource{
        require(allowed(url)){"请输入有效的 HTTP 或 HTTPS 地址"}
        if(direct(url))return directSource(name,url,kind?:SourceKind.Video,id)
        val response=fetch(url)
        if(response.type.startsWith("video/")||response.type.startsWith("audio/")&&!response.type.contains("mpegurl")||response.text.isBlank())
            return directSource(name,response.url,kind?:SourceKind.Video,id)
        return parse(name,url,response.text,kind,id,response.url)
    }
    // TVBox configurations are catalogues of endpoints, not playable items.
    // Only declarative HTTP(S) sources are supported; no downloaded code or scripts are executed.
    private fun pluginSource(name:String,id:String,entries:List<Pair<String,SourceFormat.Type>>):MediaSource{
        val items=entries.mapIndexed{i,(title,type)->SourceMedia(i.toString(),title,category=type.label,
            description="已识别 "+type.label+"；尚无兼容运行时，仅保存插件名称和格式。",kind=SourceKind.Plugin,episodes=emptyList())}
        return MediaSource(id,name.ifBlank{"插件配置"},"",SourceKind.Plugin,items)
    }
    fun metadataFile(name:String,format:SourceFormat.Type,id:String):MediaSource=
        pluginSource(name,id,listOf(name.ifBlank{"外部插件"} to format))
    private fun webSource(name:String,address:String,id:String):MediaSource{
        require(allowed(address)){"无法打开此网页地址"}
        val title=name.ifBlank{Uri.parse(address).host?:"网页链接"}
        return MediaSource(id,title,address,SourceKind.Web,listOf(SourceMedia("web",title,category="外部网页",
            kind=SourceKind.Web,episodes=emptyList(),externalUrl=address)))
    }
    fun importSources(name:String,url:String,text:String,kind:SourceKind?,id:String=UUID.randomUUID().toString(),base:String=url):List<MediaSource>{
        val detected=SourceFormat.byContent(text)
        if(detected.executable)return listOf(metadataFile(name,detected,id))
        if(detected==SourceFormat.Type.WEB&&allowed(base))return listOf(webSource(name,base,id))
        val root=runCatching{JSONTokener(text.trim().removePrefix("\uFEFF")).nextValue() as? JSONObject}.getOrNull()
        val pluginManifest=root?.let{SourcePluginManifest.inspect(it,base)}
        if(pluginManifest!=null){
            if(pluginManifest.adapters.isEmpty()){
                val entries=root?.let{SourceFormat.pluginEntries(it)}.orEmpty()
                require(entries.isNotEmpty()){"未知插件协议，未找到可识别的声明式接口或插件格式"}
                return listOf(pluginSource(name.ifBlank{root?.optString("name").orEmpty()},id,entries))
            }
            val imported=pluginManifest.adapters.mapIndexedNotNull{index,adapter->
                val sid=if(pluginManifest.adapters.size==1)id else id+":adapter:"+index
                val inferred=kind?:SourceKind.parse(adapter.kind)?:classify(adapter.name+" "+name,SourceKind.Video)
                runCatching{
                    when(adapter.format){
                        SourcePluginManifest.Format.CMS_JSON,SourcePluginManifest.Format.CMS_XML->
                            loadCms(adapter.name,adapter.endpoint,inferred,sid,adapter.categories)
                        SourcePluginManifest.Format.DIRECT->directSource(adapter.name,adapter.endpoint,inferred,sid)
                        SourcePluginManifest.Format.PLAYLIST,SourcePluginManifest.Format.MEDIA_JSON->{
                            val response=fetch(adapter.endpoint)
                            parse(adapter.name,adapter.endpoint,response.text,inferred,sid,response.url)
                        }
                    }
                }.getOrNull()
            }
            val metadata=root?.let{SourceFormat.pluginEntries(it)}.orEmpty()
            val result=imported+(if(metadata.isNotEmpty())listOf(pluginSource(name,id+":plugins",metadata))else emptyList())
            require(result.isNotEmpty()){ "插件声明已识别，但媒体接口没有返回可用数据。" }
            return result
        }
        val sites=root?.optJSONArray("sites")?:JSONArray()
        val lives=root?.optJSONArray("lives")?:JSONArray()
        if(sites.length()==0&&lives.length()==0)return listOf(parse(name,url,text,kind,id,base))
        val result=mutableListOf<MediaSource>()
        val errors=mutableListOf<String>()
        for(i in 0 until minOf(sites.length(),100)){
            val site=sites.optJSONObject(i)?:continue
            val title=site.optString("name").ifBlank{site.optString("key").ifBlank{"站点 ${i+1}"}}
            val type=site.optInt("type",-1)
            val api=resolve(base,site.optString("api"))
            if(!allowed(api)||type !in setOf(-1,0,1)){errors.add(title+"：需要专用插件或接口");continue}
            val categoryNames=site.optJSONArray("categories")?.let{a->(0 until a.length()).map{a.optString(it)}.filter{it.isNotBlank()}}.orEmpty()
            val inferred=kind?:classify(title+" "+name+" "+categoryNames.joinToString(" "),SourceKind.Film)
            val sid=if(sites.length()==1)id else id+":"+site.optString("key").ifBlank{i.toString()}+":"+i
            runCatching{loadCms(title,api,inferred,sid,categoryNames)}.onSuccess{result.add(it)}.onFailure{errors.add(title+"："+(it.localizedMessage?:"接口不可用"))}
        }
        for(i in 0 until minOf(lives.length(),100)){
            val live=lives.optJSONObject(i)?:continue
            val title=live.optString("name").ifBlank{"直播 ${i+1}"}
            val address=resolve(base,live.optString("url"))
            val sid=id+":live:"+i
            runCatching{
                require(playable(address)){"没有有效的直播列表地址"}
                val imported=if(!allowed(address)||direct(address))directSource(title,address,kind?:SourceKind.Live,sid)
                    else {val response=fetch(address);if(response.type.startsWith("video/"))directSource(title,response.url,kind?:SourceKind.Live,sid)
                        else parse(title,address,response.text,kind?:SourceKind.Live,sid,response.url)}
                val guide=first(live,"epg","epgUrl","epg_url","xmltv","x-tvg-url","url-tvg").ifBlank{
                    first(requireNotNull(root),"epg","epgUrl","epg_url","xmltv","x-tvg-url","url-tvg")
                }
                val logo=first(live,"logo","logoUrl","logo_url","tvg-logo").ifBlank{
                    first(requireNotNull(root),"logo","logoUrl","logo_url","tvg-logo")
                }
                val withGuide=imported.copy(epg=imported.epg.ifBlank{SourceArtwork.resolve(base,guide)})
                applyLogoTemplate(withGuide,base,logo)
            }.onSuccess{result.add(it)}.onFailure{errors.add(title+"："+(it.localizedMessage?:"直播源不可用"))}
        }
        val metadata=root?.let{SourceFormat.pluginEntries(it)}.orEmpty()
        if(metadata.isNotEmpty())result.add(pluginSource(name,id+":plugins",metadata))
        require(result.isNotEmpty()){if(errors.isEmpty())"配置未包含支持的 HTTP(S) 站点"else errors.take(4).joinToString("\n")}
        return result
    }
    fun loadSources(name:String,url:String,kind:SourceKind?,id:String=UUID.randomUUID().toString()):List<MediaSource>{
        require(playable(url)){"请输入有效的网络播放地址"}
        val format=SourceFormat.byName(Uri.parse(url).lastPathSegment.orEmpty())
        if(format.executable)return listOf(metadataFile(name.ifBlank{Uri.parse(url).lastPathSegment.orEmpty()},format,id))
        if(kind==SourceKind.Web&&allowed(url))return listOf(webSource(name,url,id))
        if(!allowed(url)||direct(url))return listOf(directSource(name,url,kind?:if(!allowed(url))SourceKind.Live else SourceKind.Video,id))
        val response=fetch(url)
        if(response.type.contains("text/html",true)||SourceFormat.byContent(response.text)==SourceFormat.Type.WEB)return listOf(webSource(name,response.url,id))
        val detected=SourceFormat.byContent(response.text)
        if(detected.executable)return listOf(metadataFile(name.ifBlank{Uri.parse(url).host.orEmpty()},detected,id))
        if(response.type.startsWith("video/")||response.type.startsWith("audio/")&&!response.type.contains("mpegurl")||response.text.isBlank())
            return listOf(directSource(name,response.url,kind?:SourceKind.Video,id))
        val root=runCatching{JSONObject(response.text)}.getOrNull()
        if(root?.has("sites")==true||root?.has("lives")==true||root?.has("plugins")==true)return importSources(name,url,response.text,kind,id,response.url)
        if(root?.has("list")==true&&(root.has("pagecount")||root.has("class")||root.optJSONArray("list")?.optJSONObject(0)?.has("vod_id")==true)){
            return listOf(loadCms(name,url,kind?:classify(name,SourceKind.Film),id))
        }
        if(response.text.contains("<rss",true)&&response.text.contains("<video",true))return listOf(loadCms(name,url,kind?:SourceKind.Film,id))
        return listOf(parse(name,url,response.text,kind,id,response.url))
    }
    private fun cmsUrl(url:String,action:String,page:Int=1,category:String?=null,query:String?=null,ids:String?=null):String{
        val old=Uri.parse(url)
        val b=old.buildUpon().clearQuery()
        old.queryParameterNames.filterNot{it in setOf("ac","ids","pg","wd")||(it=="t"&&category!=null)}.forEach{k->old.getQueryParameters(k).forEach{b.appendQueryParameter(k,it)}}
        b.appendQueryParameter("ac",action)
        if(ids!=null)b.appendQueryParameter("ids",ids)else b.appendQueryParameter("pg",page.toString())
        if(!category.isNullOrBlank())b.appendQueryParameter("t",category)
        if(!query.isNullOrBlank())b.appendQueryParameter("wd",query)
        return b.build().toString()
    }
    private fun xmlCms(text:String):JSONObject{
        val parser=android.util.Xml.newPullParser()
        parser.setInput(java.io.StringReader(text))
        val rows=JSONArray();val categories=JSONArray();val root=JSONObject().put("list",rows).put("class",categories)
        var event=parser.eventType
        while(event!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
            if(event==org.xmlpull.v1.XmlPullParser.START_TAG){
                when(parser.name){
                    "list"->{root.put("page",parser.getAttributeValue(null,"page")?:"1");root.put("pagecount",parser.getAttributeValue(null,"pagecount")?:"1")}
                    "ty"->{val id=parser.getAttributeValue(null,"id").orEmpty();categories.put(JSONObject().put("type_id",id).put("type_name",parser.nextText()))}
                    "video"->{
                        val row=JSONObject();val depth=parser.depth;var e=parser.next()
                        val from=mutableListOf<String>();val urls=mutableListOf<String>()
                        while(e!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT&&!(e==org.xmlpull.v1.XmlPullParser.END_TAG&&parser.depth==depth)){
                            if(e==org.xmlpull.v1.XmlPullParser.START_TAG){
                                val field=when(parser.name){"id"->"vod_id";"name"->"vod_name";"type"->"type_name";"pic"->"vod_pic";"des"->"vod_content";else->null}
                                if(field!=null)row.put(field,parser.nextText())
                                else if(parser.name=="dd"){from.add(parser.getAttributeValue(null,"flag").orEmpty());urls.add(parser.nextText())}
                            }
                            e=parser.next()
                        }
                        row.put("vod_play_from",from.joinToString("\$\$\$"));row.put("vod_play_url",urls.joinToString("\$\$\$"));rows.put(row)
                    }
                }
            }
            event=parser.next()
        }
        return root
    }
    private fun cmsJson(text:String):JSONObject=if(text.trimStart().startsWith("<"))xmlCms(text)else JSONObject(text)
    private fun loadCms(name:String,url:String,kind:SourceKind,id:String,names:List<String> = emptyList()):MediaSource{
        val response=fetch(cmsUrl(url,"list"))
        val json=cmsJson(response.text)
        val parsed=hydrate(parse(name,url,json.toString(),kind,id,response.url))
        val cats=json.optJSONArray("class")?:JSONArray()
        val categories=(0 until cats.length()).mapNotNull{i->cats.optJSONObject(i)?.let{c->
            val label=c.optString("type_name");val key=c.optString("type_id");if(label.isBlank()||key.isBlank())null else label to key
        }}.toMap()
        return parsed.copy(cms=true,page=json.optInt("page",1).coerceAtLeast(1),pageCount=json.optInt("pagecount",1).coerceAtLeast(1),
            categories=categories,categoryNames=names)
    }
    fun page(source:MediaSource,page:Int,group:String="",query:String=""):MediaSource{
        require(source.cms&&allowed(source.url))
        val category=source.categories[group]
        val response=fetch(cmsUrl(source.url,"list",page,category,query=query))
        val json=cmsJson(response.text)
        val list=json.optJSONArray("list")?:json.optJSONArray("items")?:JSONArray()
        if(list.length()==0)return source.copy(items=emptyList(),page=page,pageCount=page)
        val parsed=hydrate(parse(source.name,source.url,json.toString(),source.kind,source.id,response.url))
        return source.copy(items=parsed.items,page=json.optInt("page",page).coerceAtLeast(1),pageCount=json.optInt("pagecount",page).coerceAtLeast(page))
    }
    private fun hydrate(source:MediaSource):MediaSource{
        val ids=source.items.filter{it.cover.isBlank()&&it.remoteId.isNotBlank()}.map{it.remoteId}.distinct()
        if(ids.isEmpty())return source
        val enriched=ids.chunked(20).flatMap{part->
            runCatching{
                val response=fetch(cmsUrl(source.url,"detail",ids=part.joinToString(",")))
                parse(source.name,source.url,cmsJson(response.text).toString(),source.kind,source.id,response.url).items
            }.getOrDefault(emptyList())
        }.associateBy{it.remoteId}
        return source.copy(items=source.items.map{old->enriched[old.remoteId]?.let{new->old.copy(cover=new.cover.ifBlank{old.cover},description=new.description.ifBlank{old.description},category=new.category.ifBlank{old.category},episodes=new.episodes.ifEmpty{old.episodes})}?:old})
    }
    private fun directSource(name:String,url:String,kind:SourceKind,id:String):MediaSource{
        val title=name.ifBlank{Uri.parse(url).lastPathSegment?:"网络视频"}
        return MediaSource(id,title,url,kind,listOf(SourceMedia("0",title,kind=kind,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("默认线路",url)))))))
    }
    private fun classify(raw:String,fallback:SourceKind):SourceKind{
        val s=raw.lowercase()
        return when{
            s.contains("短剧")||s.contains("short drama")||s.contains("shortdrama")->SourceKind.Drama
            s.contains("直播")||s.contains("iptv")||s.contains("央视")||s.contains("卫视")||s.contains("cctv")||s.contains("频道")->SourceKind.Live
            s.contains("电影")||s.contains("电视剧")||s.contains("动漫")||s.contains("综艺")||s.contains("movie")||s.contains("series")->SourceKind.Film
            else->fallback
        }
    }
    fun parse(name:String,url:String,text:String,forced:SourceKind?,id:String=UUID.randomUUID().toString(),base:String=url):MediaSource{
        val clean=text.trim().removePrefix("\uFEFF")
        require(clean.isNotEmpty()){"播放源为空"}
        require(!clean.startsWith("<!DOCTYPE html",true)&&!clean.startsWith("<html",true)){"该地址返回网页而非媒体列表。请提供实际媒体 API 或播放列表。"}
        require(!clean.startsWith("function ")&&!clean.startsWith("const ")&&!clean.startsWith("import ")&&!clean.startsWith("export ")){"该文件是脚本，不是声明式播放源。"}
        val items:List<SourceMedia>
        var epg=""
        var logoTemplate=""
        if(clean.startsWith("{")||clean.startsWith("[")){
            val parsed=JSONTokener(clean).nextValue()
            if(parsed is JSONObject){
                epg=SourceArtwork.resolve(base,first(parsed,"epg","epgUrl","epg_url","xmltv","x-tvg-url","url-tvg","tvg-url"))
                logoTemplate=first(parsed,"logoTemplate","logo_template","logo","logoUrl","logo_url")
            }
            val array=when(parsed){
                is JSONArray->parsed
                is JSONObject->parsed.optJSONArray("items")?:parsed.optJSONArray("list")?:parsed.optJSONArray("videos")
                    ?:parsed.optJSONArray("channels")?:parsed.optJSONArray("data")?:parsed.optJSONObject("data")?.optJSONArray("list")
                    ?:JSONArray().put(parsed)
                else->error("不支持的 JSON 格式")
            }
            val fallback=forced?:if(parsed is JSONObject)SourceKind.parse(parsed.optString("type"))?:SourceKind.Video else SourceKind.Video
            items=(0 until minOf(array.length(),MAX_ITEMS)).mapNotNull{i->
                when(val item=array.opt(i)){
                    is JSONObject->jsonItem(item,i,base,forced,fallback)
                    is String->resolve(base,item).takeIf{it.isNotBlank()}?.let{u->SourceMedia(i.toString(),Uri.parse(u).lastPathSegment?:"视频 ${i+1}",kind=fallback,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("默认线路",u)))))}
                    else->null
                }
            }
        }else if(clean.startsWith("[playlist]",true)){
            val fields=clean.lineSequence().mapNotNull{line->val eq=line.indexOf('=');if(eq>0)line.substring(0,eq).trim().lowercase() to line.substring(eq+1).trim() else null}.toMap()
            items=fields.entries.filter{it.key.matches(Regex("file[0-9]+"))}.sortedBy{it.key.removePrefix("file").toIntOrNull()?:0}.mapNotNull{(key,value)->
                val u=resolve(base,value);val number=key.removePrefix("file")
                if(u.isBlank())null else SourceMedia(number,fields["title"+number]?:Uri.parse(u).lastPathSegment?:"视频",
                    cover=SourceArtwork.resolve(base,fields["logo"+number]?:fields["image"+number]?:fields["cover"+number].orEmpty()),
                    kind=forced?:SourceKind.Video,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("默认线路",u)))))
            }
        }else if(clean.contains("<playlist",true)&&clean.contains("<trackList",true)){
            val parser=android.util.Xml.newPullParser();parser.setInput(java.io.StringReader(clean))
            val rows=mutableListOf<SourceMedia>();var title="";var address="";var cover="";var event=parser.eventType
            while(event!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
                if(event==org.xmlpull.v1.XmlPullParser.START_TAG)when(parser.name){
                    "track"->{title="";address="";cover=""}
                    "title"->title=parser.nextText()
                    "location"->address=resolve(base,parser.nextText())
                    "image"->cover=SourceArtwork.resolve(base,parser.nextText())
                }
                if(event==org.xmlpull.v1.XmlPullParser.END_TAG&&parser.name=="track"&&address.isNotBlank())rows.add(SourceMedia(rows.size.toString(),title.ifBlank{"视频"},cover=cover,kind=forced?:SourceKind.Video,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("默认线路",address))))))
                event=parser.next()
            }
            items=rows
        }else if(clean.startsWith("#EXTM3U",true)||clean.lineSequence().any{it.startsWith("#EXTINF:",true)}){
            // A media/master HLS manifest is one stream, never a list of video segments.
            if(clean.lineSequence().any{it.startsWith("#EXT-X-TARGETDURATION")||it.startsWith("#EXT-X-STREAM-INF")||it.startsWith("#EXT-X-MEDIA-SEQUENCE")}){
                require(allowed(base)){"本地 HLS 分段清单需要网络地址"}
                val live=clean.contains("#EXT-X-TARGETDURATION")&&!clean.contains("#EXT-X-ENDLIST")&&!clean.contains("#EXT-X-PLAYLIST-TYPE:VOD")
                return directSource(name,base,forced?:if(live)SourceKind.Live else SourceKind.Video,id).copy(url=url)
            }
            val header=clean.lineSequence().first()
            epg=SourceArtwork.resolve(base,attribute(header,"x-tvg-url").ifBlank{attribute(header,"url-tvg")}.ifBlank{attribute(header,"tvg-url")})
            logoTemplate=attribute(header,"logo-template").ifBlank{attribute(header,"tvg-logo")}
            var title="";var cover="";var category="";var channel="";var typed=false
            val rows=mutableListOf<SourceMedia>()
            for(line in clean.lineSequence()){
                val l=line.trim()
                if(l.startsWith("#EXTINF",true)){
                    val tvgName=attribute(l,"tvg-name")
                    title=SourceArtwork.extInfTitle(l).ifBlank{tvgName}
                    cover=SourceArtwork.coverFromM3u(base,l);category=attribute(l,"group-title");channel=attribute(l,"tvg-id")
                    if(cover.contains('{'))cover=SourceArtwork.template(base,cover,title,channel)
                    typed=channel.isNotBlank()||tvgName.isNotBlank()
                }else if(l.isNotBlank()&&!l.startsWith("#")){
                    val u=resolve(base,l)
                    if(u.isNotBlank()){
                        val k=forced?:classify(category+" "+title,if(typed||epg.isNotBlank())SourceKind.Live else SourceKind.Video)
                        val t=title.ifBlank{Uri.parse(u).lastPathSegment?:"视频 ${rows.size+1}"}
                        rows.add(SourceMedia(rows.size.toString(),t,cover,category,kind=k,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("线路 1",u)))),channelId=channel))
                    }
                    title="";cover="";category="";channel="";typed=false
                    if(rows.size>=MAX_ITEMS)break
                }
            }
            // Combine channels with the same name/group as alternative lines.
            items=rows.groupBy{if(it.kind==SourceKind.Live)it.kind.name+"|"+it.category+"|"+it.title else it.id}.values.map{group->
                val first=group.first()
                first.copy(cover=group.firstOrNull{it.cover.isNotBlank()}?.cover.orEmpty(),
                    channelId=group.firstOrNull{it.channelId.isNotBlank()}?.channelId.orEmpty(),
                    episodes=listOf(first.episodes.first().copy(lines=group.flatMap{it.episodes.first().lines}.distinctBy{it.url}.mapIndexed{i,l->l.copy(name="线路 ${i+1}")})))
            }
        }else{
            var category=""
            val rows=mutableListOf<SourceMedia>()
            clean.lineSequence().forEach{line->
                if(rows.size>=MAX_ITEMS)return@forEach
                val l=line.trim();if(l.isBlank()||l.startsWith("#"))return@forEach
                if(l.endsWith(",#genre#",true)){category=l.substringBeforeLast(',');return@forEach}
                val comma=l.indexOf(',')
                val title=if(comma>0)l.substring(0,comma).trim()else ""
                val u=resolve(base,if(comma>0)l.substring(comma+1)else l)
                if(u.isNotBlank()&&(playable(l)||comma>0)){
                    val k=forced?:classify(category+" "+title,if(category.isNotBlank())SourceKind.Live else SourceKind.Video)
                    rows.add(SourceMedia(rows.size.toString(),title.ifBlank{Uri.parse(u).lastPathSegment?:"视频"},category=category,kind=k,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("默认线路",u))))))
                }
            }
            items=rows
        }
        require(items.isNotEmpty()){"没有识别到可用视频。请检查源格式，或手动指定类型。"}
        return applyLogoTemplate(MediaSource(id,name.ifBlank{if(url.isBlank())"本地播放源"else Uri.parse(url).host?:"网络播放源"},url,forced,items,epg),base,logoTemplate)
    }
    private fun applyLogoTemplate(source:MediaSource,base:String,template:String):MediaSource{
        if(template.isBlank())return source
        // A single declared logo can describe a single channel. For a list require an explicit
        // channel placeholder so unrelated channels are never assigned the same guessed image.
        if(source.items.size>1&&!template.contains('{'))return source
        return source.copy(items=source.items.map{item->
            if(item.kind==SourceKind.Live&&item.cover.isBlank())item.copy(
                cover=SourceArtwork.template(base,template,item.title,item.channelId)
            )else item
        })
    }
    private fun attribute(s:String,key:String)=SourceArtwork.attribute(s,key)
    private fun first(o:JSONObject,vararg keys:String):String=keys.firstNotNullOfOrNull{k->o.optString(k).takeIf{it.isNotBlank()&&it!="null"}}.orEmpty()
    private fun jsonItem(o:JSONObject,i:Int,base:String,forced:SourceKind?,fallback:SourceKind):SourceMedia?{
        val title=first(o,"title","name","vod_name","channel","label").ifBlank{"视频 ${i+1}"}
        val group=first(o,"category","group","group_title","type_name")
        val channel=first(o,"tvg-id","tvg_id","channelId","channel_id","epg_id","epgId")
        val rawCover=SourceArtwork.jsonCover(base,o)
        val cover=if(rawCover.contains('{'))SourceArtwork.template(base,rawCover,title,channel)else rawCover
        val explicit=SourceKind.parse(first(o,"kind","type","mediaType"))
        val k=forced?:explicit?:classify(group+" "+title,if(o.has("vod_name"))SourceKind.Film else fallback)
        val episodes=mutableListOf<SourceEpisode>()
        val arr=o.optJSONArray("episodes")?:o.optJSONArray("playlist")?:o.optJSONArray("streams")
        if(arr!=null)for(j in 0 until arr.length()){
            val ep=arr.opt(j)
            val label=if(ep is JSONObject)first(ep,"title","name","episode").ifBlank{"第 ${j+1} 集"}else"第 ${j+1} 集"
            val lines=mutableListOf<SourceLine>()
            if(ep is JSONObject){
                val lineArray=ep.optJSONArray("lines")
                if(lineArray!=null)for(n in 0 until lineArray.length()){
                    val obj=lineArray.optJSONObject(n)
                    val u=resolve(base,obj?.let{first(it,"url","playUrl","src") }?:lineArray.optString(n))
                    if(u.isNotBlank())lines.add(SourceLine(obj?.let{first(it,"name","title")}.orEmpty().ifBlank{"线路 ${n+1}"},u))
                }
                val u=resolve(base,first(ep,"url","playUrl","src","play_url"));if(u.isNotBlank())lines.add(SourceLine("默认线路",u))
            }else if(ep is String){val u=resolve(base,ep);if(u.isNotBlank())lines.add(SourceLine("默认线路",u))}
            if(lines.isNotEmpty())episodes.add(SourceEpisode(label,lines))
        }
        val vod=first(o,"vod_play_url")
        if(episodes.isEmpty()&&vod.isNotBlank()){
            val lineNames=first(o,"vod_play_from").split("\$\$\$")
            val grouped=linkedMapOf<String,MutableList<SourceLine>>()
            vod.split("\$\$\$").forEachIndexed{li,part->
                part.split("#").forEachIndexed{j,entry->
                    val titlePart=entry.substringBefore('$',"第 ${j+1} 集")
                    val address=entry.substringAfter('$',entry)
                    val u=resolve(base,address)
                    if(u.isNotBlank())grouped.getOrPut(titlePart){mutableListOf()}.add(SourceLine(lineNames.getOrNull(li)?.ifBlank{"线路 ${li+1}"}?:"线路 ${li+1}",u))
                }
            }
            episodes.addAll(grouped.map{SourceEpisode(it.key,it.value)})
        }
        if(episodes.isEmpty()){
            val u=resolve(base,first(o,"url","playUrl","play_url","src","stream","play","address","videoUrl"))
            if(u.isNotBlank())episodes.add(SourceEpisode("播放",listOf(SourceLine("默认线路",u))))
        }
        val remote=first(o,"vod_id")
        if(episodes.isEmpty()&&remote.isBlank())return null
        return SourceMedia(remote.ifBlank{i.toString()},title,cover,group,first(o,"description","intro","vod_content","vod_blurb"),k,episodes,remote,channel)
    }
    private data class EpgLogoIndex(val ids:Map<String,String>,val names:Map<String,String>){
        fun match(id:String,title:String):String=ids[id.trim().lowercase(java.util.Locale.ROOT)]
            ?:names[SourceArtwork.normalizedName(title)].orEmpty()
    }
    private data class CachedLogos(val expires:Long,val index:EpgLogoIndex)
    private val epgLogos=LinkedHashMap<String,CachedLogos>(8,0.75f,true)
    private fun readEpgLogoIndex(url:String):EpgLogoIndex{
        val response=fetch(url,MAX_EPG_BYTES)
        val parser=android.util.Xml.newPullParser()
        parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES,false)
        // Do not load external DTDs or external XML entities.
        runCatching{parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL,false)}
        parser.setInput(java.io.StringReader(response.text))
        val ids=linkedMapOf<String,String>()
        val names=linkedMapOf<String,String>()
        val ambiguous=hashSetOf<String>()
        var event=parser.eventType
        while(event!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT&&ids.size<MAX_ITEMS){
            if(event==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.name=="programme")break
            if(event==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.name=="channel"){
                val id=parser.getAttributeValue(null,"id").orEmpty().trim().lowercase(java.util.Locale.ROOT)
                val depth=parser.depth
                val labels=mutableListOf<String>()
                var icon=""
                var e=parser.next()
                while(e!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT&&!(e==org.xmlpull.v1.XmlPullParser.END_TAG&&parser.depth==depth)){
                    if(e==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.depth==depth+1){
                        when(parser.name){
                            "display-name"->labels.add(parser.nextText())
                            "icon"->if(icon.isBlank())icon=SourceArtwork.resolve(response.url,parser.getAttributeValue(null,"src").orEmpty())
                        }
                    }
                    e=parser.next()
                }
                if(icon.isNotBlank()){
                    if(id.isNotBlank())ids.putIfAbsent(id,icon)
                    for(label in labels){
                        val key=SourceArtwork.normalizedName(label)
                        if(key.isBlank()||key in ambiguous)continue
                        val previous=names[key]
                        if(previous!=null&&previous!=icon){names.remove(key);ambiguous.add(key)}
                        else names[key]=icon
                    }
                }
            }
            event=parser.next()
        }
        return EpgLogoIndex(ids,names)
    }
    /** One cached XMLTV read per declared EPG; no opening or probing of individual streams. */
    fun liveLogoFallbacks(source:MediaSource):Map<String,String>{
        val url=source.epg
        if(!allowed(url)||url.contains('{')||source.items.none{it.kind==SourceKind.Live})return emptyMap()
        val now=System.currentTimeMillis()
        val cached=synchronized(epgLogos){epgLogos[url]?.takeIf{it.expires>now}?.index}
        val index=cached?:run{
            val result=runCatching{readEpgLogoIndex(url)}
            val logos=result.getOrDefault(EpgLogoIndex(emptyMap(),emptyMap()))
            synchronized(epgLogos){
                epgLogos[url]=CachedLogos(now+(if(result.isSuccess)6*60*60*1000L else 2*60*1000L),logos)
                while(epgLogos.size>8)epgLogos.remove(epgLogos.keys.first())
            }
            logos
        }
        return source.items.mapNotNull{item->
            if(item.kind!=SourceKind.Live)null else index.match(item.channelId,item.title).takeIf{it.isNotBlank()}?.let{item.id to it}
        }.toMap()
    }

    fun programmeGuide(url:String,channelId:String,title:String):List<String>{
        if(!allowed(url))return emptyList()
        val xml=fetch(url,MAX_EPG_BYTES).text
        val parser=android.util.Xml.newPullParser()
        parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES,false)
        parser.setInput(java.io.StringReader(xml))
        val now=System.currentTimeMillis()
        val ids=mutableSetOf<String>()
        if(channelId.isNotBlank())ids.add(channelId)
        fun stamp(raw:String?):Long{
            if(raw.isNullOrBlank())return 0L
            val format=java.text.SimpleDateFormat(if(raw.trim().length>14)"yyyyMMddHHmmss Z"else"yyyyMMddHHmmss",java.util.Locale.US)
            format.timeZone=java.util.TimeZone.getTimeZone("UTC")
            return runCatching{format.parse(raw.trim())?.time?:0L}.getOrDefault(0L)
        }
        val result=mutableListOf<Triple<Long,Long,String>>()
        var event=parser.eventType
        while(event!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
            if(event==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.name=="channel"){
                val id=parser.getAttributeValue(null,"id").orEmpty()
                val depth=parser.depth
                var e=parser.next()
                while(!(e==org.xmlpull.v1.XmlPullParser.END_TAG&&parser.depth==depth)&&e!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
                    if(e==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.name=="display-name"&&parser.nextText().equals(title,true))ids.add(id)
                    e=parser.next()
                }
            }else if(event==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.name=="programme"&&parser.getAttributeValue(null,"channel") in ids){
                val start=stamp(parser.getAttributeValue(null,"start"));val stop=stamp(parser.getAttributeValue(null,"stop"))
                val depth=parser.depth;var name=""
                var e=parser.next()
                while(!(e==org.xmlpull.v1.XmlPullParser.END_TAG&&parser.depth==depth)&&e!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT){
                    if(e==org.xmlpull.v1.XmlPullParser.START_TAG&&parser.name=="title")name=parser.nextText()
                    e=parser.next()
                }
                if(name.isNotBlank()&&stop>now&&start<now+86400000L)result.add(Triple(start,stop,name))
            }
            event=parser.next()
        }
        val formatter=java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault())
        return result.sortedBy{it.first}.take(24).map{(start,stop,name)->
            (if(start<=now&&stop>now)"正在播出 · "else "")+formatter.format(java.util.Date(start))+"  "+name
        }
    }
    fun detail(source:MediaSource,item:SourceMedia):SourceMedia{
        if(item.episodes.isNotEmpty())return item
        require(item.remoteId.isNotBlank()&&allowed(source.url)){"该接口没有提供可播放地址"}
        val old=Uri.parse(source.url)
        val builder=old.buildUpon().clearQuery()
        old.queryParameterNames.filterNot{it in setOf("ac","ids","pg","wd")}.forEach{k->old.getQueryParameters(k).forEach{builder.appendQueryParameter(k,it)}}
        val url=builder.appendQueryParameter("ac","detail").appendQueryParameter("ids",item.remoteId).build().toString()
        val response=fetch(url)
        val detail=parse(source.name,source.url,cmsJson(response.text).toString(),item.kind,source.id,response.url).items.first()
        require(detail.episodes.isNotEmpty()){"接口未返回直接可播放的剧集"}
        return detail.copy(id=item.id,remoteId=item.remoteId,cover=detail.cover.ifBlank{item.cover})
    }
    fun save(context:Context,sources:List<MediaSource>){
        val array=JSONArray()
        sources.forEach{s->array.put(JSONObject().put("id",s.id).put("name",s.name).put("url",s.url).put("kind",s.kind?.name?:"").put("epg",s.epg).put("cms",s.cms).put("page",s.page).put("pageCount",s.pageCount).put("categories",JSONObject(s.categories)).put("categoryNames",JSONArray(s.categoryNames)).put("items",JSONArray().apply{
            s.items.forEach{i->put(JSONObject().put("id",i.id).put("title",i.title).put("cover",i.cover).put("category",i.category).put("description",i.description).put("kind",i.kind.name).put("remoteId",i.remoteId).put("channelId",i.channelId).put("externalUrl",i.externalUrl).put("episodes",JSONArray().apply{
                i.episodes.forEach{e->put(JSONObject().put("title",e.title).put("lines",JSONArray().apply{e.lines.forEach{l->put(JSONObject().put("name",l.name).put("url",l.url))}}))}
            }))}
        }))}
        val file=java.io.File(context.filesDir,"media_sources.json")
        val tmp=java.io.File(context.filesDir,"media_sources.tmp")
        tmp.writeText(array.toString());check(tmp.renameTo(file))
    }
    fun restore(context:Context):List<MediaSource> =runCatching{
        val a=JSONArray(java.io.File(context.filesDir,"media_sources.json").readText())
        (0 until a.length()).map{n->val s=a.getJSONObject(n);val items=s.getJSONArray("items")
            MediaSource(s.getString("id"),s.getString("name"),s.optString("url"),SourceKind.parse(s.optString("kind")),(0 until items.length()).map{j->
                val i=items.getJSONObject(j);val eps=i.getJSONArray("episodes")
                SourceMedia(i.getString("id"),i.getString("title"),i.optString("cover"),i.optString("category"),i.optString("description"),SourceKind.parse(i.optString("kind"))?:SourceKind.Video,(0 until eps.length()).map{k->
                    val e=eps.getJSONObject(k);val ls=e.getJSONArray("lines")
                    SourceEpisode(e.getString("title"),(0 until ls.length()).map{l->val v=ls.getJSONObject(l);SourceLine(v.getString("name"),v.getString("url"))})
                },i.optString("remoteId"),i.optString("channelId"),i.optString("externalUrl"))
            },s.optString("epg"),s.optBoolean("cms"),s.optInt("page",1),s.optInt("pageCount",1),s.optJSONObject("categories")?.let{c->c.keys().asSequence().associateWith{c.optString(it)}}.orEmpty(),s.optJSONArray("categoryNames")?.let{a->(0 until a.length()).map{a.optString(it)}}.orEmpty())
        }
    }.getOrDefault(emptyList())
}
