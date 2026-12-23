package com.oflinetok.app.vault

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants

/** Read-only seekable descriptor for VLC. Plaintext exists only in bounded memory. */
internal fun vaultDescriptor(context:Context,store:VaultStore,key:ByteArray,entry:VaultEntry):ParcelFileDescriptor{
    val reader=store.reader(key,entry)
    val thread=HandlerThread("vault-media-reader").apply{start()}
    try{
        return context.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            object:ProxyFileDescriptorCallback(){
                override fun onGetSize()=entry.size
                override fun onRead(offset:Long,size:Int,data:ByteArray):Int{
                    return try{reader.read(offset,data,0,minOf(size,data.size)).coerceAtLeast(0)}
                    catch(_:Exception){throw ErrnoException("read",OsConstants.EIO)}
                }
                override fun onRelease(){runCatching{reader.close()};thread.quitSafely()}
            },Handler(thread.looper)
        )
    }catch(t:Throwable){runCatching{reader.close()};thread.quitSafely();throw t}
}
