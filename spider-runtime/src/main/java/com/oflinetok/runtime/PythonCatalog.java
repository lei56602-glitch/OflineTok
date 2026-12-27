package com.oflinetok.runtime;

import android.content.Context;

import com.github.catvod.Runtime;
import com.github.catvod.crawler.Spider;
import com.github.catvod.runtime.PythonRuntime;
import com.github.catvod.utils.RuntimeModule;
import com.github.catvod.utils.DiagLog;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * FongMi Python 运行时站源（配置里的 ./py/*.py）。
 *
 * 与 :quickjs 内置引擎不同，Python 解释器不在本 APK 里，而是 FongMi 的外部运行时模块
 * com.fongmi.runtime.python（Chaquopy）。宿主只做三件事：确认模块已安装且签名与宿主一致、
 * 通过 RuntimeModule.PYTHON 拿到 PythonRuntime 实现、把 PyLoader 的加载/代理语义复刻一遍。
 * 模块的字节码只引用 com.github.catvod.* 的基础类（与本工程的 catvod 模块一致）。
 */
final class PythonCatalog {

    private static final int MAX_LOADED = 8;

    private static final LinkedHashMap<String, Entry> SPIDERS = new LinkedHashMap<>(8, 0.75f, true);
    /** siteKey → registration id，本地 /proxy?do=py&siteKey=... 用它找回 spider 做代理。 */
    private static final LinkedHashMap<String, String> SITE_KEYS = new LinkedHashMap<>(16, 0.75f, true);

    private static final class Entry {
        final Spider spider;
        final FongMiCompatHost host;

        Entry(Spider spider, FongMiCompatHost host) {
            this.spider = spider;
            this.host = host;
        }
    }

    private PythonCatalog() {
    }

    static synchronized Spider spider(String id, String api, String ext, String siteKey) throws Exception {
        Entry cached = SPIDERS.get(id);
        if (cached != null) {
            SITE_KEYS.put(siteKey, id);
            return cached.spider;
        }
        Context context = Runtime.context();
        DiagLog.step(context, "python", "准备加载 Python 站源 api=" + api + " key=" + siteKey + " extLen=" + (ext == null ? 0 : ext.length()));
        // 用户可能刚装完 Python 模块就点了“重新识别”，先刷新安装状态缓存。
        try {
            RuntimeModule.refresh();
        } catch (Throwable ignored) {
        }
        if (!RuntimeModule.PYTHON.isInstalled()) {
            throw new IllegalStateException("Python 运行模块未安装：请打开「管理播放源」点「安装 Python 引擎」，装完再重新识别");
        }
        PythonRuntime runtime = RuntimeModule.PYTHON.entry(PythonRuntime.class);
        // FongMi PyLoader 的顺序：先 initialize() 启动 Chaquopy 平台，再检查模块健康状态。
        DiagLog.step(context, "python", "initialize Python 运行时");
        runtime.initialize();
        DiagLog.step(context, "python", "check Python 运行时");
        runtime.check();
        FongMiCompatHost host = new FongMiCompatHost();
        DiagLog.step(context, "python", "创建 Python spider " + api);
        Spider spider = runtime.spider(api, siteKey, host, host::getUserAgent);
        if (spider == null) throw new IllegalStateException("Python 站源初始化失败");
        spider.siteKey = siteKey;
        if (context == null) throw new IllegalStateException("运行引擎尚未就绪");
        DiagLog.step(context, "python", "解析 Python ext " + api);
        String resolvedExt = SiteExt.resolve(ext, false);
        DiagLog.step(context, "python", "调用 Python spider.init " + api);
        spider.init(context, resolvedExt);
        DiagLog.step(context, "python", "Python spider.init 完成 " + api);

        SPIDERS.put(id, new Entry(spider, host));
        SITE_KEYS.put(siteKey, id);
        if (SPIDERS.size() > MAX_LOADED) {
            Iterator<Map.Entry<String, Entry>> it = SPIDERS.entrySet().iterator();
            while (SPIDERS.size() > MAX_LOADED && it.hasNext()) {
                Map.Entry<String, Entry> eldest = it.next();
                it.remove();
                SITE_KEYS.values().removeIf(v -> v.equals(eldest.getKey()));
                try {
                    eldest.getValue().spider.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
        return spider;
    }

    static synchronized void remove(String id) {
        Entry entry = SPIDERS.remove(id);
        if (entry != null) {
            SITE_KEYS.values().removeIf(v -> v.equals(id));
            try {
                entry.spider.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 本地 /proxy?do=py&siteKey=... 的代理请求交给对应的 Python spider。 */
    static Object[] proxy(Map<String, String> params) {
        if (params == null) return null;
        Spider spider;
        synchronized (PythonCatalog.class) {
            String siteKey = params.get("siteKey");
            String id = siteKey == null ? null : SITE_KEYS.get(siteKey);
            Entry entry = id == null ? null : SPIDERS.get(id);
            spider = entry == null ? null : entry.spider;
        }
        if (spider == null) return null;
        try {
            Object[] result = spider.proxy(params);
            return result != null && result.length > 0 ? result : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}