package com.oflinetok.runtime;
import org.junit.Test;
import static org.junit.Assert.*;
import org.json.*;
import java.util.*;

public class RuntimeProtocolTest {
    @Test public void fullCatalogueLifecycle() throws Exception {
        DirectCatalogSpider spider=new DirectCatalogSpider("我的样片","https://example.invalid/my.mp4","https://example.invalid/cover.webp");
        JSONObject home=RuntimeProtocol.catalog(spider,1,"","");
        assertEquals("电影",home.getJSONArray("class").getJSONObject(0).getString("type_name"));
        assertEquals("https://example.invalid/cover.webp",home.getJSONArray("list").getJSONObject(0).getString("vod_pic"));
        assertEquals(1,RuntimeProtocol.catalog(spider,1,"own","").getJSONArray("list").length());
        assertEquals(0,RuntimeProtocol.catalog(spider,1,"","没有匹配").getJSONArray("list").length());
        assertEquals("播放$stream",RuntimeProtocol.detail(spider,"media").getJSONArray("list").getJSONObject(0).getString("vod_play_url"));
        JSONObject stream=RuntimeProtocol.play(spider,"自有媒体","stream");
        assertEquals(0,stream.getInt("parse"));
        assertEquals("https://example.invalid/my.mp4",stream.getString("url"));
    }
    @Test public void emptyHomeUsesCategory() throws Exception {
        com.github.catvod.crawler.Spider s=new com.github.catvod.crawler.Spider(){
            @Override public String homeContent(boolean filter){return "{\"class\":[{\"type_id\":\"a\",\"type_name\":\"电影\"}]}";}
            @Override public String categoryContent(String tid,String pg,boolean filter,HashMap<String,String> extend){return "{\"list\":[{\"vod_id\":\"1\",\"vod_name\":\"样片\"}],\"page\":1,\"pagecount\":1}";}
        };
        JSONObject result=RuntimeProtocol.catalog(s,1,"","");
        assertEquals(1,result.getJSONArray("list").length());
        assertEquals("a",result.getJSONArray("class").getJSONObject(0).getString("type_id"));
    }
    @Test(expected=IllegalArgumentException.class) public void sizeBound() throws Exception {RuntimeProtocol.parse("x".repeat(240001));}
}
