package com.oflinetok.runtime;

import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.json.*;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/** Real HTTP exchanges against a local test server; no third-party services used. */
public class HttpCatalogSpiderTest {
    @Test public void type4Lifecycle() throws Exception {
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody("{\"class\":[{\"type_id\":\"2\",\"type_name\":\"电影\"}],\"list\":[{\"vod_id\":\"abc\",\"vod_name\":\"自有媒体\",\"vod_pic\":\"/poster.webp\"}],\"page\":1,\"pagecount\":2}"));
            server.enqueue(new MockResponse().setBody("{\"list\":[{\"vod_id\":\"abc\",\"vod_name\":\"自有媒体\"}],\"page\":2,\"pagecount\":2}"));
            server.enqueue(new MockResponse().setBody("{\"list\":[{\"vod_id\":\"abc\",\"vod_name\":\"自有媒体\"}]}"));
            server.enqueue(new MockResponse().setBody("{\"list\":[{\"vod_id\":\"abc\",\"vod_play_from\":\"direct\",\"vod_play_url\":\"播放$opaque\"}]}"));
            server.enqueue(new MockResponse().setBody("{\"parse\":0,\"url\":\"https://example.invalid/own.mp4\"}"));
            HttpUrl base=server.url("/api");
            HttpCatalogSpider spider=new HttpCatalogSpider(base,"authorized-extension",new OkHttpClient());
            JSONObject home=RuntimeProtocol.catalog(spider,1,"","");
            assertEquals(server.url("/poster.webp").toString(),home.getJSONArray("list").getJSONObject(0).getString("vod_pic"));
            HttpUrl request=server.takeRequest().getRequestUrl();
            assertEquals("true",request.queryParameter("filter"));
            assertEquals("authorized-extension",request.queryParameter("extend"));
            assertEquals(2,RuntimeProtocol.catalog(spider,2,"2","").getInt("page"));
            request=server.takeRequest().getRequestUrl();
            assertEquals("detail",request.queryParameter("ac"));
            assertEquals("2",request.queryParameter("t"));
            assertEquals("2",request.queryParameter("pg"));
            assertEquals("{}",new String(Base64.getUrlDecoder().decode(request.queryParameter("ext")),java.nio.charset.StandardCharsets.UTF_8));
            RuntimeProtocol.catalog(spider,1,"","自有");
            assertEquals("自有",server.takeRequest().getRequestUrl().queryParameter("wd"));
            RuntimeProtocol.detail(spider,"abc");
            assertEquals("abc",server.takeRequest().getRequestUrl().queryParameter("ids"));
            assertEquals("https://example.invalid/own.mp4",RuntimeProtocol.play(spider,"direct","opaque").getString("url"));
            request=server.takeRequest().getRequestUrl();
            assertEquals("opaque",request.queryParameter("play"));
            assertEquals("direct",request.queryParameter("flag"));
        }
    }
    @Test public void longExtensionUsesPost() throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody("{\"list\":[]}"));
            HttpCatalogSpider spider=new HttpCatalogSpider(server.url("/api"),"a".repeat(1001),new OkHttpClient());
            spider.homeContent(true);
            RecordedRequest request=server.takeRequest();
            assertEquals("POST",request.getMethod());
            assertTrue(request.getBody().readUtf8().contains("extend="));
        }
    }
    @Test public void noNetworkExecutableLoading() throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody("not JSON"));
            HttpCatalogSpider spider=new HttpCatalogSpider(server.url("/api"),"",new OkHttpClient());
            try{spider.homeContent(true);fail("Non-JSON must fail");}catch(JSONException expected){}
        }
    }
}
