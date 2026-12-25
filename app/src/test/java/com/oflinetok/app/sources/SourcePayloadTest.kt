package com.oflinetok.app.sources

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourcePayloadTest{
    private val payload="""{"items":[{"title":"示例","url":"https://example.com/a.mp4"}]}"""
    private val raw=payload.toByteArray()
    private fun output(block:(ByteArrayOutputStream)->Unit)=ByteArrayOutputStream().also(block).toByteArray()
    @Test fun encodingsAndCompression(){
        assertEquals(payload,SourcePayload.decode(raw))
        assertEquals(payload,SourcePayload.decode(payload.toByteArray(Charsets.UTF_16)))
        assertEquals(payload,SourcePayload.decode(payload.toByteArray(java.nio.charset.Charset.forName("GB18030"))))
        assertEquals(payload,SourcePayload.decode(Base64.getEncoder().encode(raw)))
        assertEquals(payload,SourcePayload.decode(java.net.URLEncoder.encode(payload,"UTF-8").toByteArray()))
        assertEquals(payload,SourcePayload.decode(output{GZIPOutputStream(it).use{out->out.write(raw)}}))
        assertEquals(payload,SourcePayload.decode(output{DeflaterOutputStream(it).use{out->out.write(raw)}}))
        assertEquals(payload,SourcePayload.decode(output{ZipOutputStream(it).use{zip->zip.putNextEntry(ZipEntry("source.json"));zip.write(raw);zip.closeEntry()}}))
    }
    @Test fun authorizedEncryption(){
        val key=ByteArray(16){it.toByte()}
        for(mode in listOf("AES-GCM","AES-CBC")){
            val iv=ByteArray(if(mode=="AES-GCM")12 else 16){(it+1).toByte()}
            val cipher=Cipher.getInstance(if(mode=="AES-GCM")"AES/GCM/NoPadding"else"AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),if(mode=="AES-GCM")GCMParameterSpec(128,iv)else IvParameterSpec(iv))
            val enc=Base64.getEncoder()
            val envelope=JSONObject().put("algorithm",mode).put("iv",enc.encodeToString(iv)).put("ciphertext",enc.encodeToString(cipher.doFinal(raw))).toString().toByteArray()
            assertEquals(payload,SourcePayload.decode(envelope,key=enc.encodeToString(key)))
            assertTrue(runCatching{SourcePayload.decode(envelope)}.isFailure)
            assertTrue(runCatching{SourcePayload.decode(envelope,key=enc.encodeToString(ByteArray(16)))}.isFailure)
        }
    }
    @Test fun rejectsOversizedDecompression(){
        val zipped=output{GZIPOutputStream(it).use{out->out.write(ByteArray(4096){65})}}
        assertTrue(runCatching{SourcePayload.decode(zipped,limit=1024)}.isFailure)
    }
    @Test fun extractsJsoncFromMarkedJpegWithoutTreatingPlainImageAsConfig(){
        val json="""{"sites":[],// site comment
          "lives":[]}"""
        val encoded=Base64.getEncoder().encodeToString(json.toByteArray())
        val wrapped=byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),0xd9.toByte())+"source**$encoded".toByteArray()
        assertEquals(json.substringBefore("// site comment" ).trimEnd()+"\n          \"lives\":[]}",SourcePayload.decode(wrapped))
        assertTrue(runCatching{SourcePayload.decode(byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),0xd9.toByte()))}.isFailure)
    }
}
