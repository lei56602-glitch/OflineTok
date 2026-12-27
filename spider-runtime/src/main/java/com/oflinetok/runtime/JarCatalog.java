package com.oflinetok.runtime;

import android.content.Context;

import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.utils.Local;
import com.github.catvod.utils.RuntimeModule;
import com.github.catvod.utils.DiagLog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import dalvik.system.DexClassLoader;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * TVBox spider runtime: loads the JAR/DEX plugin referenced by a configuration's {@code spider}
 * field and returns {@code com.github.catvod.spider.<api>} instances.
 *
 * <p>Only this private {@code :catalog} process loads executable plugin code; the UI process talks
 * to it through {@link CatalogProvider}. Packages are cached by MD5 under the app's no-backup
 * directory so a re-import never downloads an unchanged spider twice.
 */
final class JarCatalog {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    /** Background prefetch walks through dozens of sites; keep only a few live spider instances. */
    private static final int MAX_CACHED_SPIDERS = 6;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    private static final ConcurrentHashMap<String, DexClassLoader> LOADERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Method> PROXIES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();
    private static final Object SPIDER_CACHE_LOCK = new Object();
    // Access-order LRU so sequentially preloading 40+ guard sites cannot keep every
    // spider (and its native state) alive until the engine is killed for low memory.
    private static final LinkedHashMap<String, Spider> SPIDERS = new LinkedHashMap<>(16, 0.75f, true);
    private static final ConcurrentHashMap<String, FongMiCompatHost> HOSTS = new ConcurrentHashMap<>();
    // Route each /proxy request to the JAR that owns its siteKey, not a random loaded plugin.
    private static final ConcurrentHashMap<String, Method> SITE_PROXIES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> REGISTRATION_SITES = new ConcurrentHashMap<>();
    private static final java.util.Set<String> AMBIGUOUS_PROXY_KEYS = ConcurrentHashMap.newKeySet();

    private JarCatalog() {
    }

    static boolean isSupportedApi(String api) {
        return api != null && api.matches("csp_[A-Za-z0-9_$]{1,120}");
    }

    /** Splits "url;md5;hash" like FongMi/TVBox JarLoader. Only plain http(s) URLs are accepted. */
    static String[] parseSpec(String jar) {
        if (jar == null) return null;
        String[] parts = jar.split(";md5;", 2);
        String url = parts[0].trim();
        String md5 = parts.length > 1 ? parts[1].trim() : "";
        if (md5.matches("[a-fA-F0-9]{32}")) md5 = md5.toLowerCase(Locale.ROOT);
        else if (!md5.isEmpty()) {
            HttpUrl checksumUrl = HttpUrl.parse(md5);
            if (checksumUrl == null || !checksumUrl.isHttps() || !checksumUrl.username().isEmpty()
                    || !checksumUrl.password().isEmpty() || checksumUrl.fragment() != null) return null;
            md5 = checksumUrl.toString();
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null || !(parsed.scheme().equals("https") || parsed.scheme().equals("http"))) return null;
        if (!parsed.username().isEmpty() || !parsed.password().isEmpty()) return null;
        return new String[]{url, md5};
    }

    /**
     * FongMi-compatible `jar;md5;https://.../hash` support.
     * Fetch only a small HTTPS plaintext checksum; never send source credentials.
     * A malformed/failed checksum is fatal instead of downloading an unverified JAR.
     */
    static String resolveMd5(String value) throws Exception {
        if (value == null || value.isEmpty() || value.matches("[a-f0-9]{32}")) return value == null ? "" : value;
        HttpUrl checksumUrl = HttpUrl.parse(value);
        if (checksumUrl == null || !checksumUrl.isHttps()) throw new IllegalArgumentException("插件 MD5 地址无效");
        OkHttpClient digestClient = CLIENT.newBuilder().followRedirects(false).followSslRedirects(false).build();
        Request request = new Request.Builder().url(checksumUrl).header("Accept", "text/plain").build();
        try (Response response = digestClient.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IllegalStateException("插件 MD5 下载失败（HTTP " + response.code() + "）");
            ResponseBody body = response.body();
            if (body == null) throw new IllegalStateException("插件 MD5 文件为空");
            byte[] small = new byte[129];
            int used = 0;
            try (InputStream input = body.byteStream()) {
                while (used < small.length) {
                    int n = input.read(small, used, small.length - used);
                    if (n < 0) break;
                    used += n;
                }
            }
            if (used > 128) throw new IllegalArgumentException("插件 MD5 文件过大");
            String md5 = new String(small, 0, used, java.nio.charset.StandardCharsets.UTF_8)
                    .trim().toLowerCase(Locale.ROOT);
            if (!md5.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("插件 MD5 文件内容无效");
            return md5;
        }
    }

    private static Object lock(String key) {
        return LOCKS.computeIfAbsent(key, k -> new Object());
    }

    static DexClassLoader loader(Context context, String jar) throws Exception {
        // Hardened spiders (e.g. fan.txt) cast init(Context) to Application; always hand them the app context.
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        context = app;
        String[] spec = parseSpec(jar);
        if (spec == null) throw new IllegalArgumentException("spider 插件地址无效");
        String url = spec[0];
        String md5 = resolveMd5(spec[1]);
        String cacheKey = md5.isEmpty() ? md5Hex(url) : md5;
        File dir = new File(context.getNoBackupFilesDir(), "tvbox_spiders");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("插件缓存目录不可用");
        File file = new File(dir, cacheKey + ".jar");
        DexClassLoader ready = LOADERS.get(cacheKey);
        if (ready != null && file.isFile()) return ready;
        synchronized (lock(cacheKey)) {
            ready = LOADERS.get(cacheKey);
            if (ready != null) return ready;
            DiagLog.step(context, "jar", "准备插件 cacheKey=" + cacheKey + " url=" + url + " md5=" + md5 + " cached=" + file.isFile() + " size=" + (file.isFile() ? file.length() : 0));
            if (!file.isFile() || !checksum(file, md5)) {
                DiagLog.step(context, "jar", "开始下载插件 " + url);
                download(url, md5, file, dir);
                DiagLog.step(context, "jar", "插件下载完成 size=" + file.length());
            }
            file.setReadOnly();
            File optimized = new File(context.getCodeCacheDir(), "spider_" + cacheKey);
            if (!optimized.isDirectory() && !optimized.mkdirs()) throw new IllegalStateException("插件运行目录不可用");
            DiagLog.step(context, "jar", "创建 DexClassLoader " + file.getName());
            DexClassLoader loader = new DexClassLoader(file.getAbsolutePath(), optimized.getAbsolutePath(), dir.getAbsolutePath(), RuntimeModule.getSpiderClassLoader());
            DiagLog.step(context, "jar", "调用插件 Init.init");
            initDex(loader, context);
            DiagLog.step(context, "jar", "插件 Init.init 完成，注册 Proxy");
            captureProxy(cacheKey, loader);
            LOADERS.put(cacheKey, loader);
            return loader;
        }
    }

    private static void initDex(DexClassLoader loader, Context context) throws Exception {
        try {
            Class<?> init = loader.loadClass("com.github.catvod.spider.Init");
            init.getMethod("init", Context.class).invoke(null, context);
        } catch (ClassNotFoundException ignored) {
            // Older spiders do not ship an Init class.
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception error) throw error;
            if (cause instanceof Error error) throw error;
            throw e;
        }
    }

    private static void captureProxy(String cacheKey, DexClassLoader loader) {
        try {
            Class<?> proxy = loader.loadClass("com.github.catvod.spider.Proxy");
            PROXIES.put(cacheKey, proxy.getMethod("proxy", Map.class));
        } catch (Throwable ignored) {
            // Spider does not expose a local proxy; not every plugin needs one.
        }
    }

    private static void download(String url, String md5, File target, File dir) throws Exception {
        File tmp = File.createTempFile("spider-", ".part", dir);
        try {
            Request request = new Request.Builder().url(url)
                    .header("User-Agent", "XiaoLiVideo/3.0 (TVBox-compatible)")
                    .build();
            try (Response response = CLIENT.newCall(request).execute()) {
                if (!response.isSuccessful()) throw new IllegalStateException("插件下载失败（HTTP " + response.code() + "）");
                ResponseBody body = response.body();
                if (body == null) throw new IllegalStateException("插件下载失败（无内容）");
                try (InputStream in = body.byteStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buffer = new byte[16384];
                    long total = 0;
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > MAX_BYTES) throw new IllegalStateException("插件文件过大");
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
            }
            if (!md5.isEmpty() && !checksum(tmp, md5)) throw new IllegalStateException("插件校验失败，文件可能已损坏或被替换");
            if (target.exists() && !target.delete()) throw new IllegalStateException("旧插件文件无法替换");
            if (!tmp.renameTo(target)) throw new IllegalStateException("插件文件保存失败");
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static boolean checksum(File file, String expected) {
        if (expected == null || expected.isEmpty()) return file.isFile() && file.length() > 0;
        if (!file.isFile()) return false;
        String actual = md5File(file);
        return expected.equalsIgnoreCase(actual);
    }

    private static String md5File(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
            return hex(digest.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static String md5Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            return hex(digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    /** Returns a cached, initialized spider instance for a registration. */
    static Spider spider(Context context, String id, String jar, String api, String ext, String siteKey) throws Exception {
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        context = app;
        Spider cached;
        synchronized (SPIDER_CACHE_LOCK) {
            cached = SPIDERS.get(id);
        }
        if (cached != null) return cached;
        synchronized (lock("spider:" + id)) {
            synchronized (SPIDER_CACHE_LOCK) {
                cached = SPIDERS.get(id);
            }
            if (cached != null) return cached;
            if (!isSupportedApi(api)) throw new IllegalArgumentException("不支持的插件接口");
            DexClassLoader loader = loader(context, jar);
            DiagLog.step(context, "jar", "实例化站点类 " + api + " key=" + siteKey);
            Spider spider;
            try {
                spider = (Spider) loader.loadClass("com.github.catvod.spider." + api.substring(4)).getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("插件中没有站点类 " + api);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception error) throw error;
                if (cause instanceof Error error) throw error;
                throw e;
            }
            spider.siteKey = siteKey;
            // FongMi-style per-site network host: cookie persistence and Android-compatible UA.
            // The host does not execute remote JavaScript/Python and is private to this registration.
            spider.net = new Net(HOSTS.computeIfAbsent(id, key -> new FongMiCompatHost()), siteKey);
            try {
                spider.local = new Local(siteKey);
            } catch (Throwable ignored) {
            }
            try {
                // TVBoxOSC 风格插件（XBPQ 等）在 init 之前通过 initApi 拿宿主端口/批量请求能力。
                spider.initApi(new com.github.catvod.crawler.SpiderApi());
            } catch (Throwable ignored) {
                // FongMi 风格插件不关心宿主能力对象
            }
            DiagLog.step(context, "jar", "解析插件 ext " + api + " key=" + siteKey);
            String resolvedExt = SiteExt.resolve(ext, "csp_XBPQ".equalsIgnoreCase(api));
            DiagLog.step(context, "jar", "调用 spider.init " + api + " key=" + siteKey + " extLen=" + resolvedExt.length());
            spider.init(context, resolvedExt);
            DiagLog.step(context, "jar", "spider.init 完成 " + api + " key=" + siteKey);
            // FongMi/CatVod local proxy URLs identify their spider by siteKey.
            Method proxy = PROXIES.values().stream()
                    .filter(m -> m.getDeclaringClass().getClassLoader() == loader)
                    .findFirst().orElse(null);
            if (proxy != null && !AMBIGUOUS_PROXY_KEYS.contains(siteKey)) {
                SITE_PROXIES.merge(siteKey, proxy, (existing, incoming) -> {
                    if (existing != incoming) AMBIGUOUS_PROXY_KEYS.add(siteKey);
                    return existing;
                });
            }
            REGISTRATION_SITES.put(id, siteKey);
            String evictedId = null;
            Spider evictedSpider = null;
            synchronized (SPIDER_CACHE_LOCK) {
                SPIDERS.put(id, spider);
                if (SPIDERS.size() > MAX_CACHED_SPIDERS) {
                    Iterator<Map.Entry<String, Spider>> iterator = SPIDERS.entrySet().iterator();
                    if (iterator.hasNext()) {
                        Map.Entry<String, Spider> eldest = iterator.next();
                        evictedId = eldest.getKey();
                        evictedSpider = eldest.getValue();
                        iterator.remove();
                    }
                }
            }
            if (evictedSpider != null) evict(evictedId, evictedSpider);
            return spider;
        }
    }

    private static void evict(String id, Spider spider) {
        HOSTS.remove(id);
        String siteKey = REGISTRATION_SITES.remove(id);
        if (siteKey != null && !REGISTRATION_SITES.containsValue(siteKey)) {
            SITE_PROXIES.remove(siteKey);
            AMBIGUOUS_PROXY_KEYS.remove(siteKey);
        }
        if (spider != null) {
            try {
                spider.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    static void remove(String id) {
        Spider spider;
        synchronized (SPIDER_CACHE_LOCK) {
            spider = SPIDERS.remove(id);
        }
        evict(id, spider);
    }

    /** Never route site-keyed traffic through unrelated plugin proxy handlers. */
    static Object[] proxy(Map<String, String> params) {
        Object[] result = routeProxy(params, SITE_PROXIES, PROXIES, AMBIGUOUS_PROXY_KEYS);
        if (result != null) return result;
        // Python / Node.js 运行时站源的本地代理（do=py、siteKey=...）。
        Object[] python = PythonCatalog.proxy(params);
        return python != null ? python : NodeCatalog.get().proxy(params);
    }

    /** Factored out so multi-plugin and duplicate-site routing can be tested offline. */
    static Object[] routeProxy(Map<String, String> params, Map<String, Method> siteMethods,
            Map<String, Method> allMethods, java.util.Set<String> ambiguousKeys) {
        String siteKey = params.get("siteKey");
        if (siteKey != null && !siteKey.isBlank()) {
            if (ambiguousKeys.contains(siteKey)) return null;
            return proxyInvoke(siteMethods.get(siteKey), params);
        }
        // Legacy proxy URLs without a site key can only select an unambiguous handler.
        return allMethods.size() == 1 ? proxyInvoke(allMethods.values().iterator().next(), params) : null;
    }

    private static Object[] proxyInvoke(Method method, Map<String, String> params) {
        if (method == null) return null;
        try {
            Object result = method.invoke(null, params);
            return result instanceof Object[] array && array.length > 0 ? array : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}