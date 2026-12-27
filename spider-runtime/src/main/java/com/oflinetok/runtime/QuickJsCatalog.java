package com.oflinetok.runtime;

import com.fongmi.quickjs.host.Host;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.Runtime;
import com.github.catvod.crawler.Spider;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in QuickJS site source engine.
 *
 * preview48 replaces the earlier synchronous-only bridge with the full FongMi
 * QuickJS host (bundled in :quickjs). JavaScript modules can now use async /
 * Promise, import/export, catvod:host, net.js and the rest of the FongMi host
 * helpers, matching TV's spider runtime.
 *
 * The script URL itself is still validated (HTTPS .js/.mjs, no credentials).
 */
final class QuickJsCatalog {
    private static final int MAX_LOADED = 12;
    /** FongMi's VOD call timeout (Constant.TIMEOUT_VOD = 30 s). */
    private static final long CALL_TIMEOUT = 30_000L;

    private static final LinkedHashMap<String, ScriptSpider> SPIDERS =
            new LinkedHashMap<>(16, 0.75f, true);

    private QuickJsCatalog() {}

    static synchronized Spider spider(String id, String url, String ext, String siteKey) throws Exception {
        ScriptSpider cached = SPIDERS.get(id);
        if (cached != null) return cached;
        String approved = QuickJsScriptPolicy.url(url);
        String resolvedExt = SiteExt.resolve(ext, false);
        ScriptSpider created = new ScriptSpider(approved, resolvedExt, siteKey);
        if (SPIDERS.size() >= MAX_LOADED) {
            Map.Entry<String, ScriptSpider> oldest = SPIDERS.entrySet().iterator().next();
            SPIDERS.remove(oldest.getKey());
            oldest.getValue().destroy();
        }
        SPIDERS.put(id, created);
        return created;
    }

    static synchronized void remove(String id) {
        ScriptSpider spider = SPIDERS.remove(id);
        if (spider != null) spider.destroy();
    }

    /** Per-request handle around a cached FongMi QuickJS spider. */
    static final class ScriptSpider extends Spider {
        private final com.fongmi.quickjs.crawler.Spider delegate;

        ScriptSpider(String scriptUrl, String extend, String siteKey) throws Exception {
            this(scriptUrl, extend, siteKey, new Module());
        }

        /** Package-visible module injection for offline Android JNI tests. */
        ScriptSpider(String scriptUrl, String extend, String siteKey, Module module) throws Exception {
            Host host = new TimedHost(new FongMiCompatHost(), CALL_TIMEOUT);
            delegate = new com.fongmi.quickjs.crawler.Spider(
                    scriptUrl, null, host, module);
            delegate.siteKey = siteKey;
            delegate.init(Runtime.context(), extend == null ? "" : extend);
        }

        @Override public String homeContent(boolean filter) throws Exception {
            return delegate.homeContent(filter);
        }
        @Override public String homeVideoContent() throws Exception {
            return delegate.homeVideoContent();
        }
        @Override public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> ext) throws Exception {
            return delegate.categoryContent(tid, pg, filter, ext);
        }
        @Override public String detailContent(List<String> ids) throws Exception {
            return delegate.detailContent(ids);
        }
        @Override public String searchContent(String key, boolean quick) throws Exception {
            return delegate.searchContent(key, quick);
        }
        @Override public String searchContent(String key, boolean quick, String pg) throws Exception {
            return delegate.searchContent(key, quick, pg);
        }
        @Override public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
            return delegate.playerContent(flag, id, vipFlags);
        }
        @Override public String liveContent(String url) throws Exception {
            return delegate.liveContent(url);
        }
        @Override public boolean manualVideoCheck() throws Exception {
            return delegate.manualVideoCheck();
        }
        @Override public boolean isVideoFormat(String url) throws Exception {
            return delegate.isVideoFormat(url);
        }
        @Override public Object[] proxy(Map<String, String> params) throws Exception {
            return delegate.proxy(params);
        }
        @Override public String action(String action) throws Exception {
            return delegate.action(action);
        }
        @Override public synchronized void destroy() {
            delegate.destroy();
        }
        @Override public void close() {
            // The cached script context belongs to QuickJsCatalog, not the request handle.
        }
    }

    /** Adds the VOD call timeout on top of the shared cookie/UA host. */
    private static final class TimedHost implements Host {
        private final Host base;
        private final long timeout;

        TimedHost(Host base, long timeout) {
            this.base = base;
            this.timeout = timeout;
        }

        @Override public long getCallTimeout() {
            return timeout;
        }
        @Override public String getCookie(String url) {
            return base.getCookie(url);
        }
        @Override public boolean setCookie(String url, String cookie) {
            return base.setCookie(url, cookie);
        }
        @Override public String getUserAgent() {
            return base.getUserAgent();
        }
        @Override public boolean openWeb(String options) {
            return base.openWeb(options);
        }
        @Override public java.util.concurrent.CompletableFuture<String> dialog(String options) {
            return base.dialog(options);
        }
        @Override public java.util.concurrent.CompletableFuture<String> dialog(String options, java.util.function.Function<String, java.util.concurrent.CompletableFuture<String>> callback) {
            return base.dialog(options, callback);
        }
    }
}
