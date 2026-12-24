package com.oflinetok.app.vault

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.os.Environment
import android.media.MediaScannerConnection
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import org.json.JSONObject
import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal data class VaultEntry(val id:String,val name:String,val mime:String,val size:Long,val sha:String,val added:Long) {
    val photo get()=mime.startsWith("image/")
}
internal data class VaultListing(val entries:List<VaultEntry>,val damaged:Int)
internal class VaultStore(context:Context) {
    private val app=context.applicationContext
    private val dir=File(app.noBackupFilesDir,"private_media_v1").apply{mkdirs()}
    private val config=File(dir,"key.v1")
    private val keyFile=AtomicFile(config)
    private val recoveryFile=AtomicFile(File(dir,"recovery.v1"))
    private val recoveryPrefs=app.getSharedPreferences("vault_recovery_limits",Context.MODE_PRIVATE)
    private val recoveryAlias="xiaoli_vault_recovery_v1"
    private val random=SecureRandom()
    val configured get()=config.isFile||File(dir,"key.v1.bak").isFile
    private fun bytes(n:Int)=ByteArray(n).also(random::nextBytes)
    private fun derive(password:CharArray,salt:ByteArray):ByteArray {
        val spec=PBEKeySpec(password,salt,310000,256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
    private fun seal(key:ByteArray,data:ByteArray,aad:String):ByteArray {
        val nonce=bytes(12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return nonce+cipher.doFinal(data)
    }
    internal fun unseal(key:ByteArray,data:ByteArray,aad:String):ByteArray {
        require(data.size>=28)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,data,0,12))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(data,12,data.size-12)
    }
    private fun atomicWrite(target:AtomicFile,data:ByteArray){
        val out=target.startWrite()
        try{out.write(data);target.finishWrite(out)}
        catch(t:Throwable){target.failWrite(out);throw t}
    }
    private fun writePassword(password:CharArray,master:ByteArray){
        require(password.size>=6&&master.size==32)
        val salt=bytes(16);val derived=derive(password,salt)
        try{atomicWrite(keyFile,salt+seal(derived,master,"vault-master-v1"))}
        finally{derived.fill(0)}
    }
    @Synchronized fun create(password:CharArray):ByteArray {
        require(!configured && password.size>=6)
        val key=bytes(32)
        try{writePassword(password,key);return key}
        catch(t:Throwable){key.fill(0);throw t}
    }
    @Synchronized fun unlock(password:CharArray):ByteArray {
        val raw=keyFile.readFully();require(raw.size==76)
        val derived=derive(password,raw.copyOfRange(0,16))
        return try{unseal(derived,raw.copyOfRange(16,raw.size),"vault-master-v1").also{require(it.size==32)}}finally{derived.fill(0)}
    }
    private fun verifyPassword(master:ByteArray,password:CharArray){
        val verified=unlock(password)
        try{require(MessageDigest.isEqual(verified,master)){"密码错误"}}
        finally{verified.fill(0)}
    }
    @Synchronized fun changePassword(master:ByteArray,old:CharArray,next:CharArray){
        verifyPassword(master,old)
        writePassword(next,master)
    }

    private fun recoveryQuestions(record:JSONObject):List<String>{
        val a=record.getJSONArray("questions")
        require(RecoveryPolicy.supports(a.length()))
        return List(a.length()){a.getString(it)}.also{require(RecoveryPolicy.validQuestions(it))}
    }
    private fun readRecovery():JSONObject{
        val raw=recoveryFile.readFully()
        require(raw.size in 1..16384)
        return JSONObject(raw.toString(Charsets.UTF_8))
    }
    @Synchronized fun recoveryQuestions():List<String> = runCatching{recoveryQuestions(readRecovery())}.getOrDefault(emptyList())
    private fun recoveryDeviceKey(create:Boolean):SecretKey{
        val keys=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (keys.getKey(recoveryAlias,null) as? SecretKey)?.let{return it}
        require(create){"本机密保密钥不可用"}
        val spec=KeyGenParameterSpec.Builder(recoveryAlias,KeyProperties.PURPOSE_SIGN)
            .setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256,"AndroidKeyStore").apply{init(spec)}.generateKey()
    }
    private fun recoveryDerived(answers:List<String>,salt:ByteArray,create:Boolean):ByteArray{
        require(salt.size==16&&RecoveryPolicy.validAnswers(answers))
        val clean=answers.map{it.trim()}
        val input=clean.joinToString(""){it.length.toString()+":"+it}.toCharArray()
        val derived=try{derive(input,salt)}finally{input.fill('\u0000')}
        return try{Mac.getInstance("HmacSHA256").run{init(recoveryDeviceKey(create));doFinal(derived)}}
        finally{derived.fill(0)}
    }
    @Synchronized fun setRecovery(master:ByteArray,password:CharArray,questions:List<String>,answers:List<String>){
        verifyPassword(master,password)
        saveRecovery(master,questions,answers)
    }
    /** The first-time setup is entered only after successful password creation.
     * Never replaces an existing recovery record without verifying the current password.
     */
    @Synchronized fun setInitialRecovery(master:ByteArray,questions:List<String>,answers:List<String>){
        require(configured&&master.size==32&&!recoveryFile.baseFile.exists()&&!File(dir,"recovery.v1.bak").exists())
        saveRecovery(master,questions,answers)
    }
    private fun saveRecovery(master:ByteArray,questions:List<String>,answers:List<String>){
        val q=questions.map{it.trim()}
        require(q.size==1&&RecoveryPolicy.validQuestions(q)&&answers.size==q.size&&RecoveryPolicy.validAnswers(answers))
        val qs=JSONArray(q)
        val salt=bytes(16);val derived=recoveryDerived(answers,salt,true)
        try{
            val wrapped=seal(derived,master,"vault-recovery-v1:"+qs.toString())
            val record=JSONObject().put("questions",qs)
                .put("salt",Base64.encodeToString(salt,Base64.NO_WRAP))
                .put("wrapped",Base64.encodeToString(wrapped,Base64.NO_WRAP))
            atomicWrite(recoveryFile,record.toString().toByteArray(Charsets.UTF_8))
            recoveryPrefs.edit().clear().commit()
        }finally{derived.fill(0)}
    }
    @Synchronized fun resetPassword(answers:List<String>,next:CharArray){
        require(configured&&next.size>=6)
        val now=System.currentTimeMillis()
        require(now>=recoveryPrefs.getLong("retryAfter",0L)){"请稍后重试"}
        val record=readRecovery()
        val count=(recoveryPrefs.getInt("failures",0)+1).coerceAtMost(10)
        val delayMs=(1000L shl count).coerceAtMost(300000L)
        check(recoveryPrefs.edit().putInt("failures",count).putLong("retryAfter",now+delayMs).commit())
        val questions=recoveryQuestions(record)
        require(answers.size==questions.size&&RecoveryPolicy.validAnswers(answers))
        val qs=JSONArray(questions)
        val salt=Base64.decode(record.getString("salt"),Base64.NO_WRAP)
        val wrapped=Base64.decode(record.getString("wrapped"),Base64.NO_WRAP)
        val derived=recoveryDerived(answers,salt,false)
        val master=try{unseal(derived,wrapped,"vault-recovery-v1:"+qs.toString())}finally{derived.fill(0)}
        try{
            writePassword(next,master)
            recoveryPrefs.edit().clear().commit()
        }finally{master.fill(0)}
    }
    private fun data(id:String)=File(dir,"$id.data")
    private fun meta(id:String)=File(dir,"$id.meta")
    private fun thumb(id:String)=File(dir,"$id.thumb")
    private fun shaHex(b:ByteArray)=b.joinToString(""){"%02x".format(it.toInt() and 255)}
    fun list(key:ByteArray):VaultListing {
        var damaged=0
        val entries=dir.listFiles().orEmpty().filter{it.extension=="meta"}.mapNotNull{f->
            val id=f.nameWithoutExtension
            runCatching{
                val o=JSONObject(unseal(key,f.readBytes(),"meta:$id").toString(Charsets.UTF_8))
                VaultEntry(id,o.getString("name"),o.getString("mime"),o.getLong("size"),o.getString("sha"),o.getLong("added"))
                    .also{require(data(id).length()==cipherLength(it.size))}
            }.getOrElse{damaged++;null}
        }.sortedByDescending{it.added}
        return VaultListing(entries,damaged)
    }
    private fun cipherLength(size:Long)=size+((size+CHUNK-1)/CHUNK)*28
    private fun input(uri:Uri):InputStream=if(uri.scheme=="file") FileInputStream(requireNotNull(uri.path))
        else requireNotNull(app.contentResolver.openInputStream(uri))
    fun importMedia(key:ByteArray,uri:Uri,name:String,mime:String,onProgress:(Long)->Unit = {}):VaultEntry {
        require(mime.startsWith("image/")||mime.startsWith("video/"))
        val id=UUID.randomUUID().toString()
        val temp=File(dir,"$id.tmp");val mt=File(dir,"$id.meta.tmp")
        val digest=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(CHUNK)
        var total=0L;var index=0L
        try{
            input(uri).buffered(1024*1024).use{source->
                FileOutputStream(temp).use{out->
                    while(true){
                        var n=0
                        while(n<buffer.size){
                            val got=source.read(buffer,n,buffer.size-n)
                            if(got<0)break
                            if(got==0){val b=source.read();if(b<0)break;buffer[n++]=b.toByte()}else n+=got
                        }
                        if(n==0)break
                        digest.update(buffer,0,n)
                        val plain=buffer.copyOf(n)
                        try{out.write(seal(key,plain,"data:$id:$index"))}finally{plain.fill(0)}
                        index++;total+=n;onProgress(total)
                    }
                    out.fd.sync()
                }
            }
            require(total>0)
            val hash=shaHex(digest.digest())
            val entry=VaultEntry(id,name,mime,total,hash,System.currentTimeMillis())
            // Verify every encrypted chunk and compare full-source digest before publishing.
            val checked=MessageDigest.getInstance("SHA-256")
            VaultReader(this,key,entry,temp).use{reader->
                var pos=0L
                while(pos<total){val n=reader.read(pos,buffer,0,minOf(buffer.size.toLong(),total-pos).toInt());check(n>0);checked.update(buffer,0,n);pos+=n}
            }
            check(hash==shaHex(checked.digest()))
            val json=JSONObject().put("name",name).put("mime",mime).put("size",total).put("sha",hash).put("added",entry.added)
            FileOutputStream(mt).use{it.write(seal(key,json.toString().toByteArray(),"meta:$id"));it.fd.sync()}
            check(temp.renameTo(data(id)))
            check(mt.renameTo(meta(id)))
            return entry
        }catch(e:Throwable){temp.delete();mt.delete();if(!meta(id).exists())data(id).delete();throw e}finally{buffer.fill(0)}
    }
    fun reader(key:ByteArray,e:VaultEntry)=VaultReader(this,key,e,data(e.id))
    fun stream(key:ByteArray,e:VaultEntry):InputStream {
        val reader=reader(key,e)
        return object:InputStream(){
            private var pos=0L
            override fun read():Int{val b=ByteArray(1);return if(read(b,0,1)<0)-1 else b[0].toInt() and 255}
            override fun read(b:ByteArray,off:Int,len:Int):Int{if(len==0)return 0;val n=reader.read(pos,b,off,len);if(n>0)pos+=n;return n}
            override fun close(){reader.close()}
        }
    }
    fun restore(key:ByteArray,e:VaultEntry) {
        val resolver=app.contentResolver
        fun copyTo(out:OutputStream){
            val digest=MessageDigest.getInstance("SHA-256")
            val b=ByteArray(CHUNK)
            try{stream(key,e).use{src->while(true){val n=src.read(b);if(n<0)break;digest.update(b,0,n);out.write(b,0,n)}};check(shaHex(digest.digest())==e.sha)}finally{b.fill(0)}
        }
        fun verify(open:()->InputStream){
            val digest=MessageDigest.getInstance("SHA-256")
            val buffer=ByteArray(1024*1024)
            var total=0L
            try{open().use{src->while(true){val n=src.read(buffer);if(n<0)break;digest.update(buffer,0,n);total+=n}}
                check(total==e.size&&shaHex(digest.digest())==e.sha){"恢复文件校验失败"}
            }finally{buffer.fill(0)}
        }
        val name=e.name.substringAfterLast('/').substringAfterLast('\\').ifBlank{"恢复文件"}
        if(Build.VERSION.SDK_INT>=29){
            val collection=if(e.photo)MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val uri=checkNotNull(resolver.insert(collection,ContentValues().apply{
                put(MediaStore.MediaColumns.DISPLAY_NAME,name)
                put(MediaStore.MediaColumns.MIME_TYPE,e.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH,if(e.photo)"Pictures/小李视频恢复" else "Movies/小李视频恢复")
                put(MediaStore.MediaColumns.IS_PENDING,1)
            }))
            try{
                checkNotNull(resolver.openFileDescriptor(uri,"w")).use{fd->
                    val out=FileOutputStream(fd.fileDescriptor)
                    copyTo(out);out.flush();fd.fileDescriptor.sync()
                }
                verify{checkNotNull(resolver.openInputStream(uri))}
                check(resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)>0)
            }catch(t:Throwable){resolver.delete(uri,null,null);throw t}
        }else{
            val folder=File(Environment.getExternalStoragePublicDirectory(if(e.photo)Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES),"小李视频恢复")
            folder.mkdirs();val f=File(folder,UUID.randomUUID().toString().take(8)+"_"+name)
            try{FileOutputStream(f).use{out->copyTo(out);out.fd.sync()};verify{FileInputStream(f)};MediaScannerConnection.scanFile(app,arrayOf(f.path),arrayOf(e.mime),null)}
            catch(t:Throwable){f.delete();throw t}
        }
    }
    fun readThumbnail(key:ByteArray,e:VaultEntry):ByteArray?=runCatching{unseal(key,thumb(e.id).readBytes(),"thumb:"+e.id)}.getOrNull()
    fun writeThumbnail(key:ByteArray,e:VaultEntry,bytes:ByteArray){
        val temp=File(dir,e.id+".thumb.tmp")
        try{FileOutputStream(temp).use{it.write(seal(key,bytes,"thumb:"+e.id));it.fd.sync()};check(temp.renameTo(thumb(e.id)))}finally{temp.delete()}
    }
    fun rename(key:ByteArray,e:VaultEntry,name:String){
        require(name.isNotBlank()&&name.length<=200&&name.none{it=='/'||it=='\\'||it.code<32})
        val temp=File(dir,e.id+".rename.tmp")
        val json=JSONObject().put("name",name).put("mime",e.mime).put("size",e.size).put("sha",e.sha).put("added",e.added)
        try{FileOutputStream(temp).use{it.write(seal(key,json.toString().toByteArray(),"meta:"+e.id));it.fd.sync()};check(temp.renameTo(meta(e.id)))}finally{temp.delete()}
    }
    fun delete(e:VaultEntry){check(data(e.id).delete());check(meta(e.id).delete());thumb(e.id).delete()}
    fun moveOut(key:ByteArray,e:VaultEntry){restore(key,e);delete(e)}
    companion object{const val CHUNK=256*1024}
}
internal class VaultReader(private val store:VaultStore,private val key:ByteArray,private val entry:VaultEntry,file:File):Closeable {
    private val handle=RandomAccessFile(file,"r")
    private var cachedIndex=-1L
    private var cached=ByteArray(0)
    @Synchronized fun read(position:Long,out:ByteArray,offset:Int,length:Int):Int {
        if(position>=entry.size)return -1
        val chunk=VaultStore.CHUNK.toLong();var pos=position;var off=offset
        var remaining=minOf(length.toLong(),entry.size-pos).toInt();val count=remaining
        while(remaining>0){
            val idx=pos/chunk
            if(idx!=cachedIndex){
                cached.fill(0)
                val expected=minOf(chunk,entry.size-idx*chunk).toInt()
                val ciphertext=ByteArray(expected+28)
                handle.seek(idx*(chunk+28));handle.readFully(ciphertext)
                cached=store.unseal(key,ciphertext,"data:${entry.id}:$idx")
                check(cached.size==expected);cachedIndex=idx
            }
            val inside=(pos%chunk).toInt();val n=minOf(remaining,cached.size-inside)
            cached.copyInto(out,off,inside,inside+n);pos+=n;off+=n;remaining-=n
        }
        return count
    }
    override fun close(){cached.fill(0);handle.close()}
}
