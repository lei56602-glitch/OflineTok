package com.github.catvod.crawler;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.util.Base64;

import com.github.catvod.Proxy;
import com.github.catvod.net.OkHttp;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import okhttp3.FormBody;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * TVBoxOSC/TVBoxOS 风格插件要求的宿主能力对象：jars built against TVBox's catvod call
 * {@code Spider.initApi(SpiderApi)} and then use {@code log/getPort/getAddress/multiReq/webParse}.
 * FongMi 的 Spider 基类没有这套 API，所以只带 FongMi 兼容层的运行时加载这类插件会在 initApi
 * 处失败（NoClassDefFoundError / NoSuchMethodError）。这里按 TVBoxOS 的公开接口补齐最小实现：
 * - getPort/getAddress 复用运行时内已经启动的本地 /proxy 服务；
 * - log 转给 SpiderDebug；
 * - multiReq 用 OkHttp 并发执行 {url, method, headers, data, postType} 批量请求；
 * - webParse 生成 proxy://webparse 形式的结果，交给宿主嗅探链处理；
 * - getScreenOrientation 在无界面进程里回退为横屏。
 */
public class SpiderApi {

    private static final int MAX_THREADS = 6;

    /** 本地代理服务根地址，例如 http://127.0.0.1:9978/。 */
    public String getAddress(boolean local) {
        int port = Proxy.getPort();
        if (port <= 0) return "";
        return "http://127.0.0.1:" + port + "/";
    }

    public String getPort() {
        int port = Proxy.getPort();
        return port <= 0 ? "" : String.valueOf(port);
    }

    public void log(String msg) {
        SpiderDebug.log(msg);
    }

    public int getScreenOrientation() {
        try {
            Context context = com.github.catvod.Runtime.context();
            if (context == null) return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
            int orientation = context.getResources().getConfiguration().orientation;
            return orientation == Configuration.ORIENTATION_PORTRAIT
                    ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        } catch (Throwable ignored) {
            return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        }
    }

    /** 并发批量请求，结果顺序与输入一致；每项 {url, method, headers, data, postType}。单项失败返回空串。 */
    public String multiReq(JsonArray array) {
        if (array == null || array.size() == 0) return "[]";
        ExecutorService executor = Executors.newFixedThreadPool(Math.min(array.size(), MAX_THREADS));
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (JsonElement element : array) {
                if (element == null || !element.isJsonObject()) {
                    futures.add(null);
                    continue;
                }
                JsonObject obj = element.getAsJsonObject();
                futures.add(executor.submit(() -> request(obj)));
            }
            JsonArray result = new JsonArray();
            for (Future<String> future : futures) {
                String text = "";
                if (future != null) {
                    try {
                        text = future.get();
                    } catch (Throwable ignored) {
                        text = "";
                    }
                }
                result.add(toResult(text));
            }
            return result.toString();
        } finally {
            executor.shutdownNow();
        }
    }

    /** 交给宿主的网页解析标记；TVBox 用它表示“这个网页需要宿主嗅探”。 */
    public String webParse(String url, String flag) {
        if (url == null || url.isEmpty()) return "";
        String encoded = Base64.encodeToString(url.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return "proxy://webparse?flag=" + (flag == null ? "" : flag) + "&url=" + encoded;
    }

    private static String request(JsonObject obj) {
        try {
            String url = string(obj, "url");
            if (url.isEmpty()) return "";
            Request.Builder builder = new Request.Builder().url(url).headers(headers(obj.get("headers")));
            if ("POST".equalsIgnoreCase(string(obj, "method"))) builder.post(body(obj));
            try (Response response = OkHttp.client().newCall(builder.build()).execute()) {
                return response.body() == null ? "" : response.body().string();
            }
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static JsonElement toResult(String text) {
        if (text == null) return new JsonPrimitive("");
        String trim = text.trim();
        if (trim.startsWith("{") || trim.startsWith("[")) {
            try {
                return JsonParser.parseString(trim);
            } catch (Throwable ignored) {
            }
        }
        return new JsonPrimitive(text);
    }

    private static RequestBody body(JsonObject obj) {
        JsonElement data = obj.get("data");
        if (data == null || data.isJsonNull()) return RequestBody.create(new byte[0], (MediaType) null);
        if ("form".equalsIgnoreCase(string(obj, "postType")) && data.isJsonObject()) {
            FormBody.Builder builder = new FormBody.Builder();
            for (Map.Entry<String, JsonElement> entry : data.getAsJsonObject().entrySet()) {
                JsonElement value = entry.getValue();
                builder.add(entry.getKey(), value != null && value.isJsonPrimitive() ? value.getAsString() : String.valueOf(value));
            }
            return builder.build();
        }
        String text = data.isJsonPrimitive() ? data.getAsString() : data.toString();
        MediaType type = data.isJsonPrimitive() ? null : MediaType.parse("application/json; charset=utf-8");
        return RequestBody.create(text, type);
    }

    private static Headers headers(JsonElement element) {
        Headers.Builder builder = new Headers.Builder();
        if (element == null || !element.isJsonObject()) return builder.build();
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            try {
                JsonElement value = entry.getValue();
                builder.add(entry.getKey(), value != null && value.isJsonPrimitive() ? value.getAsString() : String.valueOf(value));
            } catch (Throwable ignored) {
                // 单个非法请求头只跳过该条
            }
        }
        return builder.build();
    }

    private static String string(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        if (element == null || element.isJsonNull()) return "";
        return element.isJsonPrimitive() ? element.getAsString() : element.toString();
    }
}
