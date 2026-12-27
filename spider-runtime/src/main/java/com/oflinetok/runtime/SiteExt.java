package com.oflinetok.runtime;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Resolves FongMi Site.fetchExt(): a site's ext field may be a plain init text or an
 * http(s) rule URL that must be downloaded right before spider.init(). Keeping this
 * download at first-use (instead of import time) prevents a 40+ site configuration
 * from blocking the import screen on dozens of sequential network requests.
 */
final class SiteExt {
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int MAX_BYTES = 256 * 1024;
    private static final String[] USER_AGENTS = {
            "XiaoLiVideo/3.0 (TVBox-compatible)",
            "okhttp/4.12.0"
    };

    private SiteExt() {
    }

    private static final class RuleHttpException extends Exception {
        final int status;

        RuleHttpException(int status, String address) {
            super("规则文件服务器返回 HTTP " + status + "（" + shorten(address) + "）");
            this.status = status;
        }
    }

    private static String shorten(String value) {
        if (value == null) return "";
        return value.length() <= 120 ? value : value.substring(0, 120);
    }

    private static String fetch(String address, String userAgent) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        try {
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", userAgent);
            conn.setRequestProperty("Accept", "application/json,text/plain,*/*");
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) throw new RuleHttpException(status, address);
            try (InputStream input = conn.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int total = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_BYTES) throw new IllegalArgumentException("规则文件过大");
                    output.write(buffer, 0, read);
                }
                String body = output.toString(StandardCharsets.UTF_8.name()).trim();
                if (body.isEmpty()) throw new IllegalArgumentException("规则文件为空");
                return body;
            }
        } finally {
            conn.disconnect();
        }
    }

    /**
     * @param raw the raw ext field from the configuration
     * @param requireJson XBPQ needs a JSON rule object; an HTTP error must be surfaced
     *                    instead of silently passing the URL to spider.init().
     */
    static String resolve(String raw, boolean requireJson) throws Exception {
        String value = raw == null ? "" : raw.trim();
        if (!value.startsWith("http://") && !value.startsWith("https://")) return value;
        try {
            Exception failure = null;
            for (int i = 0; i < USER_AGENTS.length; i++) {
                try {
                    String body = fetch(value, USER_AGENTS[i]);
                    if (requireJson && new JSONObject(body).length() <= 0) {
                        throw new JSONException("empty");
                    }
                    return body;
                } catch (RuleHttpException e) {
                    failure = e;
                    if (e.status != 403 && e.status != 404) throw e;
                } catch (JSONException e) {
                    failure = new IllegalArgumentException("XBPQ 规则文件不是有效 JSON", e);
                    if (requireJson && i == USER_AGENTS.length - 1) throw failure;
                }
            }
            throw failure == null ? new IllegalStateException("规则文件加载失败") : failure;
        } catch (Exception e) {
            if (requireJson) {
                String detail = e.getMessage();
                if (detail == null || detail.isEmpty()) detail = "无法读取";
                if (detail.length() > 120) detail = detail.substring(0, 120);
                throw new IllegalArgumentException("XBPQ 规则文件加载失败：" + detail, e);
            }
            return value;
        }
    }
}