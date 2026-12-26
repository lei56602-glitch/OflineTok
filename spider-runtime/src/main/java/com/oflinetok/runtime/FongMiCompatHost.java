package com.oflinetok.runtime;

import com.fongmi.quickjs.host.Host;
import com.github.catvod.net.Net;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Internal FongMi/CatVod-compatible network host for a single configured site.
 *
 * A Spider may call net.getCookie/setCookie or query the host's User-Agent.
 * Keep cookies isolated per registration; do not use the user's browser cookies
 * or transfer credentials to another site's runtime.
 *
 * This is NOT a JavaScript/Python interpreter or a browser-cookie bypass.
 */
final class FongMiCompatHost implements Host, Net.Cookies {
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private final String userAgent;

    FongMiCompatHost() {
        String deviceAgent = System.getProperty("http.agent", "");
        userAgent = deviceAgent == null || deviceAgent.isBlank()
                ? "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36"
                : deviceAgent;
    }

    private static URI webUri(String text) {
        try {
            URI uri = URI.create(text);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getRawUserInfo() != null) return null;
            if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) return null;
            return uri;
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    @Override
    public synchronized String getCookie(String url) {
        URI uri = webUri(url);
        if (uri == null) return "";
        try {
            Map<String, List<String>> headers = cookies.get(uri, Collections.emptyMap());
            List<String> values = headers.get("Cookie");
            return values == null ? "" : String.join("; ", values);
        } catch (Exception error) {
            return "";
        }
    }

    @Override
    public synchronized boolean setCookie(String url, String cookie) {
        URI uri = webUri(url);
        if (uri == null || cookie == null || cookie.isBlank() || cookie.indexOf('\r') >= 0 || cookie.indexOf('\n') >= 0) return false;
        try {
            cookies.put(uri, Collections.singletonMap("Set-Cookie", Collections.singletonList(cookie)));
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    @Override
    public String getUserAgent() {
        return userAgent;
    }
}
