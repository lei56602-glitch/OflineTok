package com.oflinetok.app.vault

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-bound wrapping, never saves the password or an unwrapped vault key. */
internal class VaultBiometrics(private val context:Context){
    private val file=File(context.noBackupFilesDir,"private_media_v1/bio.v1")
    private val alias="xiaoli_vault_bio_v1"
    private fun keys()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    val enrolled get()=file.isFile
    fun available():Boolean{
        if(Build.VERSION.SDK_INT<28)return false
        if(Build.VERSION.SDK_INT>=30){
            val manager=context.getSystemService(BiometricManager::class.java)
            return manager?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)==BiometricManager.BIOMETRIC_SUCCESS
        }
        @Suppress("DEPRECATION")
        val manager=context.getSystemService(android.hardware.fingerprint.FingerprintManager::class.java)
        @Suppress("DEPRECATION")
        return manager?.isHardwareDetected==true&&manager.hasEnrolledFingerprints()
    }
    fun disable(){
        file.delete()
        runCatching{keys().deleteEntry(alias)}
    }
    private fun newKey():SecretKey{
        val store=keys()
        if(store.containsAlias(alias))store.deleteEntry(alias)
        val builder=KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if(Build.VERSION.SDK_INT>=30)builder.setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG)
        else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(builder.build())}.generateKey()
    }
    fun authenticate(activity:Activity,signal:CancellationSignal,master:ByteArray?,onUnlocked:(ByteArray)->Unit,onComplete:(Boolean,String)->Unit,onUsePassword:(()->Unit)?=null,onCanceled:(()->Unit)?=null){
        if(Build.VERSION.SDK_INT<28||!available()){onComplete(false,"设备没有可用的强生物识别，请使用密码");return}
        val enabling=master!=null
        try{
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            val raw=if(enabling)null else file.readBytes().also{require(it.size==60)}
            if(enabling){
                require(!enrolled)
                cipher.init(Cipher.ENCRYPT_MODE,newKey())
            }else{
                val key=keys().getKey(alias,null) as? SecretKey ?: error("生物识别密钥失效")
                cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,requireNotNull(raw),0,12))
            }
            val builder=BiometricPrompt.Builder(activity).setTitle(if(enabling)"启用生物识别解锁" else "验证身份")
                .setSubtitle("仅用于私密空间")
                .setNegativeButton("使用密码",activity.mainExecutor){_,_->
                    signal.cancel()
                    if(onUsePassword!=null)onUsePassword()else onComplete(false,"已取消")
                }
            if(Build.VERSION.SDK_INT>=30)builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            val prompt=builder.build()
            prompt.authenticate(BiometricPrompt.CryptoObject(cipher),signal,activity.mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
                override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                    if(signal.isCanceled)return
                    try{
                        val verified=requireNotNull(result.cryptoObject?.cipher)
                        if(enabling){
                            val wrapped=verified.iv+verified.doFinal(requireNotNull(master))
                            val temp=File(file.parentFile,"bio.tmp")
                            FileOutputStream(temp).use{it.write(wrapped);it.fd.sync()}
                            check(temp.renameTo(file))
                            onComplete(true,"已启用生物识别")
                        }else{
                            val bytes=requireNotNull(raw)
                            val key=verified.doFinal(bytes,12,bytes.size-12)
                            require(key.size==32)
                            onUnlocked(key)
                            onComplete(true,"解锁成功")
                        }
                    }catch(_:Exception){onComplete(false,"生物识别密钥不可用，请使用密码重新设置")}
                }
                override fun onAuthenticationError(errorCode:Int,errString:CharSequence){
                    if(signal.isCanceled)return
                    if(onCanceled!=null&&(errorCode==BiometricPrompt.BIOMETRIC_ERROR_CANCELED||errorCode==BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)){
                        onCanceled()
                    }else onComplete(false,"验证未完成，请使用密码")
                }
            })
        }catch(_:Exception){onComplete(false,"生物识别不可用，请使用密码")}
    }
}
