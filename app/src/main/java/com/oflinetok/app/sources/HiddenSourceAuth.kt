package com.oflinetok.app.sources

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi

/** A separate, session-only gate for source visibility. No vault or password dependency. */
internal object HiddenSourceAuth {
    fun activity(context: Context): Activity? =
        generateSequence(context) { (it as? ContextWrapper)?.baseContext?.takeUnless { c -> c === it } }
            .filterIsInstance<Activity>().firstOrNull()

    @Suppress("DEPRECATION")
    fun available(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= 30 -> context.getSystemService(BiometricManager::class.java)
            ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
        Build.VERSION.SDK_INT >= 29 -> context.getSystemService(BiometricManager::class.java)
            ?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        Build.VERSION.SDK_INT >= 28 -> true // Let the system prompt determine availability on API 28.
        else -> context.getSystemService(FingerprintManager::class.java)?.let {
            it.isHardwareDetected && it.hasEnrolledFingerprints()
        } == true
    }

    fun authenticate(activity: Activity, signal: CancellationSignal, onSuccess: () -> Unit, onError: (String) -> Unit) {
        if (!available(activity)) { onError("请先在手机设置中录入指纹或人脸"); return }
        if (Build.VERSION.SDK_INT >= 28) prompt(activity, signal, onSuccess, onError)
        else fingerprint(activity, signal, onSuccess, onError)
    }

    @RequiresApi(28)
    private fun prompt(activity: Activity, signal: CancellationSignal, onSuccess: () -> Unit, onError: (String) -> Unit) {
        val executor = activity.mainExecutor
        val builder = BiometricPrompt.Builder(activity)
            .setTitle("显示隐藏播放源")
            .setSubtitle("验证指纹或人脸")
            .setNegativeButton("取消", executor) { _, _ -> signal.cancel(); onError("") }
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        }
        try {
            builder.build().authenticate(signal, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!signal.isCanceled) onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED ||
                        errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || signal.isCanceled
                    onError(if (cancelled) "" else errString.toString())
                }
            })
        } catch (_: Exception) { onError("无法启动生物识别，请检查手机设置") }
    }

    @Suppress("DEPRECATION")
    private fun fingerprint(activity: Activity, signal: CancellationSignal, onSuccess: () -> Unit, onError: (String) -> Unit) {
        val manager = activity.getSystemService(FingerprintManager::class.java)
            ?: run { onError("手机不支持指纹验证"); return }
        val dialog = AlertDialog.Builder(activity).setTitle("显示隐藏播放源").setMessage("请验证指纹")
            .setNegativeButton("取消") { _, _ -> signal.cancel(); onError("") }.create()
        dialog.setOnCancelListener { signal.cancel(); onError("") }
        // Dismiss the old API dialog when the host is stopped or authentication is cancelled.
        signal.setOnCancelListener { activity.runOnUiThread { if (dialog.isShowing) dialog.dismiss() } }
        dialog.show()
        try {
            manager.authenticate(null, signal, 0, object : FingerprintManager.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult) {
                    dialog.dismiss()
                    if (!signal.isCanceled) onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    dialog.dismiss()
                    onError(if (signal.isCanceled) "" else errString.toString())
                }
                override fun onAuthenticationFailed() { dialog.setMessage("指纹不匹配，请重试") }
            }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) { dialog.dismiss(); onError("无法启动指纹验证") }
    }
}
