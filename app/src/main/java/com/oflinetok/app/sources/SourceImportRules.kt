package com.oflinetok.app.sources

import org.json.JSONObject
import java.util.Locale

internal enum class SourceImportState{ Ready, Unverified, Unsupported, Failed }
internal data class SourceImportInfo(val kind:SourceKind,val state:SourceImportState,val count:Int=1)
internal class PreparedSource(val rows:List<SourceImportInfo>,val complete:()->List<MediaSource>){
    companion object{
        fun from(sources:List<MediaSource>,verified:Boolean=true)=PreparedSource(sources.flatMap{s->
            val kinds=s.items.map{it.kind}.distinct().ifEmpty{listOf(s.kind?:SourceKind.Video)}
            kinds.map{SourceImportInfo(it,if(!verified&&s.state==SourceImportState.Ready)SourceImportState.Unverified else s.state)}
        }){sources}
    }
}
internal object SourceImportRules{
    val librarySchemes=setOf("smb","nfs","webdav","webdavs","dlna","upnp","plex","jellyfin","emby")
    val pendingStreamSchemes=setOf("webrtc","rist")
    fun categoryKind(name:String):SourceKind = when{
        name.contains("短剧")||name.contains("shortdrama",true)||name.contains("short drama",true)->SourceKind.Drama
        name.contains("短视频")||name.contains("shortvideo",true)||name.contains("short video",true)->SourceKind.Video
        else->SourceKind.Film
    }
    /**
     * FongMi BaseLoader decides the loader from `api` alone, not from `type`:
     * any api containing `.js` runs on QuickJS, any api starting with `csp_` runs on the JAR loader.
     * `.json` must never be mistaken for `.js`.
     */
    fun isJsApi(raw:String):Boolean{
        val api=raw.trim()
        if(api.isEmpty()||api.startsWith("node:",true))return false
        if(SourceFormat.byName(api)==SourceFormat.Type.JS)return true
        val lower=api.lowercase(Locale.ROOT)
        val index=lower.indexOf(".js")
        if(index<0)return false
        val next=lower.getOrNull(index+3)
        return next==null||next=='?'||next=='#'||next=='/'
    }
    fun siteKind(site:JSONObject):SourceKind{
        val declared=SourceKind.parse(site.optString("kind"))
        if(declared!=null)return declared
        val api=site.optString("api").lowercase()
        if(api in setOf("csp_config","csp_panmarket"))return SourceKind.Plugin
        val categories=site.optJSONArray("categories")?.let{a->(0 until minOf(a.length(),80)).map{a.optString(it)}.filter{it.isNotBlank()}.joinToString(" ")}.orEmpty()
        val text=(site.optString("name")+" "+site.optString("key")+" "+categories).lowercase()
        if(api in setOf("csp_appdrama2","csp_appdrama","csp_djapp"))return SourceKind.Drama
        if(api in setOf("csp_ssspguard","csp_shortvideo"))return SourceKind.Video
        if(api in setOf("csp_allliveguard","csp_alllive","csp_livegzguard","csp_k9580guard","csp_kanqiuguard"))return SourceKind.Live
        if(api in setOf("csp_mydriveguard","csp_woggguard","csp_duopanguard","csp_seedhubguard","csp_pansearch","csp_ypansoguard","csp_bpansoguard","csp_s_zpsguard","csp_kkssguard","csp_uussguard","csp_misou"))return SourceKind.Plugin
        if(api in setOf("csp_musicguard","csp_yuetingguard","csp_kugouguard","csp_panmarket"))return SourceKind.Plugin
        return when{
            text.contains("短剧")||text.contains("微短剧")||text.contains("爽剧")||text.contains("shortdrama")||text.contains("short drama")->SourceKind.Drama
            text.contains("短视频")||text.contains("shortvideo")||text.contains("short video")->SourceKind.Video
            text.contains("直播")||text.contains("iptv")||text.contains("卫视")||text.contains("央视")||text.contains("电视台")->SourceKind.Live
            text.contains("媒体库")||text.contains("jellyfin")||text.contains("webdav")||text.contains("emby")||text.contains("plex")->SourceKind.Library
            else->SourceKind.Film
        }
    }
    fun siteEndpoint(site:JSONObject):String?{
        val api=site.optString("api").trim()
        val type=site.optInt("type",-1)
        fun supported(s:String)=s.isNotBlank()&&!s.startsWith("csp_",true)&&!SourceFormat.byName(s).executable&&
            (s.startsWith("https://",true)||s.startsWith("http://",true)||s.startsWith("/")||s.startsWith("./"))
        if(type in setOf(-1,0,1)&&supported(api))return api
        val ext=site.optJSONObject("ext")
        if(ext!=null&&ext.optString("format").lowercase() in setOf("cms","cms_json","cms_xml","playlist","m3u","media_json","xpath","xpath-xml")){
            return ext.optString("api").ifBlank{ext.optString("url")}.trim().takeIf(::supported)
        }
        // HTTP data-only API may be probed as CMS; executable names and csp identifiers never qualify.
        if(type in setOf(2,3,4)&&supported(api))return api
        return null
    }
    /** Preview CSP/JAR compatibility without loading executable code during import preview. */
    internal fun hasJarRuntime(site:JSONObject,rootSpider:String):Boolean{
        val api=site.optString("api").trim()
        if(!api.matches(Regex("csp_[A-Za-z0-9_\\$]{1,120}")))return false
        val spec=site.optString("jar").trim().ifBlank{rootSpider.trim()}.substringBefore(";md5;").trim()
        if(spec.isBlank())return false
        return spec.startsWith("./")||spec.startsWith("../")||
            SourceAddress.parse(spec)!=null
    }
    /** A `.js` / `.mjs` api is handled by the bundled QuickJS engine (HTTPS validated again at runtime). */
    internal fun hasJsRuntime(site:JSONObject):Boolean=isJsApi(site.optString("api"))
    fun inspect(root:JSONObject):List<SourceImportInfo>{
        val sites=root.optJSONArray("sites")
        val lives=root.optJSONArray("lives")
        val result=mutableListOf<SourceImportInfo>()
        if(sites!=null)for(i in 0 until minOf(sites.length(),100)){
            val site=sites.optJSONObject(i)?:continue
            val engine=SourceEngine.site(site)
            val compatible=hasJarRuntime(site,root.optString("spider"))||hasJsRuntime(site)||
                engine in setOf(SourceEngine.NativeDouban,SourceEngine.Native360,SourceEngine.NativeHtml,SourceEngine.NativeBili)||
                siteEndpoint(site)!=null
            result.add(SourceImportInfo(siteKind(site),if(compatible)SourceImportState.Unverified else SourceImportState.Unsupported))
        }
        if(lives!=null)for(i in 0 until minOf(lives.length(),100)){
            val live=lives.optJSONObject(i)?:continue
            result.add(SourceImportInfo(SourceKind.Live,if(live.optString("url").isBlank())SourceImportState.Failed else SourceImportState.Unverified))
        }
        return result
    }
}
