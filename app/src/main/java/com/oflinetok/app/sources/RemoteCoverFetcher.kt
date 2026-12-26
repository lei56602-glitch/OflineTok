package com.oflinetok.app.sources

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.Fetcher
import coil.fetch.FetchResult
import coil.fetch.SourceResult
import coil.request.Options
import com.oflinetok.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.buffer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure helpers; AES applies only to explicitly configured, authorized artwork hosts. */
internal object CoverBytes {
    private fun starts(bytes: ByteArray, vararg magic: Int): Boolean =
        bytes.size >= magic.size && magic.indices.all { (bytes[it].toInt() and 255) == magic[it] }

    fun mime(bytes: ByteArray): String? = when {
        starts(bytes, 82, 73, 70, 70) && bytes.size >= 12 &&
            bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray()) -> "image/webp"
        starts(bytes, 255, 216, 255) -> "image/jpeg"
        starts(bytes, 137, 80, 78, 71, 13, 10, 26, 10) -> "image/png"
        starts(bytes, 71, 73, 70, 56) -> "image/gif"
        starts(bytes, 66, 77) -> "image/bmp"
        bytes.size >= 12 && bytes.copyOfRange(4, 8).contentEquals("ftyp".toByteArray()) &&
            bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) in setOf("avif", "avis", "heic", "heix", "mif1", "msf1") ->
            if (bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) in setOf("avif", "avis")) "image/avif" else "image/heif"
        bytes.take(512).toByteArray().toString(Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\n', '\r', '\t').let {
                it.startsWith("<svg", true) || (it.startsWith("<?xml", true) && it.contains("<svg", true))
            } -> "image/svg+xml"
        else -> null
    }

    fun decodeKey(value: String): ByteArray? = runCatching {
        val bytes = when {
            value.startsWith("hex:") -> value.removePrefix("hex:").let { s ->
                require(s.length == 32)
                ByteArray(16) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            }
            value.startsWith("base64:") -> Base64.getDecoder().decode(value.removePrefix("base64:"))
            else -> value.toByteArray(Charsets.UTF_8)
        }
        bytes.takeIf { it.size == 16 }
    }.getOrNull()

    fun decrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(key.size == 16 && iv.size == 16 && data.isNotEmpty() && data.size % 16 == 0)
        // Java's PKCS5Padding provider implements the AES-compatible PKCS7 padding.
        return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            doFinal(data)
        }
    }

    fun fit(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = min(1.0, min(420.0 / width, 1260.0 / height))
        return (width * scale).roundToInt().coerceIn(1, 420) to
            (height * scale).roundToInt().coerceIn(1, 1260)
    }

    /** 图片 CDN 常拒绝应用自定义 UA；默认用普通手机浏览器 UA，配置了站点 UA 时会被覆盖。 */
    const val BROWSER_USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** 防盗链图片返回 401/403 时，用图片所在域名的首页作为 Referer 重试。 */
    fun referer(url: String): String? = runCatching {
        val parsed = URL(url)
        if ((parsed.protocol == "http" || parsed.protocol == "https") && parsed.host.isNotBlank() && parsed.userInfo == null)
            parsed.protocol + "://" + parsed.host + (if (parsed.port > 0 && parsed.port != parsed.defaultPort) ":" + parsed.port else "") + "/"
        else null
    }.getOrNull()
}

@OptIn(ExperimentalCoilApi::class)
internal class RemoteCoverFetcher(
    private val address: String,
    private val options: Options,
    private val cache: DiskCache?
) : Fetcher {
    companion object {
        const val REQUEST_PARAMETER = "xl.remote.cover"
        private const val MAX_INPUT = 12 * 1024 * 1024
        private const val DEFAULT_TTL = 24L * 60 * 60 * 1000
        private val permits = Semaphore(6)
        // Fixed-size striped locks coalesce identical URL requests without an unbounded lock map.
        private val locks = Array(64) { Mutex() }
        private val authorizedHosts = BuildConfig.COVER_AES_HOSTS.split(',').map {
            it.trim().lowercase(Locale.ROOT)
        }.filter { it.isNotEmpty() }.toSet()
        private val key = CoverBytes.decodeKey(BuildConfig.COVER_AES_KEY)
        private val iv = CoverBytes.decodeKey(BuildConfig.COVER_AES_IV)
        private val cryptoNamespace by lazy {
            val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(
                (BuildConfig.COVER_AES_KEY + "\u0000" + BuildConfig.COVER_AES_IV + "\u0000" +
                    BuildConfig.COVER_AES_SALT + "\u0000" + BuildConfig.COVER_AES_HOSTS).toByteArray()
            )
            bytes.take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        }

        private fun authorized(url: URL) = url.protocol.equals("https", true) &&
            url.host.lowercase(Locale.ROOT) in authorizedHosts
    }

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            // Do not intercept local photos, video thumbnails or unrelated Coil requests.
            if (options.parameters.value<Boolean>(REQUEST_PARAMETER) != true ||
                data.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) return null
            return RemoteCoverFetcher(data.toString(), options, imageLoader.diskCache)
        }
    }

    private data class Artwork(val bytes: ByteArray, val mime: String, val expires: Long)
    private val cacheKey get() = "xl-cover-v2:$cryptoNamespace:" + (options.diskCacheKey ?: address)

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val lock = locks[(cacheKey.hashCode() and Int.MAX_VALUE) % locks.size]
        lock.withLock {
            readCached()?.let { return@withLock result(it, DataSource.DISK) }
            if (!options.networkCachePolicy.readEnabled) throw IOException("封面缓存未命中")
            val artwork = try {
                permits.withPermit { download() }
            } catch (e: IOException) {
                // 断网或图片站故障时，过期缓存也比空白占位图好。
                readCached(allowExpired = true)?.let { return@withLock result(it, DataSource.DISK) }
                throw e
            }
            if (options.diskCachePolicy.writeEnabled && artwork.expires > System.currentTimeMillis()) {
                writeCached(artwork)
            }
            result(artwork, DataSource.NETWORK)
        }
    }

    private fun result(artwork: Artwork, source: DataSource) = SourceResult(
        ImageSource(Buffer().write(artwork.bytes), options.context), artwork.mime, source
    )

    private fun readCached(allowExpired: Boolean = false): Artwork? {
        if (!options.diskCachePolicy.readEnabled) return null
        val disk = cache ?: return null
        return runCatching {
            disk.openSnapshot(cacheKey)?.use { snapshot ->
                val expires = disk.fileSystem.source(snapshot.metadata).buffer().use {
                    it.readUtf8Line()?.toLongOrNull() ?: 0L
                }
                if (!allowExpired && expires <= System.currentTimeMillis()) return@use null
                val bytes = disk.fileSystem.source(snapshot.data).buffer().use { it.readByteArray() }
                val mime = CoverBytes.mime(bytes) ?: return@use null
                Artwork(bytes, mime, expires)
            }
        }.getOrNull()
    }

    private fun writeCached(artwork: Artwork) {
        val disk = cache ?: return
        runCatching {
            val editor = disk.openEditor(cacheKey) ?: return
            try {
                disk.fileSystem.sink(editor.metadata).buffer().use { it.writeUtf8(artwork.expires.toString() + "\n") }
                disk.fileSystem.sink(editor.data).buffer().use { it.write(artwork.bytes) }
                editor.commit()
            } catch (e: Exception) {
                runCatching { editor.abort() }
            }
        }
    }

    private fun download(): Artwork {
        val sourceId=options.parameters.value<String>("source-access-id").orEmpty()
        val access=if(sourceId.isNotBlank())SourceAccessStore(options.context).get(sourceId)else SourceAccess()
        val initial = URL(SourceAddress.request(address) ?: throw IOException("无效封面地址"))
        return try {
            downloadFrom(initial, access, null)
        } catch (e: IOException) {
            // 有些图片站校验防盗链：没有自带 Referer 的 401/403 用图片所在域名首页重试一次。
            val status = e.message?.takeIf{it.startsWith("封面 HTTP ")}?.removePrefix("封面 HTTP ")
            if (access.referer.isBlank() && (status == "401" || status == "403")) {
                val fallback = CoverBytes.referer(initial.toString())
                if (fallback != null) downloadFrom(initial, access, fallback) else throw e
            } else throw e
        }
    }

    private fun downloadFrom(initial: URL, access: SourceAccess, refererOverride: String?): Artwork {
        var url = initial
        repeat(5) {
            if (url.protocol !in setOf("http", "https") || url.userInfo != null) throw IOException("无效封面地址")
            val conn = url.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 6000
                conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "image/webp,image/avif,image/*,*/*;q=0.8")
                conn.setRequestProperty("User-Agent", CoverBytes.BROWSER_USER_AGENT)
                val extraHeaders = access.headers(url.toString())
                extraHeaders.forEach {(k, v) -> conn.setRequestProperty(k, v)}
                if (refererOverride != null && extraHeaders.keys.none { it.equals("Referer", true) }) {
                    conn.setRequestProperty("Referer", refererOverride)
                }
                val status = conn.responseCode
                if (status in setOf(301,302,303,307,308)) {
                    val location = conn.getHeaderField("Location") ?: throw IOException("无效封面跳转")
                    url = URL(SourceAddress.redirect(url.toString(),location) ?: throw IOException("无效或不安全的封面跳转"))
                } else {
                    if (status !in 200..299) throw IOException("封面 HTTP $status")
                    if (conn.contentLengthLong > MAX_INPUT) throw IOException("封面过大")
                    var bytes = conn.inputStream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16384)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (out.size() + n > MAX_INPUT) throw IOException("封面过大")
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                    val type = conn.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
                    var mime = CoverBytes.mime(bytes)
                    // Unknown magic alone does not establish encryption. Reject HTML/error responses
                    // and only decrypt where the operator has configured authorization and a key.
                    if (mime == null && authorized(initial) && authorized(url) &&
                        key != null && iv != null && bytes.isNotEmpty() && bytes.size % 16 == 0 &&
                        type !in setOf("text/html", "application/json", "text/plain")) {
                        bytes = CoverBytes.decrypt(bytes, key, iv)
                        mime = CoverBytes.mime(bytes) ?: throw IOException("解密结果不是支持的图片")
                    }
                    // Preserve SVG/GIF and let Coil decode other valid image formats (including AVIF).
                    val finalBytes = if (mime in setOf("image/jpeg", "image/png", "image/webp", "image/bmp"))
                        resize(bytes) else bytes
                    val finalMime = CoverBytes.mime(finalBytes) ?: type.takeIf { it.startsWith("image/") }
                        ?: throw IOException("封面不是有效图片")
                    val control = conn.getHeaderField("Cache-Control").orEmpty().lowercase(Locale.ROOT)
                    val maxAge = Regex("""max-age\s*=\s*(\d+)""").find(control)?.groupValues?.get(1)?.toLongOrNull()
                    val ttl = if ("no-store" in control || "no-cache" in control || "private" in control) 0L
                        else maxAge?.coerceIn(0, 86400)?.times(1000) ?: DEFAULT_TTL
                    return Artwork(finalBytes, finalMime, System.currentTimeMillis() + ttl)
                }
            } finally { conn.disconnect() }
        }
        throw IOException("封面跳转次数过多")
    }

    @Suppress("DEPRECATION")
    private fun resize(bytes: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("封面解码失败")
        if (bounds.outWidth.toLong() * bounds.outHeight > 100_000_000L) throw IOException("封面像素过大")
        val (width, height) = CoverBytes.fit(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxOf(bounds.outWidth.toDouble() / width, bounds.outHeight.toDouble() / height) / sample >= 2 &&
            sample < 32768) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: throw IOException("封面解码失败")
        var scaled = decoded
        try {
            if (decoded.width != width || decoded.height != height) scaled = Bitmap.createScaledBitmap(decoded, width, height, true)
            val out = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            if (!scaled.compress(format, 72, out)) throw IOException("封面压缩失败")
            return out.toByteArray()
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }
}
