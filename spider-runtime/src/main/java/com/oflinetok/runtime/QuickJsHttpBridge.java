package com.oflinetok.runtime;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Deliberately limited, same-origin JSON/text transport for trusted QuickJS sources.
 * No browser cookies, Android files, redirects, private networks, arbitrary headers
 * or cross-origin access. This is NOT FongMi's unrestricted asynchronous net API.
 */
final class QuickJsHttpBridge {
    static final int MAX_RESPONSE_BYTES = 512 * 1024;
    static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final int MAX_URL_LENGTH = 4096;

    interface Transport {
        Response execute(Request request) throws IOException;
    }

    private static final Dns PUBLIC_DNS = hostname -> {
        List<InetAddress> addresses = Dns.SYSTEM.lookup(hostname);
        if (addresses.isEmpty()) throw new UnknownHostException("No DNS address");
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                throw new UnknownHostException("Private or reserved destination blocked");
            }
        }
        return addresses;
    };

    /** The script downloader uses the same DNS guard as runtime HTTP requests. */
    static Dns publicDns() {
        return PUBLIC_DNS;
    }

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .dns(PUBLIC_DNS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();

    private final HttpUrl origin;
    private final Transport transport;

    QuickJsHttpBridge(String scriptUrl) {
        this(scriptUrl, request -> CLIENT.newCall(request).execute());
    }

    /** Inject a transport for deterministic, network-free policy tests. */
    QuickJsHttpBridge(String scriptUrl, Transport transport) {
        String checked = QuickJsScriptPolicy.url(scriptUrl);
        origin = HttpUrl.get(checked);
        this.transport = transport;
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) return false;
        byte[] ip = address.getAddress();
        if (address instanceof Inet4Address) {
            int a = ip[0] & 255, b = ip[1] & 255, c = ip[2] & 255;
            return a != 0 && a != 10 && a != 127
                    && !(a == 100 && b >= 64 && b <= 127)  // carrier-grade NAT
                    && !(a == 169 && b == 254)             // link local
                    && !(a == 172 && b >= 16 && b <= 31)
                    && !(a == 192 && b == 168)
                    && !(a == 192 && b == 0 && c == 0)
                    && !(a == 198 && (b == 18 || b == 19))
                    && a < 224;                              // multicast / reserved
        }
        // IPv6 unique-local, mapped and link-local are already covered by
        // InetAddress checks above; additional IPv6 ranges cannot reach the app.
        return ip.length == 16 && (ip[0] & 0xfe) != 0xfc;
    }

    static String allowedUrl(String scriptUrl, String candidate) {
        String script = QuickJsScriptPolicy.url(scriptUrl);
        HttpUrl root = HttpUrl.get(script);
        if (candidate == null || candidate.isBlank() || candidate.length() > MAX_URL_LENGTH
                || candidate.chars().anyMatch(ch -> ch <= 32 || ch == 127 || ch == '\\')) {
            throw new IllegalArgumentException("JS 网络地址无效");
        }
        HttpUrl url = root.resolve(candidate);
        if (url == null || !url.isHttps()
                || !url.host().equalsIgnoreCase(root.host()) || url.port() != root.port()
                || !url.username().isEmpty() || !url.password().isEmpty()
                || url.fragment() != null || !hostAllowed(url.host())) {
            throw new IllegalArgumentException("JS 请求仅允许原站点的公网 HTTPS 地址");
        }
        return url.toString();
    }

    private static boolean hostAllowed(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.equals("localhost") || lower.endsWith(".localhost")
                || lower.endsWith(".local") || lower.endsWith(".internal")) return false;
        if (host.indexOf(':') >= 0 || host.matches("[0-9.]+")) {
            try { return isPublicAddress(InetAddress.getByName(host)); }
            catch (Exception error) { return false; }
        }
        return true;
    }

    JSONObject request(String address, String jsonOptions) throws Exception {
        String url = allowedUrl(origin.toString(), address);
        JSONObject settings = jsonOptions == null || jsonOptions.isBlank()
                ? new JSONObject() : new JSONObject(jsonOptions);
        if (settings.length() > 3) throw new IllegalArgumentException("JS 请求参数过多");
        for (java.util.Iterator<String> keys = settings.keys(); keys.hasNext(); ) {
            if (!List.of("method", "body", "headers").contains(keys.next())) {
                throw new IllegalArgumentException("JS 网络选项不受支持");
            }
        }
        String method = settings.optString("method", "GET").toUpperCase(Locale.ROOT);
        if (!method.equals("GET") && !method.equals("POST")) {
            throw new IllegalArgumentException("JS 网络仅支持 GET 或 POST");
        }
        String body = settings.has("body") ? settings.optString("body") : "";
        if (!method.equals("POST") && settings.has("body")) {
            throw new IllegalArgumentException("GET 请求不能包含请求体");
        }
        if (body.getBytes(StandardCharsets.UTF_8).length > MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("JS 请求体过大");
        }

        JSONObject headers = settings.optJSONObject("headers");
        if (settings.has("headers") && headers == null) {
            throw new IllegalArgumentException("JS 请求头必须是对象");
        }
        String accept = "application/json, text/plain";
        String contentType = "application/json; charset=utf-8";
        if (headers != null) {
            for (java.util.Iterator<String> keys = headers.keys(); keys.hasNext(); ) {
                String key = keys.next();
                if (!key.equalsIgnoreCase("Accept") && !key.equalsIgnoreCase("Content-Type")) {
                    throw new IllegalArgumentException("JS 不允许使用 Cookie、Authorization 或自定义请求头");
                }
                String value = headers.optString(key);
                if (value.length() > 160 || value.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
                    throw new IllegalArgumentException("JS 请求头内容无效");
                }
                if (key.equalsIgnoreCase("Accept")) accept = value;
                else contentType = value;
            }
        }
        if (!contentType.toLowerCase(Locale.ROOT).startsWith("application/json")
                && !contentType.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")
                && !contentType.toLowerCase(Locale.ROOT).startsWith("text/plain")) {
            throw new IllegalArgumentException("JS POST 仅允许文本或表单数据");
        }

        Request.Builder builder = new Request.Builder().url(url)
                .header("Accept", accept)
                .header("User-Agent", "XiaoLiVideo/3.0 (QuickJS)");
        if (method.equals("POST")) {
            builder.post(RequestBody.create(body, MediaType.parse(contentType)));
        }
        try (Response response = transport.execute(builder.build())) {
            ResponseBody responseBody = response.body();
            if (responseBody != null && responseBody.contentLength() > MAX_RESPONSE_BYTES) {
                throw new IllegalArgumentException("JS 网络响应超过 512 KiB");
            }
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            if (responseBody != null) try (InputStream stream = responseBody.byteStream()) {
                byte[] buffer = new byte[8192];
                for (int read; (read = stream.read(buffer)) != -1; ) {
                    if (data.size() + read > MAX_RESPONSE_BYTES) {
                        throw new IllegalArgumentException("JS 网络响应超过 512 KiB");
                    }
                    data.write(buffer, 0, read);
                }
            }
            return new JSONObject().put("code", response.code())
                    .put("headers", new JSONObject().put("Content-Type",
                            response.header("Content-Type", "")))
                    .put("content", data.toString(StandardCharsets.UTF_8.name()))
                    .put("error", "");
        }
    }
}
