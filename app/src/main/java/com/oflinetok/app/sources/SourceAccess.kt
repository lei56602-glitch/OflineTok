package com.oflinetok.app.sources

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.net.IDN
import java.net.URL
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Secrets never enter MediaSource JSON, logs, or requests to other origins. */
internal data class SourceAccess(val origin:String="",val authorization:String="",val cookie:String="",val userAgent:String="",val referer:String="",val key:String="",val algorithm:String="",val iv:String="",val protocol:String="",val endpoint:String="",val token:String="",val username:String="",val password:String="",val allowLanHttp:Boolean=false){
    override fun toString()="SourceAccess(authorization=<redacted>)"
    val hasSecrets get()=listOf(authorization,cookie,userAgent,referer,key,algorithm,iv,token,username,password).any{it.isNotBlank()}
    val hasConfiguration get()=hasSecrets||protocol.isNotBlank()
    fun configured(raw:String,selected:String=protocol):SourceAccess{
        val link=LibraryLink.identify(raw,selected)
        return copy(origin=originOf(link?.endpoint?:raw),protocol=link?.protocol?.name.orEmpty(),endpoint=link?.endpoint.orEmpty())
    }
    fun matches(url:String)=origin.isNotBlank()&&origin==originOf(url)&&(origin.startsWith("https://")||allowLanHttp&&isLanHttp(url))
    fun headers(url:String):Map<String,String>{
        if(!matches(url))return emptyMap()
        val auth=if(protocol==LibraryProtocol.WebDav.name&&username.isNotBlank()&&authorization.isBlank())okhttp3.Credentials.basic(username,password)else authorization
        val extra=when(protocol){
            LibraryProtocol.Jellyfin.name,LibraryProtocol.Emby.name->listOf("X-Emby-Token" to token)
            LibraryProtocol.Plex.name->listOf("X-Plex-Token" to token,"X-Plex-Client-Identifier" to "xiaoli-video")
            else->emptyList()
        }
        return (listOf("Authorization" to auth,"Cookie" to cookie,"User-Agent" to userAgent,"Referer" to referer)+extra)
            .filter{(_,v)->v.isNotBlank()&&!v.contains('\n')&&!v.contains('\r')}.toMap()
    }
    fun forUrl(url:String)=if(origin.isNotBlank()&&origin==originOf(url))this else SourceAccess()
    fun encode()=JSONObject().put("origin",origin).put("authorization",authorization).put("cookie",cookie).put("userAgent",userAgent).put("referer",referer).put("key",key).put("algorithm",algorithm).put("iv",iv).put("protocol",protocol).put("endpoint",endpoint).put("token",token).put("username",username).put("password",password).put("allowLanHttp",allowLanHttp).toString()
    companion object{
        fun isLanHttp(raw:String):Boolean=runCatching{
            val parsed=URL(raw);if(parsed.protocol!="http"||parsed.userInfo!=null)return false
            val ip=parsed.host.split(".").map{it.toIntOrNull()?:return false}
            ip.size==4&&ip.all{it in 0..255}&&(ip[0]==10||ip[0]==192&&ip[1]==168||ip[0]==172&&ip[1] in 16..31)
        }.getOrDefault(false)
        fun originOf(url:String):String=runCatching{
            val parsed=URL(url);val protocol=parsed.protocol.lowercase()
            require(protocol in setOf("http","https")&&parsed.userInfo==null)
            val host=IDN.toASCII(parsed.host).lowercase()
            require(host.isNotBlank())
            "$protocol://$host:${if(parsed.port>=0)parsed.port else parsed.defaultPort}"
        }.getOrDefault("")
        fun decode(raw:String):SourceAccess=JSONObject(raw).let{j->SourceAccess(j.optString("origin"),j.optString("authorization"),j.optString("cookie"),j.optString("userAgent"),j.optString("referer"),j.optString("key"),j.optString("algorithm"),j.optString("iv"),j.optString("protocol"),j.optString("endpoint"),j.optString("token"),j.optString("username"),j.optString("password"),j.optBoolean("allowLanHttp"))}
    }
}

/** Device-bound encrypted preferences; source deletion removes the saved authorization. */
internal class SourceAccessStore(context:Context){
    private val prefs=context.getSharedPreferences("source_access_v1",Context.MODE_PRIVATE)
    private val alias="xiaoli_source_access_v1"
    private fun secret(create:Boolean):SecretKey{
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        require(create){"授权密钥不可用"}
        val spec=KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(spec)}.generateKey()
    }
    fun get(id:String):SourceAccess=runCatching{
        val blob=Base64.getDecoder().decode(prefs.getString(id,null)?:return SourceAccess())
        require(blob.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,secret(false),GCMParameterSpec(128,blob,0,12));cipher.updateAAD(id.toByteArray())
        val plain=cipher.doFinal(blob,12,blob.size-12)
        try{SourceAccess.decode(plain.toString(Charsets.UTF_8))}finally{plain.fill(0)}
    }.getOrDefault(SourceAccess())
    fun save(id:String,access:SourceAccess){
        if(!access.hasConfiguration){remove(id);return}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,secret(true));cipher.updateAAD(id.toByteArray())
        val plain=access.encode().toByteArray(Charsets.UTF_8)
        try{prefs.edit().putString(id,Base64.getEncoder().encodeToString(cipher.iv+cipher.doFinal(plain))).apply()}finally{plain.fill(0)}
    }
    fun remove(id:String){prefs.edit().remove(id).apply()}
}
