package com.oflinetok.app.sources

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Bounded standard source envelopes. No executable code, password guessing or DRM handling. */
internal object SourcePayload{
    const val MAX_BYTES=12*1024*1024
    fun readBytes(input:InputStream,limit:Int=MAX_BYTES):ByteArray=input.use{src->
        val out=ByteArrayOutputStream()
        val buffer=ByteArray(16384)
        while(true){val count=src.read(buffer);if(count<0)break;require(out.size()+count<=limit){"播放源文件过大"};out.write(buffer,0,count)}
        out.toByteArray()
    }
    private fun prefix(data:ByteArray,vararg values:Int)=data.size>=values.size&&values.indices.all{(data[it].toInt() and 255)==values[it]}
    private fun unpack(data:ByteArray,limit:Int):ByteArray?=when{
        prefix(data,0x1f,0x8b)->readBytes(GZIPInputStream(ByteArrayInputStream(data)),limit)
        prefix(data,0x50,0x4b,0x03,0x04)->ZipInputStream(ByteArrayInputStream(data)).use{zip->
            var selected:ByteArray?=null
            var entries=0;var total=0
            while(true){
                val row=zip.nextEntry?:break
                require(++entries<=64){"压缩包文件过多"}
                if(!row.isDirectory){
                    val out=ByteArrayOutputStream();val buffer=ByteArray(16384)
                    while(true){val count=zip.read(buffer);if(count<0)break;total+=count;require(total<=limit){"解压后的播放源过大"};out.write(buffer,0,count)}
                    val extension=row.name.substringAfterLast('.',"").lowercase()
                    if(extension in setOf("json","txt","m3u","m3u8","xml","pls","xspf","gz")){
                        require(selected==null){"ZIP 包含多个播放源，请选择其中一个文件"}
                        selected=out.toByteArray()
                    }
                }
                zip.closeEntry()
            }
            requireNotNull(selected){"ZIP 中没有可识别的声明式播放源文件"}
        }
        data.size>=2&&(data[0].toInt() and 255)==0x78&&(((data[0].toInt() and 255)*256+(data[1].toInt() and 255))%31==0)->
            runCatching{readBytes(InflaterInputStream(ByteArrayInputStream(data)),limit)}.getOrNull()
        else->null
    }
    private fun text(data:ByteArray):String{
        val (charset,skip)=when{
            prefix(data,0x00,0x00,0xfe,0xff)->"UTF-32BE" to 4
            prefix(data,0xff,0xfe,0x00,0x00)->"UTF-32LE" to 4
            prefix(data,0xef,0xbb,0xbf)->"UTF-8" to 3
            prefix(data,0xff,0xfe)->"UTF-16LE" to 2
            prefix(data,0xfe,0xff)->"UTF-16BE" to 2
            else->"UTF-8" to 0
        }
        fun decode(name:String,offset:Int)=Charset.forName(name).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data,offset,data.size-offset)).toString()
        return runCatching{decode(charset,skip)}.getOrElse{if(skip==0)decode("GB18030",0)else throw it}.trim().removePrefix("\uFEFF")
    }
    private fun plausible(value:String):Boolean{
        val t=value.trimStart()
        return t.startsWith("{")||t.startsWith("[")||t.startsWith("<")||t.startsWith("#EXTM3U",true)||
            t.startsWith("http://",true)||t.startsWith("https://",true)||t.contains(",#genre#",true)||
            t.lineSequence().take(10).any{it.contains(",http://",true)||it.contains(",https://",true)}
    }
    private fun binary(value:String):ByteArray{
        val v=value.trim()
        if(v.startsWith("hex:",true)){
            val hex=v.substringAfter(':').replace(Regex("\\s+"),"")
            require(hex.length%2==0&&hex.matches(Regex("[0-9a-fA-F]+"))){"Hex 参数格式错误"}
            return ByteArray(hex.length/2){hex.substring(it*2,it*2+2).toInt(16).toByte()}
        }
        val raw=v.removePrefix("base64:").replace(Regex("\\s+"),"")
        return runCatching{Base64.getDecoder().decode(raw)}.getOrElse{Base64.getUrlDecoder().decode(raw)}
    }
    private fun decrypt(data:ByteArray,keyText:String,ivText:String,algorithm:String):ByteArray{
        require(keyText.isNotBlank()){"加密接口缺少授权密钥"}
        val key=binary(keyText);val iv=binary(ivText)
        try{
            require(key.size in setOf(16,24,32)){"AES 密钥必须为 16、24 或 32 字节"}
            val normalized=algorithm.uppercase().replace("_","-")
            val gcm=normalized in setOf("AES-GCM","AES-128-GCM","AES-192-GCM","AES-256-GCM")
            require(gcm||normalized in setOf("AES-CBC","AES-128-CBC","AES-192-CBC","AES-256-CBC")){"不支持的加密协议"}
            if(normalized.contains("128"))require(key.size==16){"密钥长度与算法不一致"}
            if(normalized.contains("192"))require(key.size==24){"密钥长度与算法不一致"}
            if(normalized.contains("256"))require(key.size==32){"密钥长度与算法不一致"}
            require(if(gcm)iv.size==12 else iv.size==16){"IV/Nonce 长度不正确"}
            val cipher=Cipher.getInstance(if(gcm)"AES/GCM/NoPadding"else"AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),if(gcm)GCMParameterSpec(128,iv)else IvParameterSpec(iv))
            return runCatching{cipher.doFinal(data)}.getOrElse{error("密钥、IV 或加密数据不正确")}
        }finally{key.fill(0);iv.fill(0)}
    }
    fun decode(bytes:ByteArray,limit:Int=MAX_BYTES,key:String="",algorithm:String="",iv:String=""):String{
        require(bytes.size<=limit){"播放源文件过大"}
        var data=bytes
        var explicitDecryption=false
        repeat(5){
            val compressed=unpack(data,limit)
            if(compressed!=null){data=compressed;return@repeat}
            val t=runCatching{text(data)}.getOrNull()
            if(t!=null&&t.startsWith("{")){
                val root=runCatching{JSONObject(t)}.getOrNull()
                val alg=root?.optString("algorithm")?.ifBlank{root?.optString("alg").orEmpty()}.orEmpty()
                val ciphertext=root?.optString("ciphertext").orEmpty()
                if(alg.isNotBlank()&&ciphertext.isNotBlank()){
                    require(!explicitDecryption){"不支持多层加密"}
                    val vector=root?.optString("iv")?.ifBlank{root?.optString("nonce").orEmpty()}.orEmpty().ifBlank{iv}
                    data=decrypt(binary(ciphertext),key,vector,alg);explicitDecryption=true;return@repeat
                }
            }
            if(t!=null&&plausible(t))return t
            if(!explicitDecryption&&algorithm.isNotBlank()&&iv.isNotBlank()){
                val payload=t?.let{runCatching{binary(it)}.getOrNull()}?:data
                data=decrypt(payload,key,iv,algorithm);explicitDecryption=true;return@repeat
            }
            if(t!=null){
                val encoded=t.trim()
                val candidate=when{
                    encoded.startsWith("%7B",true)||encoded.startsWith("%5B",true)||encoded.startsWith("%23",true)->runCatching{URLDecoder.decode(encoded,"UTF-8").toByteArray(Charsets.UTF_8)}.getOrNull()
                    encoded.startsWith("hex:",true)||encoded.startsWith("base64:",true)->runCatching{binary(encoded)}.getOrNull()
                    encoded.length>=12&&encoded.length<=limit&&encoded.replace(Regex("\\s+"),"").matches(Regex("[A-Za-z0-9+/_=-]+"))->runCatching{binary(encoded)}.getOrNull()
                    else->null
                }
                if(candidate!=null&&candidate.size<=limit&&(runCatching{text(candidate)}.getOrNull()?.let(::plausible)==true||
                        prefix(candidate,0x1f,0x8b)||prefix(candidate,0x50,0x4b,0x03,0x04)||prefix(candidate,0x78))){
                    data=candidate;return@repeat
                }
                return t
            }
            error("未知编码或加密格式，请提供正确的授权参数")
        }
        error("播放源编码或压缩层数过多")
    }
}
