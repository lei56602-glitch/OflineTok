package com.oflinetok.app.sources

import java.io.File

/**
 * Handles config file paths typed (or pasted) into the import address box, e.g.
 * `Download/hongguo_tvbox_minimal.json` or `/sdcard/Download/config.json`.
 * Real file picking still goes through the system picker; this is only a convenience
 * for devices where the app can already read the file.
 */
internal object SourceLocalPath{
    private val extensions=setOf("json","txt","xml","m3u","m3u8","pls","xspf","js","py","jar","dex","apk","zip","lua","wasm","conf","cfg","ini")

    fun looksLike(raw:String):Boolean{
        val a=raw.trim()
        if(a.isEmpty()||a.length>1024||a.contains("://")||a.any{it=='\n'||it=='\r'})return false
        val lower=a.lowercase()
        if(lower.startsWith("/")||lower.startsWith("./")||lower.startsWith("../")||lower.startsWith("storage/")||lower.startsWith("sdcard/")||lower.startsWith("download/")||lower.startsWith("downloads/"))return true
        val ext=lower.substringAfterLast('.',"")
        return ext in extensions&&(lower.contains('/')||lower.contains('\\'))
    }

    fun titleOf(raw:String,name:String):String=name.ifBlank{
        raw.trim().replace('\\','/').substringAfterLast('/').substringBeforeLast('.').ifBlank{"导入播放源"}
    }

    fun candidates(roots:List<File>,raw:String):List<File>{
        val a=raw.trim().replace('\\','/')
        val paths=linkedSetOf<String>()
        paths.add(a)
        if(!a.startsWith("/")){
            val leaf=a.substringAfterLast('/')
            listOf("/storage/emulated/0/"+a,"/sdcard/"+a,"/storage/emulated/0/Download/"+leaf,"/sdcard/Download/"+leaf).forEach{paths.add(it)}
        }
        roots.forEach{r->paths.add(File(r,a).absolutePath)}
        return paths.map{File(it)}
    }

    fun read(roots:List<File>,raw:String,maxBytes:Int=12*1024*1024):String?{
        for(file in candidates(roots,raw)){
            val text=runCatching{if(file.isFile&&file.canRead()&&file.length() in 1..maxBytes.toLong())file.readText(Charsets.UTF_8)else null}.getOrNull()
            if(text!=null)return text.removePrefix("\uFEFF")
        }
        return null
    }
}
