package com.oflinetok.runtime;

import android.content.Context;

import com.github.catvod.Runtime;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.runtime.NodeRuntimeApi;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.RuntimeModule;
import com.google.gson.JsonObject;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * FongMi Node.js 运行时站源（配置里的 {@code "api": "node:..."}）。
 *
 * <p>与 Python 站源一样，Node.js 解释器不在本 APK 里，而是 FongMi 的外部运行时模块
 * {@code com.fongmi.runtime.nodejs}（已用小李视频发布密钥重新签名）。宿主只负责：
 * 确认模块已安装且签名一致 → 通过 {@link RuntimeModule#NODEJS} 取得 {@link NodeRuntimeApi}
 * → 调 {@code create(context, callback)} 得到 Client → 用 {@code client.spider(api)} 拿站点对象。
 * NodeClient 会自行绑定 {@code com.fongmi.android.tv.api.node.NodeService}（:nodejs 进程）并
 * 启动 Node 子进程；本类只做缓存与回调转发，站源数据的请求/解析全部由模块完成。
 */
final class NodeCatalog implements NodeRuntimeApi.Callback {

    private static final String SUCCESS_RESPONSE = "{\"success\":true,\"code\":0}";
    private static final String FAILURE_RESPONSE = "{\"success\":false,\"code\":-1}";
    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0.0.0 Mobile Safari/537.36";
    private static final int MAX_LOADED = 8;

    private static NodeCatalog instance;

    private final LinkedHashMap<String, Spider> spiders = new LinkedHashMap<>(8, 0.75f, true);
    /** siteKey → registration id，本地 /proxy?siteKey=... 用它找回 spider 做代理。 */
    private final LinkedHashMap<String, String> siteKeys = new LinkedHashMap<>(16, 0.75f, true);
    private NodeRuntimeApi.Client client;

    private NodeCatalog() {
    }

    static synchronized NodeCatalog get() {
        if (instance == null) instance = new NodeCatalog();
        return instance;
    }

    private synchronized NodeRuntimeApi.Client client() throws Exception {
        if (client != null) return client;
        // 用户可能刚装完 Node.js 模块就点了“重新识别”，先刷新安装状态缓存。
        try {
            RuntimeModule.refresh();
        } catch (Throwable ignored) {
        }
        if (!RuntimeModule.NODEJS.isInstalled()) {
            throw new IllegalStateException("Node.js 运行模块未安装：请打开「管理播放源」点「安装 Node.js 引擎」，装完再重新识别");
        }
        Context context = Runtime.context();
        if (context == null) throw new IllegalStateException("运行引擎尚未就绪");
        NodeRuntimeApi runtime = RuntimeModule.NODEJS.entry(NodeRuntimeApi.class);
        client = runtime.create(context, this);
        return client;
    }

    synchronized Spider spider(String id, String api, String siteKey) throws Exception {
        Spider cached = spiders.get(id);
        if (cached != null) {
            siteKeys.put(siteKey, id);
            return cached;
        }
        Spider spider = client().spider(api);
        if (spider == null) throw new IllegalStateException("Node.js 站源初始化失败");
        spider.siteKey = siteKey;
        spiders.put(id, spider);
        siteKeys.put(siteKey, id);
        if (spiders.size() > MAX_LOADED) {
            Iterator<Map.Entry<String, Spider>> it = spiders.entrySet().iterator();
            while (spiders.size() > MAX_LOADED && it.hasNext()) {
                Map.Entry<String, Spider> eldest = it.next();
                it.remove();
                siteKeys.values().removeIf(v -> v.equals(eldest.getKey()));
                try {
                    eldest.getValue().destroy();
                } catch (Throwable ignored) {
                }
            }
        }
        return spider;
    }

    synchronized void remove(String id) {
        Spider spider = spiders.remove(id);
        siteKeys.values().removeIf(v -> v.equals(id));
        if (spider != null) {
            try {
                spider.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 本地 /proxy?siteKey=... 的代理请求交给对应的 Node.js spider。 */
    Object[] proxy(Map<String, String> params) {
        if (params == null) return null;
        Spider spider;
        synchronized (this) {
            String siteKey = params.get("siteKey");
            String id = siteKey == null ? null : siteKeys.get(siteKey);
            spider = id == null ? null : spiders.get(id);
        }
        if (spider == null) return null;
        try {
            Object[] result = spider.proxy(params);
            return result != null && result.length > 0 ? result : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void onPlayInfo(String flag, String id) {
        SpiderDebug.log("NodeRuntime", "playInfo flag=%s id=%s", flag, id);
    }

    /**
     * Node 脚本通过桥接端口发给宿主的消息。:catalog 进程没有界面也没有 WebView，
     * 因此只处理不依赖界面的能力：提示写日志、返回固定 UA、Cookie 留空；
     * 弹窗/网页打开/弹幕等界面动作返回失败，与 FongMi 中对应能力不可用时的返回值一致。
     */
    @Override
    public String onMessage(String action, JsonObject options) {
        try {
            if (action == null) return FAILURE_RESPONSE;
            switch (action) {
                case "toast": {
                    String message = Json.safeString(options, "message");
                    if (!message.isEmpty()) SpiderDebug.log("NodeRuntime", "%s", message);
                    return SUCCESS_RESPONSE;
                }
                case "getUserAgent":
                    return new JSONObject(SUCCESS_RESPONSE).put("ua", DEFAULT_UA).toString();
                case "getCookie":
                    return new JSONObject(SUCCESS_RESPONSE).put("cookie", "").toString();
                default:
                    return FAILURE_RESPONSE;
            }
        } catch (Throwable e) {
            return FAILURE_RESPONSE;
        }
    }
}