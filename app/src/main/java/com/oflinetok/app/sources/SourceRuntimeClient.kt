package com.oflinetok.app.sources

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Signature-protected companion protocol. Only approved station identity / episode IDs are sent. */
internal object SourceRuntimeClient {
    private val uri=Uri.parse("content://com.oflinetok.runtime.catalog")
    private fun invoke(context:Context,method:String,extras:Bundle):Pair<String,JSONObject>{
        val answer=try{context.contentResolver.call(uri,method,null,extras)}
        catch(e:SecurityException){error("独立引擎签名不匹配，请安装同一次构建的两个 APK")}
        catch(e:IllegalArgumentException){error("未安装独立运行引擎")}
        ?:error("独立运行引擎未启动")
        answer.getString("error")?.let{error(it)}
        val id=answer.getString("id")?:error("引擎未返回站源标识")
        val raw=answer.getString("json")?:error("引擎没有返回目录数据")
        require(raw.length<=240000){"引擎返回数据过大"}
        return id to JSONObject(raw)
    }
    fun openSettings(context:Context,source:MediaSource?=null){
        val intent=context.packageManager.getLaunchIntentForPackage("com.oflinetok.runtime")
            ?:error("请先安装本次构建中的独立运行引擎 APK")
        if(source!=null){
            val origin=source.origin.ifBlank{source.url}.trim()
            val parsed=SourceAddress.parse(origin)?:error("站源缺少配置地址")
            require(parsed.query==null&&parsed.fragment==null){"请勿将带授权参数的地址交给独立引擎"}
            intent.putExtra("origin",origin).putExtra("key",source.stationKey).putExtra("name",source.name)
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun connect(context:Context,old:MediaSource):MediaSource{
        val origin=old.origin.ifBlank{old.url}.trim()
        val parsed=SourceAddress.parse(origin)?:error("当前站源缺少可匹配的配置地址")
        require(parsed.query==null&&parsed.fragment==null){"含授权参数的地址不能自动传给独立引擎"}
        val (id,json)=invoke(context,"connect",Bundle().apply{
            putString("origin",origin);putString("key",old.stationKey);putString("name",old.name)
        })
        val result=SourceRuntimeCodec.catalog(old.copy(runtimeId=id,engine=SourceEngine.Runtime,origin=origin,url="",cms=true,state=SourceImportState.Ready,notice=""),json,1,"")
        require(result.items.isNotEmpty()){"引擎已连接，但没有返回可用影视目录"}
        return result
    }
    fun page(context:Context,source:MediaSource,page:Int,group:String,query:String):MediaSource{
        val (_,json)=invoke(context,"catalog",Bundle().apply{
            putString("id",source.runtimeId);putInt("page",page);putString("category",source.categories[group].orEmpty());putString("query",query)
        })
        return SourceRuntimeCodec.catalog(source,json,page,group)
    }
    fun detail(context:Context,source:MediaSource,item:SourceMedia):SourceMedia{
        val (_,json)=invoke(context,"detail",Bundle().apply{putString("id",source.runtimeId);putString("remoteId",item.remoteId)})
        return SourceRuntimeCodec.detail(item,source.runtimeId,json)
    }
    fun play(context:Context,line:String):String{
        val (id,flag,remote)=SourceRuntimeCodec.decode(line)
        val (_,json)=invoke(context,"play",Bundle().apply{putString("id",id);putString("flag",flag);putString("remoteId",remote)})
        return SourceRuntimeCodec.playUrl(json)
    }
}

internal object SourceRuntimeCodec{
    const val PREFIX="runtime-item:"
    private val idPattern=Regex("[a-f0-9-]{36}")
    private fun field(o:JSONObject,vararg keys:String)=keys.firstNotNullOfOrNull{k->o.optString(k).trim().takeIf{it.isNotBlank()&&it!="null"}}.orEmpty()
    private fun cover(o:JSONObject):String=SourceAddress.request(field(o,"vod_pic","cover","pic")).orEmpty()
    private fun array(json:JSONObject,key:String)=json.optJSONArray(key)?:JSONArray()
    private fun rows(json:JSONObject)=array(json,"list").let{a->(0 until minOf(a.length(),500)).mapNotNull{a.optJSONObject(it)}}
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
                SourceMedia(id,title,cover(o),category,field(o,"vod_content","vod_blurb","description"),kind,emptyList(),remoteId=id,metadata=SourceMetadata.parse(o))
            }
        }.distinctBy{it.id}
        return source.copy(kind=base,items=items,categories=cats,categoryNames=cats.keys.toList(),cms=true,
            page=json.optInt("page",page).coerceAtLeast(1),pageCount=json.optInt("pagecount",page).coerceAtLeast(page))
    }
    fun encode(id:String,flag:String,remote:String):String{
        require(idPattern.matches(id)&&flag.length<=256&&remote.isNotBlank()&&remote.length<=8192)
        return PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(JSONArray().put(id).put(flag).put(remote).toString().toByteArray(Charsets.UTF_8))
    }
    fun decode(line:String):Triple<String,String,String>{
        require(line.startsWith(PREFIX)&&line.length<=32000)
        val a=JSONArray(String(Base64.getUrlDecoder().decode(line.removePrefix(PREFIX)),Charsets.UTF_8))
        require(a.length()==3)
        val id=a.getString(0);val flag=a.getString(1);val remote=a.getString(2)
        require(idPattern.matches(id)&&flag.length<=256&&remote.isNotBlank()&&remote.length<=8192)
        return Triple(id,flag,remote)
    }
    fun detail(item:SourceMedia,runtimeId:String,json:JSONObject):SourceMedia{
        val row=rows(json).firstOrNull{field(it,"vod_id","id")==item.remoteId}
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
                    lines.add(SourceLine(flag.ifBlank{"默认线路"},url))
                }
            }
        }
        require(episodes.isNotEmpty()){"引擎没有返回剧集或线路"}
        return item.copy(title=field(row,"vod_name","title").ifBlank{item.title},cover=cover(row).ifBlank{item.cover},
            description=field(row,"vod_content","vod_blurb","description").ifBlank{item.description},
            metadata=SourceMetadata.parse(row).merge(item.metadata),episodes=episodes.map{(title,lines)->SourceEpisode(title,lines.distinctBy{it.url})})
    }
    fun playUrl(json:JSONObject):String{
        require(json.optInt("parse",-1)==0&&json.optInt("jx",0)==0&&!json.has("header")&&!json.has("headers")){"该引擎线路需要额外解析或授权"}
        return SourceAddress.request(json.optString("url"))?.takeIf{it.startsWith("https://")}?:error("引擎未返回 HTTPS 直接媒体地址")
    }
}
