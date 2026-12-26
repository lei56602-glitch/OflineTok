package com.oflinetok.runtime;

import com.github.catvod.crawler.Spider;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import static org.junit.Assert.*;

/** Verify CatVod method parameters and bounded FongMi catalogue fallback. */
public class RuntimeCompatibilityTest {
    static final class SampleSpider extends Spider {
        final List<String> categories=new ArrayList<>();
        List<String> lastVipFlags=new ArrayList<>();
        @Override public String homeContent(boolean filter) {
            return "{\"class\":[{\"type_id\":\"empty\",\"type_name\":\"热门\"},{\"type_id\":\"short\",\"type_name\":\"短剧\"},{\"type_id\":\"extra\",\"type_name\":\"备用\"}]}";
        }
        @Override public String homeVideoContent() {
            throw new IllegalStateException("home videos not supported");
        }
        @Override public String categoryContent(String id,String pg,boolean filter,HashMap<String,String> extend) {
            categories.add(id+"-"+pg);
            if(id.equals("short"))return "{\"list\":[{\"vod_id\":\"one\",\"vod_name\":\"短剧样例\"}]}";
            return "{\"list\":[]}";
        }
        @Override public String playerContent(String flag,String id,List<String> flags) {
            lastVipFlags=new ArrayList<>(flags);
            return "{\"parse\":0,\"url\":\"https://media.example.invalid/a.m3u8\"}";
        }
    }
    @Test public void emptyFirstCategoryFallsBackToWorkingSecondCategory() throws Exception {
        SampleSpider spider=new SampleSpider();
        JSONObject result=RuntimeProtocol.catalog(spider,1,"","");
        assertEquals("one",result.getJSONArray("list").getJSONObject(0).getString("vod_id"));
        assertEquals(3,result.getJSONArray("class").length());
        assertEquals("short",result.getString("_xiaoliFallbackCategory"));
        assertEquals(List.of("empty-1","short-1"),spider.categories);
    }
    @Test public void laterPageDoesNotSkipAcrossUnrelatedCategories() throws Exception {
        SampleSpider spider=new SampleSpider();
        JSONObject result=RuntimeProtocol.catalog(spider,2,"","");
        assertEquals(0,result.getJSONArray("list").length());
        assertEquals(List.of("empty-2"),spider.categories);
    }
    @Test public void explicitSelectedCategoryKeepsPaginationInSameGroup() throws Exception {
        SampleSpider spider=new SampleSpider();
        JSONObject next=RuntimeProtocol.catalog(spider,2,"short","");
        assertEquals("one",next.getJSONArray("list").getJSONObject(0).getString("vod_id"));
        assertEquals(List.of("short-2"),spider.categories);
    }
    @Test public void forwardsVipFlagsWithoutChangingVideoUrl() throws Exception {
        SampleSpider spider=new SampleSpider();
        List<String> flags=List.of("qq","iqiyi","youku");
        JSONObject player=RuntimeProtocol.playerJar(spider,"主线","episode-one",flags);
        assertEquals(flags,spider.lastVipFlags);
        assertEquals("https://media.example.invalid/a.m3u8",player.getString("url"));
        RuntimeProtocol.player(spider,"主线","episode-one",flags);
        assertEquals(flags,spider.lastVipFlags);
    }
}
