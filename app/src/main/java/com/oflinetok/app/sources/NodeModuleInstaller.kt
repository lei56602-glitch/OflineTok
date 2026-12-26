package com.oflinetok.app.sources

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 安装 FongMi 的 Node.js 运行时模块（com.fongmi.runtime.nodejs）。
 *
 * 模块 APK 由 FongMi 官方发布、经本项目发布密钥重新签名，签名与小李视频宿主一致，
 * 因此 FongMi 的 RuntimeModule 签名/包名/负载校验能原样通过。
 */
internal object NodeModuleInstaller {
    const val PACKAGE = "com.fongmi.runtime.nodejs"
    private const val VERSION = "1.0.9"
    private const val TAG = "runtime-module"
    private const val APK_MIME = "application/vnd.android.package-archive"

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    private fun abi(): String {
        val supported = Build.SUPPORTED_ABIS.orEmpty()
        return if (supported.any { it == "arm64-v8a" }) "arm64-v8a" else "armeabi-v7a"
    }

    fun apkUrl(): String =
        "https://github.com/lei56602-glitch/OflineTok/releases/download/$TAG/runtime-nodejs-$VERSION-${abi()}.apk"

    suspend fun download(context: Context): Uri = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val downloads = app.getSystemService(DownloadManager::class.java) ?: error("系统下载服务不可用")
        val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: error("下载目录不可用")
        dir.listFiles()?.filter { it.name.startsWith("runtime-nodejs") }?.forEach(File::delete)
        val request = DownloadManager.Request(Uri.parse(apkUrl()))
            .setTitle("Node.js 运行引擎")
            .setDescription("正在下载 Node.js 运行模块")
            .setMimeType(APK_MIME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, "runtime-nodejs-$VERSION.apk")
        val id = try {
            downloads.enqueue(request)
        } catch (e: Exception) {
            error("无法开始下载")
        }
        while (true) {
            val status = downloads.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) return@use -1
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            } ?: -1
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL ->
                    return@withContext downloads.getUriForDownloadedFile(id) ?: error("下载完成但未找到文件")
                DownloadManager.STATUS_FAILED -> error("下载失败，请检查网络后重试")
            }
            delay(500)
        }
        @Suppress("UNREACHABLE_CODE")
        error("download")
    }

    fun install(context: Context, apk: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(apk, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "无法打开安装器", Toast.LENGTH_SHORT).show()
        }
    }
}