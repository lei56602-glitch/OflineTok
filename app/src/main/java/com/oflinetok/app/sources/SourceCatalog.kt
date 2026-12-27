package com.oflinetok.app.sources

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal enum class SourceKind(val label:String){
    Video("短视频"),Live("电视直播"),Film("影视点播"),Drama("短剧"),Library("网络媒体库"),Web("外部网页"),Plugin("插件管理");
    companion object{
        fun parse(s:String?):SourceKind?=entries.firstOrNull{it.name.equals(s,true)||it.label==s}
            ?:when(s?.lowercase()){
                "iptv","tv","直播","电视"->Live;"movie","vod","series","电影","电视剧"->Film
                "short","shortdrama","短剧"->Drama;"video","视频","短视频","shortvideo","网络视频"->Video;"library","webdav","smb","dlna","jellyfin","emby","plex","媒体库"->Library;"网页链接"->Web;else->null
            }
    }
}
internal data class SourceLine(val name:String,val url:String,val external:Boolean=false,val flag:String="")
internal data class SourceEpisode(val title:String,val lines:List<SourceLine>)
internal data class SourceMedia(val id:String,val title:String,val cover:String="",val category:String="",val description:String="",val kind:SourceKind,
    val episodes:List<SourceEpisode>,val remoteId:String="",val channelId:String="",val externalUrl:String="",val metadata:SourceMetadata=SourceMetadata())
internal data class MediaSource(val id:String,val name:String,val url:String,val kind:SourceKind?,val items:List<SourceMedia>,val epg:String="",val cms:Boolean=false,val page:Int=1,val pageCount:Int=1,val categories:Map<String,String> = emptyMap(),val categoryNames:List<String> = emptyList(),val state:SourceImportState=SourceImportState.Ready,val notice:String="",val origin:String="",val stationKey:String="",val engine:SourceEngine=SourceEngine.Unknown,val bridgeTarget:SourceBridgeTarget?=null,val runtimeId:String="",val runtimeVersion:Int=0,val playUrl:String="",val parsers:List<SourceParseRule> = emptyList(),val parseFlags:List<String> = emptyList(),val runtimeAutoCategory:String="")
internal object SourceCatalog{
    private const val MAX_BYTES=12*1024*1024
    private const val MAX_EPG_BYTES=32*1024*1024
    private const val MAX_ITEMS=30000
    fun allowed(url:String):Boolean=SourceAddress.parse(url)!=null
    fun playable(url:String):Boolean=runCatching{
        val u=Uri.parse(url)
        val scheme=u.scheme?.lowercase()
        if(scheme=="http"||scheme=="https")SourceAddress.parse(url)!=null
        else scheme in setOf("rtsp","rtsps","rtmp","rtmps","udp","rtp","srt")&&!u.host.isNullOrBlank()&&(u.userInfo==null||u.scheme in setOf("udp","rtp")&&u.userInfo.isNullOrEmpty())
    }.getOrDefault(false)
    private fun resolve(base:String,value:String):String{
        val v=value.trim()
        if(v.isBlank()||v.startsWith("javascript:",true)||v.any{it.isWhitespace()}||v.startsWith("csp_",true))return ""
        if(playable(v))return SourceAddress.request(v)?:v
        val result=SourceAddress.resolve(base,v)?.toString().orEmpty()
        return result.takeIf(::playable).orEmpty()
    }
    private fun read(input:InputStream,maxBytes:Int=MAX_BYTES,access:SourceAccess=SourceAccess()):String =
        SourcePayload.decode(SourcePayload.readBytes(input,maxBytes),maxBytes,access.key,access.algorithm,access.iv)
    fun readFile(context:Context,uri:Uri,access:SourceAccess=SourceAccess())=read(requireNotNull(context.contentResolver.openInputStream(uri)),access=access)
    private data class Response(val url:String,val text:String,val type:String)
    private fun fetch(initial:String,maxBytes:Int=MAX_BYTES,access:SourceAccess=SourceAccess(),referer:String="",timeoutMs:Int=12000):Response{
        var address=SourceAddress.request(initial)?:error("请输入有效的 HTTP 或 HTTPS 地址")
        val visited=hashSetOf<String>()
        repeat(5){hop->
            require(visited.add(address)){"播放源重定向循环"}
            val conn=URL(address).openConnection() as HttpURLConnection
            try{
                conn.instanceFollowRedirects=false
                conn.connectTimeout=timeoutMs.coerceIn(1000,12000);conn.readTimeout=(timeoutMs*1.5).toInt().coerceIn(1500,18000)
                conn.setRequestProperty("Accept","application/json, application/vnd.apple.mpegurl, audio/x-mpegurl, text/plain, */*")
                conn.setRequestProperty("User-Agent","XiaoLiVideo/3.0 (TVBox-compatible)")
                if(referer.isNotBlank())conn.setRequestProperty("Referer",referer)
                access.headers(address).forEach{(key,value)->conn.setRequestProperty(key,value)}
                val code=conn.responseCode
                if(code in setOf(301,302,303,307,308)){
                    address=SourceAddress.redirect(address,conn.getHeaderField("Location").orEmpty())?:error("无效或不安全的 HTTP 跳转")
                }else{
                    if(code !in 200..299)throw SourceHttpStatus(code,SourceAddress.diagnosticHost(address),hop)
                    val type=conn.contentType.orEmpty()
                    if(type.startsWith("video/")||type.startsWith("audio/")&&!type.contains("mpegurl"))
                        return Response(address,"",type)
                    return Response(address,read(conn.inputStream,maxBytes,access.forUrl(address)),type)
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
        return MediaSource(id,name.ifBlank{"插件配置"},"",SourceKind.Plugin,items,state=SourceImportState.Unsupported,notice="需要可信兼容引擎",engine=entries.firstOrNull()?.let{SourceEngine.file(it.second)}?:SourceEngine.OtherPlugin)
    }
    fun metadataFile(name:String,format:SourceFormat.Type,id:String):MediaSource=
        pluginSource(name,id,listOf(name.ifBlank{"外部插件"} to format))
    private fun webSource(name:String,address:String,id:String):MediaSource{
        require(allowed(address)){"无法打开此网页地址"}
        val title=name.ifBlank{Uri.parse(address).host?:"网页链接"}
        return MediaSource(id,title,address,SourceKind.Web,listOf(SourceMedia("web",title,category="外部网页",
            kind=SourceKind.Web,episodes=emptyList(),externalUrl=address)))
    }
    /**
     * TVBox configs written for TVBoxOSC/FongMi may contain "./jar/xxx.jar" or "./json/xxx.json".
     * FongMi resolves them against the config URL before parsing (Decoder.fix), so the spider,
     * its ext files and other relative entries become absolute http(s) addresses.
     */
    internal fun resolveConfigPaths(base:String,text:String):String{
        // Only resolve JSON values that are themselves relative paths. A global text
        // replacement also rewrites existing absolute URLs containing /../, escaped
        // script bodies, poster descriptions, and search parameters.
        if(SourceAddress.parse(base)==null||!text.trimStart().startsWith("{")||
            (!text.contains("./")&&!text.contains("../")))return text
        val root=runCatching{JSONTokener(text.trim().removePrefix("\uFEFF")).nextValue() as? JSONObject}.getOrNull()?:return text
        fun resolveValue(raw:String):String{
            val segments=raw.split(";md5;",limit=2)
            val relative=segments.first().trim()
            if(!relative.startsWith("./")&&!relative.startsWith("../"))return raw
            val absolute=SourceAddress.resolve(base,relative)?.toString()?:return raw
            if(segments.size==1)return absolute
            val checksum=segments[1].trim()
            val hash=if(checksum.startsWith("./")||checksum.startsWith("../"))
                SourceAddress.resolve(base,checksum)?.toString()?:checksum else checksum
            return absolute+";md5;"+hash
        }
        val pathFields=setOf("spider","jar","ext","api","url","wallpaper","logo","src",
            "cover","image","epg","playurl","siteurl","logourl","logo_template","logotemplate")
        fun transform(value:Any?,field:String=""):Any?=when(value){
            is String->if(field.lowercase() in pathFields)resolveValue(value)else value
            is JSONObject->{
                val keys=value.keys().asSequence().toList()
                keys.forEach{key->value.put(key,transform(value.opt(key),key))}
                value
            }
            is JSONArray->{
                for(i in 0 until value.length())value.put(i,transform(value.opt(i),field))
                value
            }
            else->value
        }
        return (transform(root) as JSONObject).toString()
    }
    fun importSources(name:String,url:String,text:String,kind:SourceKind?,id:String=UUID.randomUUID().toString(),base:String=url,access:SourceAccess=SourceAccess(),context:Context?=null):List<MediaSource>{
        val detected=SourceFormat.byContent(text)
        if(detected.executable)return listOf(metadataFile(name,detected,id))
        if(detected==SourceFormat.Type.WEB&&allowed(base))return listOf(webSource(name,base,id))
        if(detected==SourceFormat.Type.WEB)error("本地网页不是播放源，请提供网页链接")
        val configText=resolveConfigPaths(base,text)
        val root=runCatching{JSONTokener(configText.trim().removePrefix("\uFEFF")).nextValue() as? JSONObject}.getOrNull()
        val pluginManifest=root?.takeUnless{it.has("sites")||it.has("lives")}?.let{SourcePluginManifest.inspect(it,base)}
        if(pluginManifest!=null){
            val bridge=root?.optString("schema")=="xiaoli.source-bridge.v1"
            if(bridge)require(pluginManifest.unsupported==0&&pluginManifest.adapters.isNotEmpty()){"兼容映射存在无效接口或站源身份"}
            if(pluginManifest.adapters.isEmpty()){
                val entries=root?.let{SourceFormat.pluginEntries(it)}.orEmpty()
                require(entries.isNotEmpty()){"未知插件协议，未找到可识别的声明式接口或插件格式"}
                return listOf(pluginSource(name.ifBlank{root?.optString("name").orEmpty()},id,entries))
            }
            val imported=pluginManifest.adapters.mapIndexed{index,adapter->
                val sid=if(pluginManifest.adapters.size==1)id else id+":adapter:"+index
                val inferred=SourceKind.parse(adapter.kind)?:kind?:classify(adapter.name+" "+name,SourceKind.Video)
                runCatching{
                    when(adapter.format){
                        SourcePluginManifest.Format.CMS_JSON,SourcePluginManifest.Format.CMS_XML->
                            loadCms(adapter.name,adapter.endpoint,inferred,sid,adapter.categories,access)
                        SourcePluginManifest.Format.DIRECT->directSource(adapter.name,adapter.endpoint,inferred,sid)
                        SourcePluginManifest.Format.PLAYLIST,SourcePluginManifest.Format.MEDIA_JSON->{
                            val response=fetch(adapter.endpoint,access=access)
                            parse(adapter.name,adapter.endpoint,response.text,inferred,sid,response.url)
                        }
                    }
                }.getOrElse{pending(adapter.name,sid,inferred,"声明式接口没有返回可用目录，可更新重试。",SourceImportState.Failed,adapter.endpoint,url)}.let{feed->if(adapter.target!=null)feed.copy(engine=SourceEngine.Bridge,bridgeTarget=adapter.target)else feed}
            }
            val metadata=if(bridge)emptyList()else root?.let{SourceFormat.pluginEntries(it)}.orEmpty()
            val result=imported+(if(metadata.isNotEmpty())listOf(pluginSource(name,id+":plugins",metadata))else emptyList())
            require(result.isNotEmpty()){ "插件声明已识别，但媒体接口没有返回可用数据。" }
            return result
        }
        val sites=root?.optJSONArray("sites")?:JSONArray()
        val lives=root?.optJSONArray("lives")?:JSONArray()
        val parserConfig=SourceParserConfig.parse(root)
        if(sites.length()==0&&lives.length()==0)return listOf(parse(name,url,configText,kind,id,base).let{feed->
            feed.copy(playUrl=root?.optString("playUrl")?.trim().orEmpty(),parsers=parserConfig.parses,parseFlags=parserConfig.flags)
        })
        val result=mutableListOf<MediaSource>()
        // 154 个站点的配置不罕见（jsm.json 的直连 CMS 就在第 123-139 位），不能截断到 100。
        for(i in 0 until minOf(sites.length(),400)){
            val site=sites.optJSONObject(i)?:continue
            val title=site.optString("name").ifBlank{site.optString("key").ifBlank{"站点 ${i+1}"}}
            val sid=id+":site:"+i
            val inferred=SourceImportRules.siteKind(site)
            val engine=SourceEngine.site(site)
            val stationKey=site.optString("key").trim().take(256)
            val endpoint=SourceImportRules.siteEndpoint(site)
            val categoryNames=site.optJSONArray("categories")?.let{a->(0 until a.length()).map{a.optString(it)}.filter{it.isNotBlank()}}.orEmpty()
            val sitePlayUrl=site.optString("playUrl").trim()
            // Type 4 has its own JSON catalogue/player contract; never treat it as a regular CMS.
            val remote4=site.optInt("type",-1)==4&&endpoint!=null&&
                site.optJSONObject("ext")?.optString("format").orEmpty().lowercase() !in setOf("cms","cms_json","cms_xml","playlist","m3u","media_json","xpath","xpath-xml")
            if(remote4&&context!=null&&inferred in setOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video)){
                val api=resolve(base,requireNotNull(endpoint))
                val ext=site.opt("ext")?.takeUnless{it==JSONObject.NULL}?.toString().orEmpty()
                val entry=pending(title,sid,inferred,"Type 4 数据接口",origin=url).copy(stationKey=stationKey,engine=SourceEngine.Runtime)
                val bound=runCatching{SourceRuntimeClient.register(context,entry,api,ext)}
                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,notice=it.localizedMessage?:"Type 4 接口未返回有效目录",url=api)}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            // TVBox spider JAR sites (type 3 / csp_*): run the configuration's spider package in the private engine process.
            val siteApi=site.optString("api").trim()
            val siteJar=site.optString("jar").trim().ifBlank{root?.optString("spider").orEmpty().trim()}
            // FongMi BaseLoader.isJs() 只看 api 是否 .js/.mjs，不看 type：
            // 有些配置省略 type 或写 0/1。这类站源走内置 QuickJS，不能被误当成 CMS 接口。
            if(context!=null&&SourceImportRules.isJsApi(siteApi)){
                val jsUrl=resolve(base,siteApi)
                val extRaw=site.opt("ext")
                val extValue=when(extRaw){null,JSONObject.NULL->"";is String->extRaw;else->extRaw.toString()}
                val entry=pending(title,sid,inferred,"QuickJS JavaScript 站源",origin=url)
                    .copy(stationKey=stationKey,engine=SourceEngine.JavaScript)
                val bound=runCatching{SourceRuntimeClient.registerJs(context,entry,jsUrl,extValue)}
                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,
                    notice=it.localizedMessage?:"QuickJS 站源未返回兼容目录",url=jsUrl)}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            // FongMi Node.js 运行时站源（node:xxx.js）：交给外部 Node.js 模块执行。
            // FongMi NodeLoader 原样把 api（含 node: 前缀）传给模块；这里只把相对脚本地址补成绝对地址。
            if(context!=null&&siteApi.startsWith("node:",true)){
                val rawNode=siteApi.substring(5).trim()
                val resolved=resolve(base,rawNode)
                val nodeApi=if(resolved.isNotBlank())"node:$resolved" else siteApi
                val entry=pending(title,sid,inferred,"Node.js 站源",origin=url)
                    .copy(stationKey=stationKey,engine=SourceEngine.Node)
                val bound=runCatching{SourceRuntimeClient.registerNode(context,entry,nodeApi)}
                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,
                    notice=it.localizedMessage?:"Node.js 站源未返回兼容目录",url=resolved.ifBlank{rawNode})}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            // FongMi Python 运行时站源（./py/xxx.py）：交给外部 Python 模块执行。
            if(context!=null&&siteApi.endsWith(".py",true)&&!siteApi.startsWith("csp_",true)){
                val pyUrl=resolve(base,siteApi)
                val extRaw=site.opt("ext")
                val extValue=when(extRaw){null,JSONObject.NULL->"";is String->extRaw;else->extRaw.toString()}
                val entry=pending(title,sid,inferred,"Python 站源",origin=url)
                    .copy(stationKey=stationKey,engine=SourceEngine.Python)
                val bound=runCatching{SourceRuntimeClient.registerPy(context,entry,pyUrl,extValue)}
                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,
                    notice=it.localizedMessage?:"Python 站源未返回兼容目录",url=pyUrl)}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(context!=null&&siteApi.startsWith("csp_",true)&&siteJar.isNotBlank()&&siteApi.matches(Regex("csp_[A-Za-z0-9_$]{1,120}"))){
                val extRaw=site.opt("ext")
                val extValue=when(extRaw){null,JSONObject.NULL->"";is String->extRaw;else->extRaw.toString()}
                val entry=pending(title,sid,inferred,"TVBox 插件站源",origin=url).copy(stationKey=stationKey,engine=SourceEngine.Csp)
                val bound=runCatching{SourceRuntimeClient.registerJar(context,entry,siteJar,siteApi,extValue)}
                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,notice=it.localizedMessage?:"插件站源未返回有效目录",url=siteJar.substringBefore(";md5;"))}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(engine==SourceEngine.Csp&&siteJar.isBlank()){
                result.add(pending(title,sid,inferred,"该站点是 TVBox 插件站源（$siteApi），但配置里没有提供 spider 插件 jar 文件。",origin=url)
                    .copy(stationKey=stationKey,engine=SourceEngine.Csp,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(engine in setOf(SourceEngine.NativeDouban,SourceEngine.Native360,SourceEngine.NativeHtml,SourceEngine.NativeBili)){
                val feed=runCatching{loadNative(title,site,engine,inferred,sid,access)}
                    .getOrElse{pending(title,sid,inferred,"内置影视目录暂不可用，可稍后重新识别。",SourceImportState.Failed,origin=url)}
                result.add(feed.copy(origin=url,stationKey=stationKey,engine=engine,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(endpoint==null){
                result.add(pending(title,sid,inferred,"${engine.label}：当前内置引擎不支持此执行型插件；可连接站源明确提供的授权数据接口。",origin=url).copy(stationKey=stationKey,engine=engine,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
            }else{
                val api=resolve(base,endpoint)
                runCatching{
                    require(allowed(api)){"接口地址无效"}
                    when(site.optJSONObject("ext")?.optString("format")?.lowercase()){
                        "xpath","xpath-xml"->{
                            val response=fetch(api,access=access);val ext=requireNotNull(site.optJSONObject("ext"))
                            val items=XPathCatalog.read(response.url,response.text,ext.optString("rows"),ext.optString("title"),ext.optString("url"),ext.optString("cover")).map{it.copy(kind=inferred)}
                            require(items.isNotEmpty()){"XPath 没有识别到可播放视频"}
                            MediaSource(sid,title,api,inferred,items)
                        }
                        "playlist","m3u","media_json"->{val response=fetch(api,access=access);parse(title,api,response.text,inferred,sid,response.url)}
                        else->loadCms(title,api,inferred,sid,categoryNames,access)
                    }
                }.onSuccess{result.add(it.copy(origin=url,stationKey=stationKey,engine=engine,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))}.onFailure{
                    result.add(pending(title,sid,inferred,"接口未返回兼容的媒体目录，可更新重试。",SourceImportState.Failed,api,url).copy(stationKey=stationKey,engine=engine,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                }
            }
        }
        for(i in 0 until minOf(lives.length(),100)){
            val live=lives.optJSONObject(i)?:continue
            val title=live.optString("name").ifBlank{"直播 ${i+1}"}
            val address=resolve(base,live.optString("url"))
            val sid=id+":live:"+i
            if(!playable(address)){
                result.add(pending(title,sid,SourceKind.Live,"直播列表无法读取，可更新重试。",SourceImportState.Failed,address,url).copy(engine=SourceEngine.Playlist,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            val guide=first(live,"epg","epgUrl","epg_url","xmltv","x-tvg-url","url-tvg").ifBlank{
                first(requireNotNull(root),"epg","epgUrl","epg_url","xmltv","x-tvg-url","url-tvg")
            }
            // Like FongMi, importing a configuration only keeps the live list address.
            // The playlist is fetched when the live project is selected; a slow/dead M3U
            // server can no longer make "确认导入" hang for minutes.
            result.add(MediaSource(sid,title,address,SourceKind.Live,emptyList(),epg=SourceArtwork.resolve(base,guide),
                state=SourceImportState.Ready,origin=url,engine=SourceEngine.Playlist,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
        }
        require(result.isNotEmpty()){"配置没有有效的站点或直播列表"}
        return result
    }
    private fun nativeCategories(engine:SourceEngine)=when(engine){
        SourceEngine.NativeDouban->linkedMapOf("热门电影" to "movie|热门","高分电影" to "movie|豆瓣高分","热播剧集" to "tv|热门","热播综艺" to "tv|综艺","动漫" to "tv|日本动画","纪录片" to "movie|纪录片")
        SourceEngine.Native360,SourceEngine.NativeBili->linkedMapOf("电影" to "1","电视剧" to "2","综艺" to "3","动漫" to "4")
        else->emptyMap()
    }
    private fun nativeItem(id:String,title:String,cover:String="",kind:SourceKind,category:String,description:String="",external:String="",meta:SourceMetadata=SourceMetadata())=
        SourceMedia(id,title,cover,category,description,kind,emptyList(),remoteId=id,externalUrl=external,metadata=meta)
    private fun loadNative(name:String,site:JSONObject,engine:SourceEngine,kind:SourceKind,id:String,access:SourceAccess):MediaSource{
        val categories=nativeCategories(engine)
        if(engine==SourceEngine.NativeHtml){
            val ext=site.optJSONObject("ext")
            val base=site.optString("ext").takeIf(::allowed)
                ?:listOf("siteUrl","site_url","url","api").firstNotNullOfOrNull{k->ext?.optString(k)?.takeIf(::allowed)}
                ?:error("该站源没有公开网页地址")
            val response=fetch(base,access=access,timeoutMs=5000)
            val doc=org.jsoup.Jsoup.parse(response.text,response.url)
            val rows=doc.select(".module-item,.myui-vodlist__box,.stui-vodlist__box,.vodlist_box,.bt_img li,.video-item,article").take(300)
            val candidates=if(rows.isEmpty())doc.select("a[href]").take(600)else rows
            val items=candidates.mapIndexedNotNull{index,element->
                val anchor=if(element.tagName()=="a")element else element.selectFirst("a[href]")?:return@mapIndexedNotNull null
                val address=SourceAddress.resolve(response.url,anchor.attr("href"))?.toString().orEmpty()
                if(address.isBlank()||address==response.url||direct(address))return@mapIndexedNotNull null
                val image=element.selectFirst("img")
                val cover=image?.let{img->listOf("data-original","data-src","data-lazy-src","src").firstNotNullOfOrNull{k->img.attr(k).takeIf{it.isNotBlank()}}}.orEmpty()
                val title=listOf(anchor.attr("title"),image?.attr("alt").orEmpty(),element.selectFirst(".module-poster-item-title,.title,.name,h3")?.text().orEmpty(),anchor.text())
                    .firstOrNull{it.isNotBlank()}?.trim()?.take(240).orEmpty()
                if(title.isBlank()||cover.isBlank())return@mapIndexedNotNull null
                nativeItem("html:$index",title,SourceArtwork.resolve(response.url,cover),kind,"影视",external=address)
            }.distinctBy{it.externalUrl}
            require(items.isNotEmpty()){"网页中没有可用的海报和影视条目"}
            return MediaSource(id,name,base,kind,items,cms=true,categories=emptyMap())
        }
        val first=nativePage(MediaSource(id,name,"",kind,emptyList(),cms=true,categories=categories,engine=engine),1,"","",access)
        require(first.items.isNotEmpty()){"公开目录没有返回影视项目"}
        return first.copy(name=name,engine=engine,cms=true)
    }
    private fun nativePage(source:MediaSource,page:Int,group:String,query:String,access:SourceAccess):MediaSource{
        val engine=source.engine
        val items=when(engine){
            SourceEngine.NativeDouban->{
                val raw=source.categories[group].orEmpty().split("|",limit=2)
                val type=raw.getOrNull(0).takeIf{it in setOf("movie","tv")}?:if(source.kind==SourceKind.Drama)"tv" else "movie"
                val tag=raw.getOrNull(1).orEmpty().ifBlank{"热门"}
                if(query.isNotBlank()){
                    val searchUrl=Uri.parse("https://movie.douban.com/j/subject_suggest").buildUpon().appendQueryParameter("q",query).build().toString()
                    val response=fetch(searchUrl,access=access,referer="https://movie.douban.com/",timeoutMs=7000)
                    val rows=org.json.JSONTokener(response.text).nextValue() as? JSONArray?:JSONArray()
                    return source.copy(items=(0 until minOf(rows.length(),60)).mapNotNull{i->rows.optJSONObject(i)?.let{o->
                        val id=o.optString("id").trim();val title=o.optString("title").trim()
                        if(id.isBlank()||title.isBlank())null else nativeItem("douban:$id",title,
                            SourceArtwork.resolve(response.url,o.optString("img").ifBlank{o.optString("cover")}),
                            if(type=="tv")SourceImportRules.categoryKind(group)else SourceKind.Film,group.ifBlank{"影视"},
                            external="https://movie.douban.com/subject/$id/",meta=SourceMetadata(year=o.optString("year")))
                    }},page=page,pageCount=page,cms=true)
                }
                val url=Uri.parse("https://movie.douban.com/j/search_subjects").buildUpon()
                    .appendQueryParameter("type",type).appendQueryParameter("tag",tag).appendQueryParameter("sort","recommend")
                    .appendQueryParameter("page_limit","20").appendQueryParameter("page_start",((page-1).coerceAtLeast(0)*20).toString())
                    .apply{if(query.isNotBlank())appendQueryParameter("q",query)}.build().toString()
                val response=fetch(url,access=access,referer="https://movie.douban.com/",timeoutMs=7000)
                val rows=JSONObject(response.text).optJSONArray("subjects")?:JSONArray()
                (0 until minOf(rows.length(),100)).mapNotNull{i->rows.optJSONObject(i)?.let{o->
                    val id=o.optString("id").trim();val title=o.optString("title").trim()
                    if(id.isBlank()||title.isBlank())null else{
                        val cover=SourceArtwork.resolve(response.url,o.optString("cover").ifBlank{o.optString("url")})
                        val category=group.ifBlank{if(type=="tv")"剧集" else "电影"}
                        nativeItem("douban:$id",title,cover,if(type=="tv")SourceImportRules.categoryKind(category)else SourceKind.Film,category,
                            external="https://movie.douban.com/subject/$id/",meta=SourceMetadata(score=o.optString("rate")))
                    }
                }}
            }
            SourceEngine.Native360->{
                val type=source.categories[group]?.toIntOrNull()?.takeIf{it in 1..4}?:1
                val url=Uri.parse("https://api.web.360kan.com/v1/filter/list").buildUpon()
                    .appendQueryParameter("catid",type.toString()).appendQueryParameter("rank","rankhot")
                    .appendQueryParameter("cat","").appendQueryParameter("area","").appendQueryParameter("year","")
                    .appendQueryParameter("pageno",page.toString()).appendQueryParameter("size","24")
                    .apply{if(query.isNotBlank())appendQueryParameter("keyword",query)}.build().toString()
                val response=fetch(url,access=access,referer="https://www.360kan.com/",timeoutMs=7000)
                val data=JSONObject(response.text).optJSONObject("data")?:JSONObject()
                val rows=data.optJSONArray("movies")?:JSONArray()
                (0 until minOf(rows.length(),100)).mapNotNull{i->rows.optJSONObject(i)?.let{o->
                    val id=o.optString("id").trim();val title=o.optString("title").trim()
                    if(id.isBlank()||title.isBlank())null else{
                        val category=group.ifBlank{when(type){2->"电视剧";3->"综艺";4->"动漫";else->"电影"}}
                        val poster=o.optString("cdncover").ifBlank{o.optString("cover")}
                        val platform=o.optJSONObject("playlinks")?.keys()?.asSequence()
                            ?.mapNotNull{k->o.optJSONObject("playlinks")?.optString(k)?.takeIf{allowed(it)}}?.firstOrNull().orEmpty()
                        nativeItem("360:$type:$id",title,SourceArtwork.resolve(response.url,poster),
                            if(type==2)SourceImportRules.categoryKind(category)else SourceKind.Film,category,o.optString("description"),platform,
                            SourceMetadata(year=o.optString("pubdate"),area=stringList(o.opt("area")),genre=stringList(o.opt("moviecategory")),
                                director=stringList(o.opt("director")),actors=stringList(o.opt("actor")),score=o.optString("score")))
                    }
                }}
            }
            SourceEngine.NativeBili->{
                val type=source.categories[group]?.toIntOrNull()?.takeIf{it in 1..4}?:1
                val keyword=query.ifBlank{when(type){2->"电视剧";3->"综艺";4->"动漫";else->"电影"}}
                val url=Uri.parse("https://api.bilibili.com/x/web-interface/search/type").buildUpon()
                    .appendQueryParameter("search_type","video").appendQueryParameter("keyword",keyword).appendQueryParameter("page",page.toString()).build().toString()
                val response=fetch(url,access=access,referer="https://www.bilibili.com/",timeoutMs=7000)
                val data=JSONObject(response.text).optJSONObject("data")?:JSONObject()
                val rows=data.optJSONArray("result")?:JSONArray()
                (0 until minOf(rows.length(),100)).mapNotNull{i->rows.optJSONObject(i)?.let{o->
                    val bvid=o.optString("bvid").trim()
                    val title=android.text.Html.fromHtml(o.optString("title"),android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                    if(bvid.isBlank()||title.isBlank())null else nativeItem("bili:$bvid",title,SourceArtwork.resolve(response.url,o.optString("pic")),
                        SourceKind.Film,group.ifBlank{"视频"},o.optString("description"),"https://www.bilibili.com/video/$bvid/")
                }}
            }
            else->source.items
        }
        return source.copy(items=items,page=page.coerceAtLeast(1),pageCount=page+if(items.size>=20)1 else 0,
            categoryNames=source.categories.keys.toList(),cms=true)
    }
    private fun stringList(value:Any?):String=when(value){
        is JSONArray->(0 until value.length()).mapNotNull{value.opt(it)?.toString()?.takeIf{v->v.isNotBlank()&&v!="null"}}.distinct().joinToString("、")
        is String->value.replace(Regex("[,，/|]+"),"、").trim()
        else->""
    }
    private fun nativeDetail(source:MediaSource,item:SourceMedia,access:SourceAccess):SourceMedia{
        if(source.engine==SourceEngine.NativeHtml||source.engine==SourceEngine.NativeBili)return item.copy(externalUrl=item.externalUrl.takeIf{allowed(it)}.orEmpty())
        if(source.engine==SourceEngine.NativeDouban){
            val id=item.remoteId.removePrefix("douban:")
            require(id.matches(Regex("[0-9]{1,24}"))){"豆瓣影片编号无效"}
            val response=fetch("https://m.douban.com/rexxar/api/v2/movie/$id",access=access,referer="https://m.douban.com/movie/subject/$id/",timeoutMs=7000)
            val obj=JSONObject(response.text)
            val image=obj.optJSONObject("pic")?.let{it.optString("normal").ifBlank{it.optString("large")}}.orEmpty()
            val rating=obj.optJSONObject("rating")?.optString("value").orEmpty()
            val trailers=mutableListOf<SourceLine>()
            val videos=obj.optJSONArray("trailers")?:JSONArray()
            for(i in 0 until minOf(videos.length(),10)){
                val row=videos.optJSONObject(i)?:continue
                val address=SourceAddress.request(row.optString("video_url")).orEmpty()
                if(address.isNotBlank()&&direct(address))trailers.add(SourceLine(row.optString("title").ifBlank{"预告片"},address))
            }
            return item.copy(cover=SourceArtwork.resolve(response.url,image).ifBlank{item.cover},
                description=obj.optString("intro").ifBlank{item.description},
                episodes=trailers.takeIf{it.isNotEmpty()}?.let{listOf(SourceEpisode("预告片",it))}.orEmpty(),
                externalUrl="https://movie.douban.com/subject/$id/",
                metadata=SourceMetadata(year=obj.optString("year"),area=stringList(obj.optJSONArray("countries")),genre=stringList(obj.optJSONArray("genres")),
                    director=jsonPeople(obj.optJSONArray("directors")),actors=jsonPeople(obj.optJSONArray("actors")),score=rating).merge(item.metadata))
        }
        val parts=item.remoteId.split(":",limit=3)
        val type=parts.getOrNull(1)?.toIntOrNull()?.takeIf{it in 1..4}?:1
        val id=parts.getOrNull(2)?.takeIf{it.matches(Regex("[A-Za-z0-9_-]{1,128}"))}?:error("360 影视编号无效")
        val url=Uri.parse("https://api.web.360kan.com/v1/detail").buildUpon().appendQueryParameter("cat",type.toString()).appendQueryParameter("id",id).build().toString()
        val response=fetch(url,access=access,referer="https://www.360kan.com/",timeoutMs=7000)
        val data=JSONObject(response.text).optJSONObject("data")?:JSONObject()
        val episodes=mutableListOf<SourceEpisode>()
        val groups=data.optJSONObject("allepidetail")
        groups?.keys()?.asSequence()?.take(20)?.forEach{platform->
            val rows=groups.optJSONArray(platform)?:return@forEach
            for(i in 0 until minOf(rows.length(),500)){
                val row=rows.optJSONObject(i)?:continue
                val address=SourceAddress.request(row.optString("url")).orEmpty()
                if(address.isBlank())continue
                val title=row.optString("playlink_num").ifBlank{row.optString("title")}.ifBlank{"第 "+(i+1)+" 集"}
                episodes.add(SourceEpisode(title,listOf(SourceLine(platform,address,external=!direct(address)))))
            }
        }
        val first=episodes.firstOrNull()?.lines?.firstOrNull()?.url.orEmpty()
        val cover=data.optString("cdncover").ifBlank{data.optString("cover")}
        return item.copy(title=data.optString("title").ifBlank{item.title},cover=SourceArtwork.resolve(response.url,cover).ifBlank{item.cover},
            description=data.optString("description").ifBlank{item.description},episodes=SourceBrowsePolicy.mergeEpisodeLines(episodes),
            externalUrl=first.ifBlank{item.externalUrl.takeIf{allowed(it)}.orEmpty()},
            metadata=SourceMetadata(year=data.optString("pubdate"),area=stringList(data.opt("area")),genre=stringList(data.opt("moviecategory")),
                director=stringList(data.opt("director")),actors=stringList(data.opt("actor")),score=data.optString("score")).merge(item.metadata))
    }
    private fun jsonPeople(array:JSONArray?):String=if(array==null)"" else (0 until minOf(array.length(),30)).mapNotNull{i->
        val row=array.optJSONObject(i)
        (row?.optString("name")?:array.optString(i)).takeIf{it.isNotBlank()&&it!="null"}
    }.distinct().joinToString("、")

    private fun pending(name:String,id:String,kind:SourceKind,notice:String,state:SourceImportState=SourceImportState.Unsupported,address:String="",origin:String=""):MediaSource=
        MediaSource(id,name,address,kind,listOf(SourceMedia("pending",name,category=if(state==SourceImportState.Failed)"接口不可用"else"待适配",description=notice,kind=kind,episodes=emptyList())),state=state,notice=notice,origin=origin)

    fun prepareNetwork(name:String,url:String,kind:SourceKind?=null,id:String=UUID.randomUUID().toString(),access:SourceAccess=SourceAccess(),context:Context?=null):PreparedSource{
        val address=url.trim()
        val scheme=address.substringBefore(':').lowercase()
        val title=name.ifBlank{runCatching{Uri.parse(address).host}.getOrNull()?:"网络播放源"}
        if(address.startsWith("content://",true)&&context!=null){
            val local=readFile(context,Uri.parse(address),access)
            return preparePayload(SourceLocalPath.titleOf(address,name),"",local,kind,id,"",access,context)
        }
        if(SourceLocalPath.looksLike(address)){
            val roots=listOfNotNull(Environment.getExternalStorageDirectory(),context?.getExternalFilesDir(null),context?.filesDir)
            val local=SourceLocalPath.read(roots,address)
            if(local==null)error("这是本地文件路径，但应用没有权限直接读取。请点击输入框右侧的黄色文件夹按钮，选中这个文件后再导入。")
            val localTitle=SourceLocalPath.titleOf(address,name)
            val format=SourceFormat.byName(address)
            if(format.executable&&format!=SourceFormat.Type.ZIP)return PreparedSource.from(listOf(metadataFile(localTitle,format,id)))
            return preparePayload(localTitle,"",local,kind,id,"",access,context)
        }
        val library=LibraryLink.identify(address,access.protocol)
        if(library!=null)return PreparedSource.from(LibraryCatalog.load(name,address,id,library,access))
        if(scheme in SourceImportRules.librarySchemes||scheme in SourceImportRules.pendingStreamSchemes){
            require(!Uri.parse(address).host.isNullOrBlank()&&Uri.parse(address).userInfo==null){"地址格式错误"}
            val k=if(scheme in SourceImportRules.librarySchemes)SourceKind.Library else SourceKind.Live
            val item=pending(title,id,k,"已识别 ${scheme.uppercase()} 协议，需要专用连接器；尚未连接。",address=address)
            return PreparedSource.from(listOf(item))
        }
        require(playable(address)){"请输入有效的 HTTP、HTTPS 或支持的播放地址"}
        if(access.hasSecrets&&access.origin.startsWith("http://")&&listOf(access.authorization,access.cookie,access.userAgent,access.referer).any{it.isNotBlank()})error("授权请求头只允许 HTTPS 地址")
        val format=SourceFormat.byName(Uri.parse(address).lastPathSegment.orEmpty())
        if(format.executable&&format!=SourceFormat.Type.ZIP)return PreparedSource.from(listOf(metadataFile(title,format,id)))
        if(!allowed(address)||direct(address))return PreparedSource.from(listOf(directSource(name,address,kind?:if(!allowed(address))SourceKind.Live else SourceKind.Video,id)),verified=false)
        val response=fetch(address,access=access)
        if(response.type.contains("text/html",true)||SourceFormat.byContent(response.text)==SourceFormat.Type.WEB)return PreparedSource.from(listOf(webSource(name,response.url,id)))
        if(response.type.startsWith("video/")||response.type.startsWith("audio/")&&!response.type.contains("mpegurl"))
            return PreparedSource.from(listOf(directSource(name,response.url,kind?:SourceKind.Video,id)),verified=false)
        return preparePayload(name,address,response.text,kind,id,response.url,access,context)
    }
    fun prepareFile(context:Context,uri:Uri,name:String,format:SourceFormat.Type,kind:SourceKind?=null,id:String=UUID.randomUUID().toString(),access:SourceAccess=SourceAccess()):PreparedSource{
        if(format.executable&&format!=SourceFormat.Type.ZIP)return PreparedSource.from(listOf(metadataFile(name,format,id)))
        return preparePayload(name,"",readFile(context,uri,access),kind,id,"",access,context)
    }
    private fun preparePayload(name:String,url:String,text:String,kind:SourceKind?,id:String,base:String,access:SourceAccess,context:Context?=null):PreparedSource{
        val root=runCatching{JSONObject(text)}.getOrNull()
        val rows=root?.let{SourceImportRules.inspect(it)}.orEmpty()
        if(root?.has("sites")==true||root?.has("lives")==true){
            require(rows.isNotEmpty()){"配置没有有效的点播站点或直播列表"}
            return PreparedSource(rows){importSources(name,url,text,kind,id,base,access,context)}
        }
        if(root?.has("plugins")==true||SourceFormat.byContent(text).executable){
            val manifest=root?.let{SourcePluginManifest.inspect(it,base)}
            if(root?.optString("schema")=="xiaoli.source-bridge.v1")require(manifest!=null&&manifest.unsupported==0&&manifest.adapters.isNotEmpty()){"兼容映射存在无效接口或站源身份"}
            if(manifest!=null&&manifest.adapters.isNotEmpty()){
                val preview=manifest.adapters.map{a->SourceImportInfo(SourceKind.parse(a.kind)?:classify(a.name,SourceKind.Video),SourceImportState.Unverified)}
                return PreparedSource(preview){importSources(name,url,text,kind,id,base,access,context)}
            }
            return PreparedSource.from(importSources(name,url,text,kind,id,base,access,context))
        }
        if(allowed(url)&&((root?.has("list")==true&&(root.has("pagecount")||root.has("class")||root.optJSONArray("list")?.optJSONObject(0)?.has("vod_id")==true))||
            (text.contains("<rss",true)&&text.contains("<video",true)))){
            val preferred=kind?:classify(name,SourceKind.Film).takeUnless{it==SourceKind.Live}?:SourceKind.Film
            return PreparedSource(listOf(SourceImportInfo(preferred,SourceImportState.Unverified))){listOf(loadCms(name,url,preferred,id,access=access))}
        }
        return PreparedSource.from(importSources(name,url,text,kind,id,base,access,context))
    }
    fun loadSources(name:String,url:String,kind:SourceKind?,id:String=UUID.randomUUID().toString(),access:SourceAccess=SourceAccess(),context:Context?=null):List<MediaSource> =
        prepareNetwork(name,url,kind,id,access,context).complete()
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
                                val field=when(parser.name){"id"->"vod_id";"name"->"vod_name";"type"->"type_name";"pic"->"vod_pic";"des"->"vod_content";"year"->"vod_year";"area"->"vod_area";"actor"->"vod_actor";"director"->"vod_director";"note"->"vod_remarks";"score"->"vod_score";else->null}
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
    private fun loadCms(name:String,url:String,kind:SourceKind,id:String,names:List<String> = emptyList(),access:SourceAccess=SourceAccess()):MediaSource{
        val response=fetch(cmsUrl(url,"list"),access=access)
        val json=cmsJson(response.text)
        require(json.optJSONArray("list")!=null||json.optJSONArray("items")!=null){"接口不是兼容的 CMS 目录"}
        val parsed=hydrate(parse(name,url,json.toString(),kind,id,response.url),access)
        val cats=json.optJSONArray("class")?:JSONArray()
        val categories=(0 until cats.length()).mapNotNull{i->cats.optJSONObject(i)?.let{c->
            val label=c.optString("type_name");val key=c.optString("type_id");if(label.isBlank()||key.isBlank())null else label to key
        }}.toMap()
        return parsed.copy(cms=true,page=json.optInt("page",1).coerceAtLeast(1),pageCount=json.optInt("pagecount",1).coerceAtLeast(1),
            categories=categories,categoryNames=names)
    }
    fun page(source:MediaSource,page:Int,group:String="",query:String="",access:SourceAccess=SourceAccess(),context:Context?=null):MediaSource{
        if(source.runtimeId.isNotBlank())return SourceRuntimeClient.page(requireNotNull(context),source,page,group,query)
        if(source.engine in setOf(SourceEngine.NativeDouban,SourceEngine.Native360,SourceEngine.NativeBili))return nativePage(source,page,group,query,access)
        if(source.engine==SourceEngine.NativeHtml)return source.copy(page=page,pageCount=page,items=if(page==1)source.items else emptyList())
        require(source.cms&&allowed(source.url))
        val category=source.categories[group]
        val response=fetch(cmsUrl(source.url,"list",page,category,query=query),access=access)
        val json=cmsJson(response.text)
        val list=json.optJSONArray("list")?:json.optJSONArray("items")?:JSONArray()
        if(list.length()==0)return source.copy(items=emptyList(),page=page,pageCount=page)
        val parsed=hydrate(parse(source.name,source.url,json.toString(),source.kind,source.id,response.url),access)
        val scoped=if(group.isBlank())parsed.items else parsed.items.map{row->
            val kind=if(source.kind==SourceKind.Film)SourceImportRules.categoryKind(group)else row.kind
            row.copy(category=row.category.ifBlank{group},kind=kind)
        }
        return source.copy(items=scoped,page=json.optInt("page",page).coerceAtLeast(1),pageCount=json.optInt("pagecount",page).coerceAtLeast(page))
    }
    private fun hydrate(source:MediaSource,access:SourceAccess=SourceAccess()):MediaSource{
        val ids=source.items.filter{it.cover.isBlank()&&it.remoteId.isNotBlank()}.map{it.remoteId}.distinct()
        if(ids.isEmpty())return source
        val enriched=ids.chunked(20).flatMap{part->
            runCatching{
                val response=fetch(cmsUrl(source.url,"detail",ids=part.joinToString(",")),access=access)
                parse(source.name,source.url,cmsJson(response.text).toString(),source.kind,source.id,response.url).items
            }.getOrDefault(emptyList())
        }.associateBy{it.remoteId}
        return source.copy(items=source.items.map{old->enriched[old.remoteId]?.let{new->old.copy(cover=new.cover.ifBlank{old.cover},description=new.description.ifBlank{old.description},category=new.category.ifBlank{old.category},episodes=new.episodes.ifEmpty{old.episodes},metadata=new.metadata.merge(old.metadata),kind=if(old.kind==SourceKind.Film&&new.kind in listOf(SourceKind.Drama,SourceKind.Video))new.kind else old.kind)}?:old})
    }
    private fun directSource(name:String,url:String,kind:SourceKind,id:String):MediaSource{
        val title=name.ifBlank{Uri.parse(url).lastPathSegment?:"网络视频"}
        return MediaSource(id,title,url,kind,listOf(SourceMedia("0",title,kind=kind,episodes=listOf(SourceEpisode("播放",listOf(SourceLine("默认线路",SourceAddress.request(url)?:url)))))))
    }
    private fun classify(raw:String,fallback:SourceKind):SourceKind{
        val s=raw.lowercase()
        return when{
            s.contains("短剧")||s.contains("short drama")||s.contains("shortdrama")->SourceKind.Drama
            s.contains("短视频")||s.contains("shortvideo")||s.contains("short video")->SourceKind.Video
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
                val raw=if(comma>0)l.substring(comma+1).trim()else l
                if(!playable(raw)&&!(raw.startsWith("/")||raw.contains(".m3u",true)||raw.contains(".mp4",true)))return@forEach
                val u=resolve(base,raw)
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
        val vodKind=classify(group,SourceKind.Film).takeIf{it in listOf(SourceKind.Drama,SourceKind.Video)}
        val k=if(forced==SourceKind.Film)explicit?.takeIf{it in listOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video)}?:vodKind?:SourceKind.Film else forced?:explicit?:classify(group+" "+title,if(o.has("vod_name"))SourceKind.Film else fallback)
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
                    val lineName=obj?.let{first(it,"name","title")}.orEmpty().ifBlank{"线路 ${n+1}"}
                    if(u.isNotBlank())lines.add(SourceLine(lineName,u,flag=lineName))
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
                    val lineName=lineNames.getOrNull(li)?.ifBlank{"线路 ${li+1}"}?:"线路 ${li+1}"
                    if(u.isNotBlank())grouped.getOrPut(titlePart){mutableListOf()}.add(SourceLine(lineName,u,flag=lineName))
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
        return SourceMedia(remote.ifBlank{i.toString()},title,cover,group,first(o,"description","intro","vod_content","vod_blurb"),k,episodes,remote,channel,metadata=SourceMetadata.parse(o))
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
    fun detail(source:MediaSource,item:SourceMedia,access:SourceAccess=SourceAccess(),context:Context?=null):SourceMedia{
        if(source.runtimeId.isNotBlank())return SourceRuntimeClient.detail(requireNotNull(context),source,item)
        if(source.engine in setOf(SourceEngine.NativeDouban,SourceEngine.Native360,SourceEngine.NativeBili,SourceEngine.NativeHtml))
            return nativeDetail(source,item,access)
        if(item.episodes.isNotEmpty())return item
        if(access.protocol==LibraryProtocol.Xtream.name&&item.remoteId.startsWith("series:")){
            val client=SourceHttp.client(access,followRedirects=false,metadata=true)
            return XtreamCatalog.detail(item,access){url->SourceHttp.metadata(client,okhttp3.Request.Builder().url(url).build())}
        }
        require(item.remoteId.isNotBlank()&&allowed(source.url)){"该接口没有提供可播放地址"}
        val old=Uri.parse(source.url)
        val builder=old.buildUpon().clearQuery()
        old.queryParameterNames.filterNot{it in setOf("ac","ids","pg","wd")}.forEach{k->old.getQueryParameters(k).forEach{builder.appendQueryParameter(k,it)}}
        val url=builder.appendQueryParameter("ac","detail").appendQueryParameter("ids",item.remoteId).build().toString()
        val response=fetch(url,access=access)
        val detail=parse(source.name,source.url,cmsJson(response.text).toString(),item.kind,source.id,response.url).items.first()
        require(detail.episodes.isNotEmpty()){"接口未返回直接可播放的剧集"}
        return detail.copy(id=item.id,remoteId=item.remoteId,cover=detail.cover.ifBlank{item.cover},metadata=detail.metadata.merge(item.metadata))
    }
    /** Loads a lazily registered plugin site or live playlist when the user first opens it. */
    fun reloadPending(source:MediaSource,access:SourceAccess,context:Context):MediaSource{
        if(source.runtimeId.isNotBlank()&&source.runtimeVersion==2)return SourceRuntimeClient.refresh(context,source)
        if(source.kind==SourceKind.Live&&source.engine==SourceEngine.Playlist&&source.url.isNotBlank()){
            val address=source.url
            require(playable(address)){"直播列表地址无效"}
            val imported=if(!allowed(address)||direct(address))directSource(source.name,address,SourceKind.Live,source.id)
                else{
                    val response=fetch(address,access=access)
                    if(response.type.startsWith("video/"))directSource(source.name,response.url,SourceKind.Live,source.id)
                    else parse(source.name,address,response.text,SourceKind.Live,source.id,response.url).copy(url=response.url)
                }
            require(imported.items.isNotEmpty()){"直播列表没有可用频道"}
            return imported.copy(id=source.id,name=source.name,origin=source.origin,stationKey=source.stationKey,
                engine=SourceEngine.Playlist,epg=imported.epg.ifBlank{source.epg},parsers=source.parsers,parseFlags=source.parseFlags,
                state=SourceImportState.Ready,notice="")
        }
        error("此站源不需要加载目录")
    }
    fun save(context:Context,sources:List<MediaSource>){
        val array=JSONArray()
        sources.forEach{s->array.put(JSONObject().put("id",s.id).put("name",s.name).put("url",s.url).put("kind",s.kind?.name?:"").put("epg",s.epg).put("cms",s.cms).put("page",s.page).put("pageCount",s.pageCount).put("categories",JSONObject(s.categories)).put("categoryNames",JSONArray(s.categoryNames)).put("state",s.state.name).put("notice",s.notice).put("origin",s.origin).put("stationKey",s.stationKey).put("engine",s.engine.name).put("runtimeId",s.runtimeId).put("runtimeVersion",s.runtimeVersion).put("runtimeAutoCategory",s.runtimeAutoCategory).put("playUrl",s.playUrl)
            .put("parsers",JSONArray().apply{s.parsers.forEach{put(it.json())}}).put("parseFlags",JSONArray(s.parseFlags)).put("items",JSONArray().apply{
            s.items.forEach{i->put(JSONObject().put("id",i.id).put("title",i.title).put("cover",i.cover).put("category",i.category).put("description",i.description).put("kind",i.kind.name).put("remoteId",i.remoteId).put("channelId",i.channelId).put("externalUrl",i.externalUrl).put("metadata",i.metadata.json()).put("episodes",JSONArray().apply{
                i.episodes.forEach{e->put(JSONObject().put("title",e.title).put("lines",JSONArray().apply{e.lines.forEach{l->put(JSONObject().put("name",l.name).put("url",l.url).put("external",l.external).put("flag",l.flag))}}))}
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
                    SourceEpisode(e.getString("title"),(0 until ls.length()).map{l->val v=ls.getJSONObject(l);SourceLine(v.getString("name"),v.getString("url"),v.optBoolean("external"),v.optString("flag"))})
                },i.optString("remoteId"),i.optString("channelId"),i.optString("externalUrl"),SourceMetadata.parse(i.optJSONObject("metadata")))
            },s.optString("epg"),s.optBoolean("cms"),s.optInt("page",1),s.optInt("pageCount",1),s.optJSONObject("categories")?.let{c->c.keys().asSequence().associateWith{c.optString(it)}}.orEmpty(),s.optJSONArray("categoryNames")?.let{a->(0 until a.length()).map{a.optString(it)}}.orEmpty(),runCatching{SourceImportState.valueOf(s.optString("state"))}.getOrDefault(SourceImportState.Ready),s.optString("notice"),s.optString("origin"),s.optString("stationKey"),SourceEngine.parse(s.optString("engine")),runtimeId=s.optString("runtimeId"),runtimeVersion=s.optInt("runtimeVersion"),playUrl=s.optString("playUrl"),parsers=SourceParseRule.list(s.optJSONArray("parsers")),parseFlags=SourceParserConfig.parseStringArray(s.optJSONArray("parseFlags")),runtimeAutoCategory=s.optString("runtimeAutoCategory").take(256)).let{feed->
                if(feed.runtimeId.isNotBlank()&&feed.runtimeVersion!=2)feed.copy(runtimeId="",runtimeVersion=0,items=emptyList(),cms=false,state=SourceImportState.Unsupported,notice="旧独立引擎记录，请重新识别播放源")else feed
            }
        }
    }.getOrDefault(emptyList())
}
