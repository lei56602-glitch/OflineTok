package com.oflinetok.runtime;

import org.json.JSONObject;
import org.junit.Test;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

public class QuickJsHttpBridgeTest {
    private static final String SCRIPT = "https://media.example.invalid/scripts/catalog.js";

    @Test public void onlySameOriginPublicHttpsRequestsAreAllowed() {
        assertEquals("https://media.example.invalid/api/videos?page=2",
                QuickJsHttpBridge.allowedUrl(SCRIPT, "/api/videos?page=2"));
        assertEquals("https://media.example.invalid/scripts/data.json",
                QuickJsHttpBridge.allowedUrl(SCRIPT, "./data.json"));
        for (String disallowed : new String[] {
                "http://media.example.invalid/api",
                "https://other.example.invalid/api",
                "https://media.example.invalid:444/api",
                "https://user:pass@media.example.invalid/api",
                "https://media.example.invalid/api#fragment",
                "file:///etc/passwd",
                "https://127.0.0.1/admin",
                "//other.example.invalid/api",
                "/api\nX-Unsafe: 1"}) {
            assertThrows(disallowed, IllegalArgumentException.class,
                    () -> QuickJsHttpBridge.allowedUrl(SCRIPT, disallowed));
        }
        assertThrows(IllegalArgumentException.class, () ->
                QuickJsHttpBridge.allowedUrl("https://localhost/init.js", "/admin"));
    }

    @Test public void localPrivateAndCarrierGradeDestinationsAreRejected() throws Exception {
        for (String ip : new String[] {"127.0.0.1", "10.0.0.1", "192.168.2.1",
                "172.16.0.2", "100.64.0.1", "169.254.1.1", "::1", "fc00::1", "fe80::1"}) {
            assertFalse(ip, QuickJsHttpBridge.isPublicAddress(InetAddress.getByName(ip)));
        }
        assertTrue(QuickJsHttpBridge.isPublicAddress(InetAddress.getByName("1.1.1.1")));
    }

    @Test public void replyIsBoundedAndCredentialsNeverLeaveTheApp() throws Exception {
        List<Request> observed = new ArrayList<>();
        QuickJsHttpBridge transport = new QuickJsHttpBridge(SCRIPT, request -> {
            observed.add(request);
            return reply(request, 200, "{\"list\":[{\"vod_id\":\"licensed\"}]}");
        });
        JSONObject content = transport.request("/api/videos", "{}");
        assertEquals(200, content.getInt("code"));
        assertEquals("licensed", new JSONObject(content.getString("content"))
                .getJSONArray("list").getJSONObject(0).getString("vod_id"));
        assertNull(observed.get(0).header("Cookie"));
        assertNull(observed.get(0).header("Authorization"));
        assertEquals("GET", observed.get(0).method());
        JSONObject post = transport.request("/api/search",
                "{\"method\":\"POST\",\"headers\":{\"Content-Type\":\"application/json\"},\"body\":\"{\\\"q\\\":\\\"demo\\\"}\"}");
        assertEquals(200, post.getInt("code"));
        assertEquals("POST", observed.get(1).method());
        assertNotNull(observed.get(1).body());
    }

    @Test public void rejectsUnsafeHeadersMethodsAndBodies() {
        QuickJsHttpBridge client = new QuickJsHttpBridge(SCRIPT, request -> {
            throw new AssertionError("Rejected request must never reach transport");
        });
        for (String settings : new String[] {
                "{\"headers\":{\"Cookie\":\"secret=1\"}}",
                "{\"headers\":{\"Authorization\":\"Bearer token\"}}",
                "{\"headers\":{\"X-Internal\":\"foo\"}}",
                "{\"method\":\"DELETE\"}",
                "{\"method\":\"PUT\"}",
                "{\"method\":\"GET\",\"body\":\"hello\"}",
                "{\"timeout\":360000}",
                "{\"method\":\"POST\",\"body\":\"" + "x".repeat(QuickJsHttpBridge.MAX_REQUEST_BYTES+1) + "\"}"
        }) {
            assertThrows(settings, IllegalArgumentException.class,
                    () -> client.request("/api", settings));
        }
    }

    @Test public void oversizedResponsesAndRedirectsStayBounded() throws Exception {
        QuickJsHttpBridge large = new QuickJsHttpBridge(SCRIPT,
                request -> reply(request, 200, "x".repeat(QuickJsHttpBridge.MAX_RESPONSE_BYTES+1)));
        assertThrows(IllegalArgumentException.class, () -> large.request("/api", "{}"));
        AtomicInteger calls = new AtomicInteger();
        QuickJsHttpBridge redirected = new QuickJsHttpBridge(SCRIPT, request -> {
            calls.incrementAndGet();
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Redirect").header("Location", "https://other.example.invalid/private")
                    .body(ResponseBody.create("", MediaType.parse("text/plain"))).build();
        });
        JSONObject response = redirected.request("/redirect", "{}");
        assertEquals(302, response.getInt("code"));
        assertEquals(1, calls.get());
    }

    private static Response reply(Request request, int code, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("OK").header("Content-Type", "application/json")
                .body(ResponseBody.create(body, MediaType.parse("application/json"))).build();
    }
}
