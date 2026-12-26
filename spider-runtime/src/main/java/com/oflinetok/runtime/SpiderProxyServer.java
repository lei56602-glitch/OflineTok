package com.oflinetok.runtime;

import android.content.Context;

import com.github.catvod.Proxy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

/**
 * Loopback HTTP bridge that mirrors FongMi/TV's built-in server for spider proxy requests.
 * Plugins return {@code http://127.0.0.1:<port>/proxy?do=jar&siteKey=...} URLs for streams and
 * images that need a Referer/headers or decryption; the player simply opens that local URL.
 */
final class SpiderProxyServer extends NanoHTTPD {
    private static final int START_PORT = 9978;
    private static final int END_PORT = 9999;
    private static volatile SpiderProxyServer instance;
    private static Context appContext;

    private SpiderProxyServer(int port) {
        super("127.0.0.1", port);
    }

    static synchronized void startOnce(Context context) {
        appContext = context.getApplicationContext();
        if (instance != null) return;
        for (int port = START_PORT; port < END_PORT; port++) {
            SpiderProxyServer server = new SpiderProxyServer(port);
            try {
                server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
                instance = server;
                Proxy.set(port);
                return;
            } catch (Throwable e) {
                try {
                    server.stop();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if (uri == null || !uri.startsWith("/proxy")) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found");
        }
        try {
            Map<String, String> params = new HashMap<>();
            params.putAll(session.getParms());
            // Never let arbitrary HTTP headers override the proxy's station identity.
            session.getHeaders().forEach((key, value) -> {
                if (!key.equalsIgnoreCase("siteKey")) params.putIfAbsent(key, value);
            });
            if (session.getMethod() == Method.POST) {
                Map<String, String> files = new HashMap<>();
                try {
                    session.parseBody(files);
                    params.putAll(files);
                } catch (Throwable ignored) {
                }
            }
            String siteKey = params.get("siteKey");
            if (siteKey != null && appContext != null) ensureSite(siteKey);
            Object[] result = JarCatalog.proxy(params);
            return createResponse(result);
        } catch (Throwable e) {
            return error(e);
        }
    }

    private static void ensureSite(String siteKey) {
        // CatalogProvider owns the registration store; it is created before the server starts.
        CatalogProvider provider = CatalogProvider.instance();
        if (provider != null) provider.ensureProxySite(siteKey);
    }

    private static Response createResponse(Object[] result) {
        if (result == null || result.length == 0) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Invalid proxy response");
        }
        if (result[0] instanceof Response response) return response;
        if (result.length < 3 || !(result[2] instanceof InputStream stream)) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Invalid proxy response");
        }
        int code = result[0] instanceof Number ? ((Number) result[0]).intValue() : 500;
        String mime = result[1] == null ? "application/octet-stream" : String.valueOf(result[1]);
        Response response = NanoHTTPD.newChunkedResponse(statusOf(code), mime, stream);
        if (result.length > 3 && result[3] instanceof Map) {
            for (Object entry : ((Map<?, ?>) result[3]).entrySet()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) entry;
                String name = String.valueOf(e.getKey());
                if (name.equalsIgnoreCase("Content-Length") || name.equalsIgnoreCase("Transfer-Encoding")) continue;
                response.addHeader(name, String.valueOf(e.getValue()));
            }
        }
        return response;
    }

    private static Response.IStatus statusOf(int code) {
        Response.IStatus known = Response.Status.lookup(code);
        if (known != null) return known;
        return new Response.IStatus() {
            @Override
            public String getDescription() {
                return code + " Proxy Status";
            }

            @Override
            public int getRequestStatus() {
                return code;
            }
        };
    }

    private static Response error(Throwable e) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8", "Proxy error: " + message);
    }
}