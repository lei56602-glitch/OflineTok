package com.oflinetok.app.sources

import android.content.Context
import android.net.Uri
import android.os.Bundle
import java.nio.charset.Charset
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.json.JSONArray
import org.json.JSONObject

/** Private same-app data protocol; executable plugins run only in the :catalog process. */
internal object SourceRuntimeClient {
    private val uri=Uri.parse("content://com.oflinetok.app.engine.catalog")
    // ContentResolver.call is blocking and has no timeout. Run it on a daemon worker so a
    // wedged plugin or a dead engine process can never freeze the import screen forever.
    private val rpcExecutor=Executors.newCachedThreadPool{r->Thread(r,"oflinetok-rpc").apply{isDaemon=true}}
    private fun invoke(context:Context,method:String,extras:Bundle):Pair<String,JSONObject>{
        val future=rpcExecutor.submit(Callable{context.contentResolver.call(uri,method,null,extras)})
        val answer=try{future.get(35,TimeUnit.SECONDS)}
        catch(e:TimeoutException){future.cancel(true);error("内置引擎响应超时（35 秒）")}
        catch(e:InterruptedException){future.cancel(true);Thread.currentThread().interrupt();error("内置引擎请求已取消")}
        catch(e:ExecutionException){
            val cause=e.cause
            when(cause){
                is SecurityException->error("内置引擎访问被拒绝")
                is IllegalArgumentException->error("内置引擎暂不可用")
                else->error("内置引擎调用失败："+(cause?.message?.take(120)?.ifBlank{"插件进程可能异常退出"}?:"插件进程可能异常退出"))
            }
        }?:error("内置引擎暂未启动")
        answer.getString("error")?.let{error(it)}
        val id=answer.getString("id")?:error("引擎未返回站源标识")
        val raw=answer.getString("json")?:error("引擎没有返回目录数据")
        require(raw.length<=240000){"引擎返回数据过大"}
        return id to JSONObject(raw)
    }
    fun register(context:Context,old:MediaSource,endpoint:String,extend:String):MediaSource{
        val api=SourceAddress.request(endpoint)?.takeIf{it.startsWith("https://")}?:error("Type 4 数据接口需要 HTTPS")
        require(extend.length<=16000){"Type 4 站源参数过大"}
        val (id,_)=invoke(context,"registerOnly",Bundle().apply{
            putString("origin",old.origin.ifBlank{api});putString("key",old.stationKey);putString("name",old.name.take(256))
            putString("endpoint",api);putString("extend",extend)
        })
        return old.copy(runtimeId=id,runtimeVersion=2,engine=SourceEngine.Runtime,url="",cms=true,state=SourceImportState.Ready,notice="")
    }
    /** Simple native QuickJS station; full FongMi module APIs are not silently emulated. */
    fun registerJs(context:Context,old:MediaSource,api:String,extend:String):MediaSource{
        val script=SourceAddress.parse(api)?.toString()
            ?.takeIf{it.startsWith("https://",true)&&SourceFormat.byName(it)==SourceFormat.Type.JS}
            ?:error("JavaScript 站源需要 HTTPS 的 .js/.mjs 文件")
        require(extend.length<=16000){"JS 站源初始化参数过大"}
        val (id,_)=invoke(context,"registerOnly",Bundle().apply{
            putString("kind","js")
            putString("origin",old.origin.ifBlank{script})
            putString("key",old.stationKey)
            putString("name",old.name.take(256))
            putString("api",script)
            putString("extend",extend)
        })
        return old.copy(runtimeId=id,runtimeVersion=2,engine=SourceEngine.JavaScript,url=script,
            cms=true,state=SourceImportState.Ready,notice="")
    }
    /** FongMi Python 运行时站源（./py/xxx.py）：解释器在外部 Python 模块 APK 里，宿主只转发调用。 */
    fun registerPy(context:Context,old:MediaSource,api:String,extend:String):MediaSource{
        val script=SourceAddress.parse(api)?.toString()
            ?.takeIf{it.startsWith("https://",true)&&it.substringBefore('?').endsWith(".py",true)}
            ?:error("Python 站源需要 HTTPS 的 .py 文件")
        require(extend.length<=16000){"Python 站源初始化参数过大"}
        val (id,_)=invoke(context,"registerOnly",Bundle().apply{
            putString("kind","py")
            putString("origin",old.origin.ifBlank{script})
            putString("key",old.stationKey)
            putString("name",old.name.take(256))
            putString("api",script)
            putString("extend",extend)
        })
        return old.copy(runtimeId=id,runtimeVersion=2,engine=SourceEngine.Python,url=script,
            cms=true,state=SourceImportState.Ready,notice="")
    }
    /**
     * FongMi Node.js 运行时站源（api 以 node: 开头）。脚本由外部 Node.js 模块执行，
     * 宿主只登记 api 并把站点调用转发给 :catalog 进程里的 NodeCatalog。
     */
    fun registerNode(context:Context,old:MediaSource,api:String):MediaSource{
        val value=api.trim()
        require(value.startsWith("node:",true)&&value.length in 6..8192&&value.none{it.isWhitespace()||it.code<32}){"Node.js 站源地址无效"}
        val script=SourceAddress.parse(value.substring(5))?.toString().orEmpty()
        val (id,_)=invoke(context,"registerOnly",Bundle().apply{
            putString("kind","node")
            putString("origin",old.origin.ifBlank{script.ifBlank{value}})
            putString("key",old.stationKey)
            putString("name",old.name.take(256))
            putString("api",value)
        })
        return old.copy(runtimeId=id,runtimeVersion=2,engine=SourceEngine.Node,url=script,
            cms=true,state=SourceImportState.Ready,notice="")
    }
    /** Registers a TVBox spider JAR site (type 3 / csp_*): "url;md5;hash". */
    fun registerJar(context:Context,old:MediaSource,jar:String,api:String,extend:String):MediaSource{
        val parts=jar.trim().split(";md5;",limit=2)
        val url=SourceAddress.parse(parts.getOrNull(0).orEmpty())?.toString()?:error("spider 插件地址无效")
        // FongMi accepts an inline MD5 or an HTTPS address containing that MD5.
        // Do not silently discard a malformed checksum: doing so bypasses plugin verification.
        val rawMd5=parts.getOrNull(1)?.trim().orEmpty()
        val md5=when{
            rawMd5.isBlank()->""
            rawMd5.matches(Regex("[a-fA-F0-9]{32}"))->rawMd5.lowercase()
            rawMd5.startsWith("https://",true)->SourceAddress.request(rawMd5)
                ?:error("插件 MD5 校验地址无效")
            else->error("插件 MD5 必须是 32 位校验码或 HTTPS 校验地址")
        }
        val spec=if(md5.isEmpty())url else "$url;md5;$md5"
        require(extend.length<=65536){"插件站源初始化参数过大"}
        // Store the raw ext now; FongMi Site.fetchExt() downloads rule URLs only when the
        // site is first opened, so importing dozens of sites never waits on their servers.
        val (id,_)=invoke(context,"registerOnly",Bundle().apply{
            putString("kind","jar");putString("origin",old.origin.ifBlank{"config"});putString("key",old.stationKey);putString("name",old.name.take(256))
            putString("jar",spec);putString("api",api);putString("extend",extend)
        })
        return old.copy(runtimeId=id,runtimeVersion=2,engine=SourceEngine.Csp,url="",cms=true,state=SourceImportState.Ready,notice="")
    }
    fun refresh(context:Context,source:MediaSource):MediaSource{
        require(source.runtimeVersion==2&&source.runtimeId.isNotBlank()){"请重新识别该源的原始配置"}
        val result=page(context,source,1,"","")
        require(result.items.isNotEmpty()||result.categories.isNotEmpty()){"内置引擎未返回影视目录"}
        return result
    }
    fun remove(context:Context,id:String){
        if(id.isNotBlank())runCatching{context.contentResolver.call(uri,"remove",null,Bundle().apply{putString("id",id)})}
    }
    fun page(context:Context,source:MediaSource,page:Int,group:String,query:String):MediaSource{
        val (_,json)=invoke(context,"catalog",Bundle().apply{
            putString("id",source.runtimeId);putInt("page",page);putString("category",SourceRuntimeCodec.categoryForRequest(source,page,group,query));putString("query",query)
        })
        return SourceRuntimeCodec.catalog(source,json,page,group)
    }
    fun detail(context:Context,source:MediaSource,item:SourceMedia):SourceMedia{
        val (_,json)=invoke(context,"detail",Bundle().apply{putString("id",source.runtimeId);putString("remoteId",item.remoteId)})
        return SourceRuntimeCodec.detail(item,source.runtimeId,json,if((source.engine==SourceEngine.JavaScript||source.engine==SourceEngine.Node))source.url else source.origin.ifBlank{source.url})
    }
    fun play(context:Context,line:String):String{
        val (id,flag,remote)=SourceRuntimeCodec.decode(line)
        val (_,json)=invoke(context,"play",Bundle().apply{putString("id",id);putString("flag",flag);putString("remoteId",remote)})
        return SourceRuntimeCodec.playUrl(json)
    }
    /** TVBoxOSC-style playerContent: returns the full JSON (parse/jx/url/header) for the parse chain. */
    fun playerContent(context:Context,line:String,vipFlags:List<String> = emptyList()):JSONObject{
        val (id,flag,remote)=SourceRuntimeCodec.decode(line)
        // CatVod playerContent(flag,id,vipFlags): keep the site's VIP parse flags.
        // Bound the IPC payload and don't pass arbitrary unbounded configuration data.
        val sanitized=vipFlags.map(String::trim)
            .filter{it.isNotBlank()&&it.length<=128}
            .distinct().take(80)
        val (_,json)=invoke(context,"player",Bundle().apply{
            putString("id",id);putString("flag",flag);putString("remoteId",remote)
            putStringArrayList("vipFlags",ArrayList(sanitized))
        })
        return json
    }
}

internal object SourceRuntimeCodec{
    const val PREFIX="runtime-item:"
    private val idPattern=Regex("[a-f0-9-]{36}")
    private fun field(o:JSONObject,vararg keys:String)=keys.firstNotNullOfOrNull{k->o.optString(k).trim().takeIf{it.isNotBlank()&&it!="null"}}.orEmpty()
    /** FongMi-compatible poster lookup: relative and nested artwork from a trusted source origin. */
    private fun cover(o:JSONObject,base:String):String=SourceArtwork.jsonCover(base,o).let{SourceAddress.request(it).orEmpty()}
    private fun array(json:JSONObject,key:String)=json.optJSONArray(key)?:JSONArray()
    /** CatVod usually returns list[], but some older spiders return one list{} or vod{}. */
    private fun rows(json:JSONObject):List<JSONObject>{
        val data=json.optJSONObject("data")
        val value=json.opt("list")?:data?.opt("list")
        return when(value){
            is JSONArray->(0 until minOf(value.length(),500)).mapNotNull{value.optJSONObject(it)}
            is JSONObject->listOf(value)
            else->listOfNotNull(json.optJSONObject("vod"),data?.optJSONObject("vod"),
                json.takeIf{it.has("vod_id")||it.has("vod_name")},
                data?.takeIf{it.has("vod_id")||it.has("vod_name")}).take(1)
        }
    }
    /** User selection wins; automatic fallback applies only to unfiltered later pages. */
    fun categoryForRequest(source:MediaSource,page:Int,group:String,query:String):String{
        if(group.isNotBlank())return source.categories[group].orEmpty()
        if(page<=1||query.isNotBlank())return ""
        return source.runtimeAutoCategory.takeIf{it.isNotBlank()&&it in source.categories.values}.orEmpty()
    }
    fun catalog(source:MediaSource,json:JSONObject,page:Int,group:String):MediaSource{
        require(idPattern.matches(source.runtimeId)){"无效引擎站源"}
        val classes=array(json,"class")
        val cats=(0 until minOf(classes.length(),500)).mapNotNull{i->classes.optJSONObject(i)?.let{c->
            val name=field(c,"type_name");val key=field(c,"type_id")
            if(name.isBlank()||key.isBlank())null else name to key
        }}.toMap().ifEmpty{source.categories}
        val base=source.kind?.takeIf{it in setOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video)}?:SourceKind.Film
        val items=rows(json).mapNotNull{o->
            val id=field(o,"vod_id","id");val title=field(o,"vod_name","title")
            if(id.isBlank()||id.length>4096||title.isBlank())null else {
                val category=field(o,"type_name","vod_class").ifBlank{group}
                val kind=if(base==SourceKind.Film)SourceImportRules.categoryKind(category)else base
                SourceMedia(id,title,cover(o,if((source.engine==SourceEngine.JavaScript||source.engine==SourceEngine.Node))source.url else source.origin.ifBlank{source.url}),category,field(o,"vod_content","vod_blurb","description"),kind,emptyList(),remoteId=id,metadata=SourceMetadata.parse(o))
            }
        }.distinctBy{it.id}
        val fallback=json.optString("_xiaoliFallbackCategory")
            .takeIf{it.isNotBlank()&&it.length<=256&&it in cats.values}.orEmpty()
        val remembered=if(page==1&&group.isBlank())fallback else source.runtimeAutoCategory
        return source.copy(kind=base,items=items,categories=cats,categoryNames=cats.keys.toList(),cms=true,runtimeAutoCategory=remembered,
            page=json.optInt("page",page).coerceAtLeast(1),pageCount=json.optInt("pagecount",page).coerceAtLeast(page))
    }
    fun encode(id:String,flag:String,remote:String):String{
        require(idPattern.matches(id)&&flag.length<=256&&remote.isNotBlank()&&remote.length<=8192)
        return PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(JSONArray().put(id).put(flag).put(remote).toString().toByteArray(Charset.forName("UTF-8")))
    }
    fun decode(line:String):Triple<String,String,String>{
        require(line.startsWith(PREFIX)&&line.length<=32000)
        val a=JSONArray(String(Base64.getUrlDecoder().decode(line.removePrefix(PREFIX)),Charset.forName("UTF-8")))
        require(a.length()==3)
        val id=a.getString(0);val flag=a.getString(1);val remote=a.getString(2)
        require(idPattern.matches(id)&&flag.length<=256&&remote.isNotBlank()&&remote.length<=8192)
        return Triple(id,flag,remote)
    }
    fun detail(item:SourceMedia,runtimeId:String,json:JSONObject,origin:String=""):SourceMedia{
        val matches=rows(json)
        // Some FongMi/TVBox spiders return a single detail object without vod_id,
        // or normalize the detail identifier differently from the catalog entry.
        // Only accept this fallback when the response contains exactly one item.
        val row=matches.firstOrNull{field(it,"vod_id","id")==item.remoteId}
            ?:matches.singleOrNull()
            ?:error("引擎没有返回匹配的影视详情")
        val flags=field(row,"vod_play_from").split("$$$")
        val streams=field(row,"vod_play_url").split("$$$")
        val episodes=linkedMapOf<String,MutableList<SourceLine>>()
        streams.take(30).forEachIndexed{i,stream->
            val flag=flags.getOrNull(i).orEmpty()
            stream.split('#').take(1000).forEachIndexed{j,entry->
                val title=entry.substringBefore('$',"").ifBlank{"第"+(j+1)+"集"}
                val remote=entry.substringAfter('$',entry).trim()
                if(remote.isNotBlank())runCatching{encode(runtimeId,flag,remote)}.getOrNull()?.let{url->
                    val lines=episodes.getOrPut(title){mutableListOf()}
                    lines.add(SourceLine(flag.ifBlank{"默认线路"},url,flag=flag))
                }
            }
        }
        require(episodes.isNotEmpty()){"引擎没有返回剧集或线路"}
        return item.copy(title=field(row,"vod_name","title").ifBlank{item.title},cover=cover(row,origin).ifBlank{item.cover},
            description=field(row,"vod_content","vod_blurb","description").ifBlank{item.description},
            metadata=SourceMetadata.parse(row).merge(item.metadata),episodes=episodes.map{(title,lines)->SourceEpisode(title,lines.distinctBy{it.url})})
    }
    fun playUrl(json:JSONObject):String{
        require(json.optInt("parse",-1)==0&&json.optInt("jx",0)==0&&!json.has("header")&&!json.has("headers")){"该引擎线路需要额外解析或授权"}
        return SourceAddress.request(json.optString("url"))?.takeIf{it.startsWith("https://")}?:error("引擎未返回 HTTPS 直接媒体地址")
    }
}
