package com.oflinetok.app.sources

import java.util.Locale
import org.json.JSONObject

/** Detect formats independently of the presentation type. Metadata-only for executable formats. */
internal object SourceFormat {
    enum class Type(val label:String,val executable:Boolean=false){
        JS("JavaScript",true),JAR("Java JAR",true),PY("Python",true),LUA("Lua",true),
        WASM("WebAssembly",true),DEX("Android DEX",true),APK("Android APK",true),SO("原生 SO",true),
        ZIP("ZIP 插件包",true),KODI("Kodi 插件描述",true),
        JSON("JSON"),XML("XML"),M3U("M3U/M3U8"),TXT("TXT"),PLS("PLS"),XSPF("XSPF"),WEB("网页"),UNKNOWN("未知格式")
    }
    fun byName(name:String):Type{
        val suffix=name.substringBefore('?').substringBefore('#').substringAfterLast('.',"").lowercase(Locale.ROOT)
        return when(suffix){
            "js","mjs","cjs"->Type.JS;"jar"->Type.JAR;"py","pyw"->Type.PY;"lua"->Type.LUA
            "wasm"->Type.WASM;"dex"->Type.DEX;"apk"->Type.APK;"so"->Type.SO;"zip"->Type.ZIP
            "json"->Type.JSON;"xml"->Type.XML;"m3u","m3u8"->Type.M3U;"txt"->Type.TXT
            "pls"->Type.PLS;"xspf"->Type.XSPF;"html","htm"->Type.WEB;else->Type.UNKNOWN
        }
    }
    fun byContent(text:String):Type{
        val t=text.trimStart().removePrefix("\uFEFF").trimStart()
        return when{
            t.startsWith("<!doctype html",true)||t.startsWith("<html",true)->Type.WEB
            t.startsWith("#EXTM3U",true)->Type.M3U
            t.startsWith("[playlist]",true)->Type.PLS
            t.startsWith("{")||t.startsWith("[")->Type.JSON
            t.startsWith("<")&&t.contains("<addon",true)->Type.KODI
            t.startsWith("<")&&t.contains("<trackList",true)->Type.XSPF
            t.startsWith("<")->Type.XML
            t.startsWith("function ")||t.startsWith("const ")||t.startsWith("export ")||t.startsWith("module.exports")->Type.JS
            t.startsWith("#!/usr/bin/env python")||t.startsWith("def ")->Type.PY
            t.startsWith("local function ")||t.startsWith("--")&&t.contains("function ")->Type.LUA
            else->Type.UNKNOWN
        }
    }
    fun pluginEntries(root:JSONObject):List<Pair<String,Type>>{
        val rows=root.optJSONArray("plugins")?:root.optJSONArray("sites")?:return emptyList()
        return (0 until rows.length().coerceAtMost(100)).mapNotNull{i->
            val item=rows.optJSONObject(i)?:return@mapNotNull null
            val address=item.optString("url").ifBlank{item.optString("api")}
            val explicit=byName(address)
            val type=when{
                explicit.executable->explicit
                item.optString("api").startsWith("csp_")->Type.JAR
                item.optInt("type",-1)==3->Type.JAR
                else->Type.UNKNOWN
            }
            if(type==Type.UNKNOWN)null else item.optString("name").ifBlank{item.optString("id").ifBlank{"插件 "+(i+1)}} to type
        }
    }
}
