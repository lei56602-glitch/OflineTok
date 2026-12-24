package com.oflinetok.app.sources

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.IOException
import java.net.URI
import java.util.ArrayDeque
import java.util.Properties

/** SMB2/3 read-only access: credentials aren't embedded in the saved URL. */
internal object SmbConnector{
    fun context(access:SourceAccess):CIFSContext{
        val config=Properties().apply{
            setProperty("jcifs.smb.client.minVersion","SMB202")
            setProperty("jcifs.smb.client.maxVersion","SMB311")
            setProperty("jcifs.smb.client.dfs.disabled","true")
            setProperty("jcifs.smb.client.connTimeout","7000")
            setProperty("jcifs.smb.client.responseTimeout","10000")
            setProperty("jcifs.smb.client.soTimeout","12000")
        }
        val base=BaseContext(PropertyConfiguration(config))
        val username=access.username
        val domain=if(username.contains('\\'))username.substringBefore('\\')else ""
        val user=username.substringAfter('\\')
        return if(user.isBlank())base.withAnonymousCredentials()else base.withCredentials(NtlmPasswordAuthenticator(domain,user,access.password))
    }
    fun allowed(root:String,child:String):Boolean=runCatching{
        val a=URI(root);val b=URI(child)
        val prefix=a.path.orEmpty().trimEnd('/')+"/"
        a.scheme=="smb"&&b.scheme=="smb"&&a.host.equals(b.host,true)&&a.port==b.port&&b.userInfo==null&&
            (b.path.orEmpty().startsWith(prefix)||b.path.orEmpty().trimEnd('/')==a.path.orEmpty().trimEnd('/'))&&!b.path.orEmpty().split('/').any{it==".."||it=="."}
    }.getOrDefault(false)
    fun list(root:String,access:SourceAccess):List<SourceMedia>{
        require(allowed(root,root)){"SMB 地址不正确"}
        val ctx=context(access)
        try{
            val result=linkedMapOf<String,SourceMedia>()
            val queue=ArrayDeque<Pair<String,Int>>()
            if(LibraryCatalog.isVideo(root)){
                SmbFile(root,ctx).use{file->
                    require(file.exists()&&file.isFile){"SMB 视频文件不存在"}
                    return listOf(LibraryCatalog.media(root,file.name,root))
                }
            }
            queue.add(root.trimEnd('/')+"/" to 0)
            val visited=mutableSetOf<String>()
            while(queue.isNotEmpty()&&visited.size<32&&result.size<1500){
                val (path,depth)=queue.removeFirst();if(!visited.add(path))continue
                val children=try{SmbFile(path,ctx).use{it.listFiles()}}catch(e:Exception){if(depth==0)throw e else continue}
                try{
                    for(child in children){
                        val url=child.path.replace(" ","%20")
                        if(!allowed(root,url))continue
                        if(child.isDirectory){if(depth<3&&queue.size<32)queue.add(url.trimEnd('/')+"/" to depth+1)}
                        else if(LibraryCatalog.isVideo(url)&&result.size<1500)result[url]=LibraryCatalog.media(url,child.name.trimEnd('/'),url,category=URI(path).path.orEmpty().trimEnd('/').substringAfterLast('/'))
                    }
                }finally{children.forEach{runCatching{it.close()}}}
            }
            return result.values.toList()
        }finally{runCatching{ctx.close()}}
    }
}
@UnstableApi
internal class SmbMediaDataSource(private val access:SourceAccess):BaseDataSource(true){
    private var file:SmbFile?=null
    private var random:SmbRandomAccessFile?=null
    private var context:CIFSContext?=null
    private var uri:Uri?=null
    private var opened=false
    private var remaining=0L
    override fun open(dataSpec:DataSpec):Long{
        val raw=dataSpec.uri.toString()
        if(!SmbConnector.allowed(access.endpoint,raw))throw IOException("SMB 地址超出已授权目录")
        transferInitializing(dataSpec)
        try{
            context=SmbConnector.context(access)
            file=SmbFile(raw,requireNotNull(context))
            random=SmbRandomAccessFile(requireNotNull(file),"r")
            val length=requireNotNull(random).length()
            if(dataSpec.position>length)throw IOException("SMB 读取位置超出文件")
            requireNotNull(random).seek(dataSpec.position)
            remaining=if(dataSpec.length==C.LENGTH_UNSET.toLong())length-dataSpec.position else minOf(dataSpec.length,length-dataSpec.position)
            uri=dataSpec.uri;opened=true;transferStarted(dataSpec)
            return remaining
        }catch(e:Exception){close();throw IOException("SMB 文件读取失败",e)}
    }
    override fun read(buffer:ByteArray,offset:Int,length:Int):Int{
        if(length==0)return 0
        if(remaining<=0)return C.RESULT_END_OF_INPUT
        val size=requireNotNull(random).read(buffer,offset,minOf(length.toLong(),remaining).toInt())
        if(size<0)return C.RESULT_END_OF_INPUT
        remaining-=size;bytesTransferred(size);return size
    }
    override fun getUri():Uri?=uri
    override fun close(){
        runCatching{random?.close()};random=null
        runCatching{file?.close()};file=null
        runCatching{context?.close()};context=null
        uri=null
        if(opened){opened=false;transferEnded()}
    }
}
