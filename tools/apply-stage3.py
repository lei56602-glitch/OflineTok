import pathlib, sys

def patch(path, old, new):
    p = pathlib.Path(path)
    s = p.read_text(encoding="utf-8")
    if old in s:
        p.write_text(s.replace(old, new, 1), encoding="utf-8")
        print("patched", path)
    elif new in s:
        print("already", path)
    else:
        sys.exit("marker not found in " + path)

F = "app/src/main/java/com/oflinetok/app/sources/RemoteCoverFetcher.kt"

patch(F,
"""    fun fit(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = min(1.0, min(420.0 / width, 1260.0 / height))
        return (width * scale).roundToInt().coerceIn(1, 420) to
            (height * scale).roundToInt().coerceIn(1, 1260)
    }
}""",
"""    fun fit(width: Int, height: Int): Pair<Int, Int> {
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
}""")

patch(F,
"""            if (!options.networkCachePolicy.readEnabled) throw IOException("封面缓存未命中")
            val artwork = permits.withPermit { download() }
            if (options.diskCachePolicy.writeEnabled && artwork.expires > System.currentTimeMillis()) {""",
"""            if (!options.networkCachePolicy.readEnabled) throw IOException("封面缓存未命中")
            val artwork = try {
                permits.withPermit { download() }
            } catch (e: IOException) {
                // 断网或图片站故障时，过期缓存也比空白占位图好。
                readCached(allowExpired = true)?.let { return@withLock result(it, DataSource.DISK) }
                throw e
            }
            if (options.diskCachePolicy.writeEnabled && artwork.expires > System.currentTimeMillis()) {""")

patch(F,
"""    private fun readCached(): Artwork? {
        if (!options.diskCachePolicy.readEnabled) return null
        val disk = cache ?: return null
        return runCatching {
            disk.openSnapshot(cacheKey)?.use { snapshot ->
                val expires = disk.fileSystem.source(snapshot.metadata).buffer().use {
                    it.readUtf8Line()?.toLongOrNull() ?: 0L
                }
                if (expires <= System.currentTimeMillis()) return@use null""",
"""    private fun readCached(allowExpired: Boolean = false): Artwork? {
        if (!options.diskCachePolicy.readEnabled) return null
        val disk = cache ?: return null
        return runCatching {
            disk.openSnapshot(cacheKey)?.use { snapshot ->
                val expires = disk.fileSystem.source(snapshot.metadata).buffer().use {
                    it.readUtf8Line()?.toLongOrNull() ?: 0L
                }
                if (!allowExpired && expires <= System.currentTimeMillis()) return@use null""")

patch(F,
"""    private fun download(): Artwork {
        val sourceId=options.parameters.value<String>("source-access-id").orEmpty()
        val access=if(sourceId.isNotBlank())SourceAccessStore(options.context).get(sourceId)else SourceAccess()
        val initial = URL(SourceAddress.request(address) ?: throw IOException("无效封面地址"))
        var url = initial""",
"""    private fun download(): Artwork {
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
        var url = initial""")

patch(F,
"""                conn.setRequestProperty("User-Agent", "XiaoLiVideo/3.0")
                access.headers(url.toString()).forEach{(k,v)->conn.setRequestProperty(k,v)}""",
"""                conn.setRequestProperty("User-Agent", CoverBytes.BROWSER_USER_AGENT)
                val extraHeaders = access.headers(url.toString())
                extraHeaders.forEach {(k, v) -> conn.setRequestProperty(k, v)}
                if (refererOverride != null && extraHeaders.keys.none { it.equals("Referer", true) }) {
                    conn.setRequestProperty("Referer", refererOverride)
                }""")

patch("app/src/test/java/com/oflinetok/app/sources/RemoteCoverFetcherTest.kt",
"""    @Test fun distinguishesOrdinaryAndInvalidArtwork() {""",
"""    @Test fun hotlinkFallbackUsesImageHostRootReferer() {
        assertEquals("https://img.example.invalid/",CoverBytes.referer("https://img.example.invalid/a/b.jpg?x=1"))
        assertEquals("http://img.example.invalid:8080/",CoverBytes.referer("http://img.example.invalid:8080/p.jpg"))
        assertEquals("https://img.example.invalid/",CoverBytes.referer("https://img.example.invalid:443/p.jpg"))
        assertNull(CoverBytes.referer("ftp://img.example.invalid/a.jpg"))
        assertNull(CoverBytes.referer("https://user:pass@img.example.invalid/a.jpg"))
        assertTrue(CoverBytes.BROWSER_USER_AGENT.startsWith("Mozilla/5.0"))
    }

    @Test fun distinguishesOrdinaryAndInvalidArtwork() {""")

patch("app/build.gradle.kts",
'        versionCode = 65\n        versionName = "3.0-preview49"',
'        versionCode = 66\n        versionName = "3.0-preview50"')
