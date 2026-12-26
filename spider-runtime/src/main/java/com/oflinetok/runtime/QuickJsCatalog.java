package com.oflinetok.runtime;

import android.os.Handler;
import android.os.HandlerThread;

import com.github.catvod.crawler.Spider;
import com.quickjs.JSContext;
import com.quickjs.QuickJS;
import com.quickjs.XiaoLiModuleContext;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Embedded native QuickJS for simple, synchronous, declared "globalThis.spider" sources.
 * No Android Context/files/storage bridge is exposed. Only explicitly bounded
 * same-origin public HTTPS text/JSON requests are available in preview46.
 *
 * This is intentionally NOT FongMi's full ESM/catvod-host implementation. The
 * advanced FongMi APIs must be ported and audited separately; unsupported JS
 * modules report an error instead of being marked as playable.
 */
final class QuickJsCatalog {
    private static final int MAX_LOADED = 12;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .dns(QuickJsHttpBridge.publicDns())
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).followRedirects(false)
            .followSslRedirects(false).build();

    private static final LinkedHashMap<String, ScriptSpider> SPIDERS = new LinkedHashMap<>(16, 0.75f, true);

    private QuickJsCatalog() {}

    static synchronized Spider spider(String id, String url, String ext, String siteKey) throws Exception {
        ScriptSpider cached = SPIDERS.get(id);
        if (cached != null) return cached;
        String approved=QuickJsScriptPolicy.url(url);
        String source=download(approved);
        // Dependency modules are fetched before entering native QuickJS, never
        // from a JNI callback. Reject non-allowlisted CatVod host modules.
        QuickJsModuleBundle bundle=QuickJsModuleBundle.isModule(source)
                ?QuickJsModuleBundle.prepare(approved,source,QuickJsCatalog::download):null;
        ScriptSpider created = new ScriptSpider(source, approved, ext, siteKey, bundle);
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

    private static String download(String url) throws Exception {
        QuickJsHttpBridge.allowedUrl(url, url);
        Request request = new Request.Builder().url(url)
                .header("Accept", "text/javascript,application/javascript,text/plain")
                .header("User-Agent", "XiaoLiVideo/3.0 (QuickJS)").build();
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IllegalStateException("JS 规则文件下载失败（HTTP " + response.code() + "）");
            }
            ResponseBody body = response.body();
            if (body.contentLength() > QuickJsScriptPolicy.MAX_SOURCE_BYTES) {
                throw new IllegalArgumentException("JS 规则文件过大");
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = body.byteStream()) {
                byte[] buffer = new byte[8192];
                for (int read; (read = input.read(buffer)) != -1; ) {
                    if (output.size() + read > QuickJsScriptPolicy.MAX_SOURCE_BYTES) {
                        throw new IllegalArgumentException("JS 规则文件超过 256 KiB");
                    }
                    output.write(buffer, 0, read);
                }
            }
            return QuickJsScriptPolicy.text(output.toString(StandardCharsets.UTF_8.name()));
        }
    }

    static final class ScriptSpider extends Spider {
        private static final String BRIDGE =
                "(function(){\n" +
                " const site=globalThis.spider;\n" +
                " if(!site || typeof site!=='object' || typeof site.homeContent!=='function')\n" +
                "   throw new Error('JS 站源需要 globalThis.spider.homeContent');\n" +
                " globalThis.__xiaoliCall=function(method,argsJson){\n" +
                "   const fn=site[method];\n" +
                "   if(typeof fn!=='function')return JSON.stringify(method==='homeContent'?{class:[],list:[]}:{list:[]});\n" +
                "   const result=fn.apply(site,JSON.parse(argsJson));\n" +
                "   if(result && typeof result.then==='function')throw new Error('异步 JavaScript 站源尚未支持');\n" +
                "   if(method==='init'||method==='destroy')return '{}';\n" +
                "   const json=typeof result==='string'?result:JSON.stringify(result);\n" +
                "   if(typeof json!=='string')throw new Error('JS 站源没有返回 JSON');\n" +
                "   return json;\n" +
                " };\n" +
                "})();";

        private final HandlerThread worker;
        private final Handler handler;
        private final String url;
        private final QuickJsHttpBridge http;
        private QuickJS runtime;
        private JSContext context;
        private volatile boolean closed;

        ScriptSpider(String source, String url, String extend, String siteKey) throws Exception {
            this(source,url,extend,siteKey,QuickJsModuleBundle.isModule(source)
                    ?QuickJsModuleBundle.prepare(url,source,QuickJsCatalog::download):null);
        }

        ScriptSpider(String source, String url, String extend, String siteKey,
                QuickJsModuleBundle bundle) throws Exception {
            this(source,url,extend,siteKey,bundle,new QuickJsHttpBridge(url));
        }

        /** Package-visible deterministic transport injection for Android JNI tests. */
        ScriptSpider(String source, String url, String extend, String siteKey,
                QuickJsModuleBundle bundle, QuickJsHttpBridge http) throws Exception {
            this.url = url;
            this.http = http;
            this.siteKey = siteKey;
            worker = new HandlerThread("XiaoLi-QuickJS");
            worker.start();
            handler = new Handler(worker.getLooper());
            try {
                execute(() -> {
                    runtime = QuickJS.createRuntime();
                    try {
                        context = bundle==null?runtime.createContext()
                                :new XiaoLiModuleContext(runtime,bundle.modules);
                        // A narrow bridge: no host cookies, arbitrary network access or
                        // Android methods. Never throw Java exceptions across JNI.
                        context.registerJavaMethod((receiver, args) -> {
                            try {
                                String address=args.getString(0);
                                String options=args.length()>1?args.getString(1):"{}";
                                return http.request(address,options).toString();
                            } catch (Exception error) {
                                // No checked JSON exception may escape this native callback.
                                return "{\"code\":0,\"headers\":{},\"content\":\"\",\"error\":\"JS 网络请求被拒绝或失败\"}";
                            }
                        }, "__xiaoliNetReq");
                        if(bundle==null){
                            context.executeVoidScript(QuickJsScriptPolicy.source(source),url);
                        }else{
                            String bootstrap="import Entry from "+JSONObject.quote(bundle.entryUrl)+";\n"
                                    +"if(typeof Entry!=='function')throw new TypeError('JS 模块须导出默认 Spider 类');\n"
                                    +"globalThis.spider=new Entry();";
                            context.executeModuleScript(bootstrap,"xiaoli-entry.mjs",0);
                        }
                        context.executeVoidScript(BRIDGE, "xiaoli-quickjs-bridge.js");
                        invoke("init", new JSONArray().put(extend == null ? "" : extend));
                    } catch (Exception | Error failure) {
                        if (context != null) context.close();
                        runtime.close();
                        throw failure;
                    }
                    return null;
                }, 30);
            } catch (Exception | Error failure) {
                worker.quitSafely();
                throw failure;
            }
        }

        /** All native calls belong to exactly one Looper thread, which we can quit on eviction. */
        private <T> T execute(Callable<T> operation, int seconds) throws Exception {
            if (Thread.currentThread() == worker) return operation.call();
            FutureTask<T> task = new FutureTask<>(operation);
            if (!handler.post(task)) throw new IllegalStateException("JS 运行线程已退出");
            try {
                return task.get(seconds, TimeUnit.SECONDS);
            } catch (TimeoutException error) {
                task.cancel(true);
                worker.quitSafely();
                throw new IllegalStateException("QuickJS 执行超时", error);
            } catch (InterruptedException error) {
                task.cancel(true);
                Thread.currentThread().interrupt();
                throw error;
            } catch (ExecutionException error) {
                Throwable cause = error.getCause();
                if (cause instanceof Exception exception) throw exception;
                if (cause instanceof Error failure) throw failure;
                throw new IllegalStateException(cause);
            }
        }

        private String invoke(String method, JSONArray args) {
            String expression = "__xiaoliCall(" + JSONObject.quote(method) + ","
                    + JSONObject.quote(args.toString()) + ")";
            return context.executeStringScript(expression, url + "#" + method);
        }

        private synchronized String call(String method, JSONArray args) throws Exception {
            if (closed) throw new IllegalStateException("JS 站源已关闭");
            String value = execute(() -> invoke(method, args), 20);
            if (value == null || value.length() > RuntimeProtocol.MAX_RESULT) {
                throw new IllegalArgumentException("JS 站源数据过大或未返回 JSON");
            }
            return value;
        }

        @Override public String homeContent(boolean filter) throws Exception {
            return call("homeContent", new JSONArray().put(filter));
        }
        @Override public String homeVideoContent() throws Exception {
            return call("homeVideoContent", new JSONArray());
        }
        @Override public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> ext) throws Exception {
            return call("categoryContent", new JSONArray().put(tid).put(pg).put(filter).put(new JSONObject(ext)));
        }
        @Override public String detailContent(List<String> ids) throws Exception {
            return call("detailContent", new JSONArray().put(new JSONArray(ids)));
        }
        @Override public String searchContent(String key, boolean quick) throws Exception {
            return searchContent(key, quick, "1");
        }
        @Override public String searchContent(String key, boolean quick, String pg) throws Exception {
            return call("searchContent", new JSONArray().put(key).put(quick).put(pg));
        }
        @Override public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
            return call("playerContent", new JSONArray().put(flag).put(id).put(new JSONArray(vipFlags)));
        }
        @Override public String liveContent(String url) throws Exception {
            return call("liveContent", new JSONArray().put(url));
        }
        @Override public synchronized void destroy() {
            if (closed) return;
            closed = true;
            try {
                execute(() -> {
                    if (context != null) context.close();
                    if (runtime != null) runtime.close();
                    return null;
                }, 4);
            } catch (Exception ignored) {
                // An untrusted infinite JS loop cannot be forcibly interrupted by JNI.
            } finally {
                worker.quitSafely();
            }
        }
        @Override public void close() {
            // The cached script context belongs to QuickJsCatalog, not the request handle.
        }
    }
}
