package com.oflinetok.app.sources

import org.json.JSONObject
import java.util.Locale

/** Classification is not permission to execute code. Executable ecosystems use a separately
 * trusted, explicitly configured data provider; the media application never loads their binary. */
internal enum class SourceEngine(val label:String,val needsProvider:Boolean=false){
    Unknown("自动识别"),CmsXml("CMS / XML"),CmsJson("CMS / JSON"),Playlist("直播列表"),MediaJson("媒体目录"),
    XPath("声明式 XPath"),Library("网络媒体库"),Web("外部网页"),Direct("直接媒体"),
    Csp("TVBox / CatVod CSP",true),RulePlugin("XBPQ / XYQ 规则插件",true),
    JavaScript("JavaScript / DRPY",true),Python("Python",true),Node("Node.js",true),Lua("Lua",true),Wasm("WebAssembly",true),
    AndroidPlugin("Android / 原生插件",true),OtherPlugin("其他插件",true),Bridge("授权兼容引擎"),Runtime("内置 Type 4 引擎"),
    NativeDouban("豆瓣影视目录"),Native360("360影视目录"),NativeHtml("网页影视目录"),NativeBili("哔哩影视目录");

    companion object{
        fun parse(s:String)=entries.firstOrNull{it.name==s}?:Unknown
        fun file(format:SourceFormat.Type):SourceEngine=when(format){
            SourceFormat.Type.JAR->Csp
            SourceFormat.Type.JS->JavaScript
            SourceFormat.Type.PY->Python
            SourceFormat.Type.LUA->Lua
            SourceFormat.Type.WASM->Wasm
            SourceFormat.Type.DEX,SourceFormat.Type.APK,SourceFormat.Type.SO->AndroidPlugin
            SourceFormat.Type.ZIP,SourceFormat.Type.KODI->OtherPlugin
            SourceFormat.Type.M3U,SourceFormat.Type.TXT,SourceFormat.Type.PLS,SourceFormat.Type.XSPF->Playlist
            SourceFormat.Type.XML->CmsXml
            SourceFormat.Type.JSON->MediaJson
            SourceFormat.Type.WEB->Web
            else->Unknown
        }
        fun site(site:JSONObject):SourceEngine{
            val api=site.optString("api").trim()
            // FongMi BaseLoader.isJs(): decided by the api alone (xxx.js, xxx.js?ver=1), not by type.
            // Mark it explicitly instead of mistaking the script URL for a CMS API.
            if(SourceImportRules.isJsApi(api))return JavaScript
            // FongMi 的 node: 脚本走外部 Node.js 运行时模块，不能按 .js 后缀误判成 QuickJS。
            if(api.startsWith("node:",true))return Node
            val ext=site.optJSONObject("ext")
            val declared=ext?.optString("format").orEmpty().lowercase(Locale.ROOT)
            when(api.lowercase(Locale.ROOT)){
                "csp_douban","csp_douban2"->return NativeDouban
                "csp_ygp"->return NativeDouban
                "csp_sp360","csp_gz360"->return Native360
                "csp_bili","csp_biliguard"->return NativeBili
            }
            val externalBase=site.optString("ext").takeIf{it.startsWith("https://",true)||it.startsWith("http://",true)}
                ?:ext?.let{value->listOf("siteUrl","site_url","url","api").firstNotNullOfOrNull{k->value.optString(k).takeIf{it.startsWith("https://",true)||it.startsWith("http://",true)}}}
            if(api.startsWith("csp_",true)&&externalBase!=null)return NativeHtml
            return when{
                declared in setOf("xpath","xpath-xml")&&SourceImportRules.siteEndpoint(site)!=null->XPath
                declared in setOf("playlist","m3u")&&SourceImportRules.siteEndpoint(site)!=null->Playlist
                declared=="media_json"&&SourceImportRules.siteEndpoint(site)!=null->MediaJson
                declared=="cms_xml"&&SourceImportRules.siteEndpoint(site)!=null->CmsXml
                declared in setOf("cms","cms_json")&&SourceImportRules.siteEndpoint(site)!=null->CmsJson
                api.startsWith("csp_",true)&&api.lowercase(Locale.ROOT).let{it.contains("xbpq")||it.contains("xyq")||it.contains("xpath")}->RulePlugin
                api.startsWith("csp_",true)->Csp
                SourceFormat.byName(api).executable->file(SourceFormat.byName(api))
                SourceImportRules.siteEndpoint(site)!=null&&site.optInt("type",-1)==0->CmsXml
                SourceImportRules.siteEndpoint(site)!=null->CmsJson
                site.optInt("type",-1)==3->OtherPlugin
                else->Unknown
            }
        }
    }
}

/** A bridge is an explicitly imported data mapping, never a request to load a plugin file.
 * Only the origin and non-secret station identity are matched. No ext, spider, cookies,
 * tokens or executable contents are forwarded to a newly configured provider. */
internal data class SourceBridgeTarget(val origin:String,val key:String,val name:String){
    companion object{
        fun from(origin:String,key:String,name:String):SourceBridgeTarget?=runCatching{
            val raw=origin.trim()
            require(SourceAddress.parse(raw)!=null)
            require(raw.length<=2048&&key.length<=256&&name.length<=256&&(key.isNotBlank()||name.isNotBlank()))
            SourceBridgeTarget(raw,key.trim(),name.trim())
        }.getOrNull()
    }
}
internal data class SourceBridgeResult(val sources:List<MediaSource>,val connected:List<MediaSource>)
internal object SourceBridgeMerge{
    fun connect(existing:List<MediaSource>,resolved:List<MediaSource>,hidden:Set<String>,privateCinema:Boolean):SourceBridgeResult{
        require(resolved.isNotEmpty()&&resolved.all{it.bridgeTarget!=null}){"兼容引擎映射格式错误"}
        val eligible=existing.filter{SourceVisibility.belongs(it.id,hidden,privateCinema)&&it.state!=SourceImportState.Ready}
        val replaced=linkedMapOf<String,MediaSource>()
        for(feed in resolved){
            val bind=requireNotNull(feed.bridgeTarget)
            val group=eligible.filter{SourceAddress.sameEndpoint(it.origin,bind.origin)}
            // On legacy installations the station key was never persisted. An exact unique
            // name within the same original configuration is the only safe fallback.
            val exact=if(bind.key.isNotBlank())group.filter{it.stationKey==bind.key}else emptyList()
            val candidates=if(exact.isNotEmpty())exact else group.filter{it.stationKey.isBlank()&&bind.name.isNotBlank()&&it.name==bind.name}
            require(candidates.size==1){"无法唯一匹配当前影院的站源，请核对映射名称与原始配置"}
            val old=candidates.single()
            require(old.id !in replaced){"兼容映射包含重复站源"}
            require(feed.state==SourceImportState.Ready&&feed.items.any{SourceBrowsePolicy.itemAvailable(it)}&&
                feed.items.any{it.kind==old.kind||old.kind==SourceKind.Plugin||it.kind in setOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video)&&old.kind in setOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video)}){"兼容接口未返回匹配的可用媒体目录"}
            require(feed.url.startsWith("https://",true)){"兼容引擎必须使用 HTTPS"}
            replaced[old.id]=feed.copy(id=old.id,name=old.name,origin=old.origin,stationKey=old.stationKey.ifBlank{bind.key},
                engine=SourceEngine.Bridge,bridgeTarget=null)
        }
        return SourceBridgeResult(existing.map{replaced[it.id]?:it},replaced.values.toList())
    }
}
