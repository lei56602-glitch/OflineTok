package com.oflinetok.runtime;
import com.github.catvod.crawler.Spider;
import org.json.*;
import java.util.*;
/** Real catalogue backed by a user-entered, authorized direct media URL. */
final class DirectCatalogSpider extends Spider {
    private final String title, url, cover;
    DirectCatalogSpider(String title,String url,String cover) {this.title=title;this.url=url;this.cover=cover;}
    private JSONObject row() throws JSONException {return new JSONObject().put("vod_id","media").put("vod_name",title).put("vod_pic",cover).put("type_name","电影");}
    private String listing(boolean include) throws JSONException {return new JSONObject().put("class",new JSONArray().put(new JSONObject().put("type_id","own").put("type_name","电影"))).put("list",include?new JSONArray().put(row()):new JSONArray()).put("page",1).put("pagecount",1).toString();}
    @Override public String homeContent(boolean filter) throws Exception {return listing(true);}
    @Override public String homeVideoContent() throws Exception {return listing(true);}
    @Override public String categoryContent(String tid,String pg,boolean filter,HashMap<String,String> extend) throws Exception {return listing("own".equals(tid)&&"1".equals(pg));}
    @Override public String searchContent(String key,boolean quick,String pg) throws Exception {return listing("1".equals(pg)&&title.toLowerCase(Locale.ROOT).contains(key.toLowerCase(Locale.ROOT)));}
    @Override public String detailContent(List<String> ids) throws Exception {return new JSONObject().put("list",ids.contains("media")?new JSONArray().put(row().put("vod_play_from","自有媒体").put("vod_play_url","播放$stream")):new JSONArray()).toString();}
    @Override public String playerContent(String flag,String id,List<String> vipFlags) throws Exception {
       if(!"自有媒体".equals(flag)||!"stream".equals(id)) throw new IllegalArgumentException("unknown episode");
       return new JSONObject().put("parse",0).put("url",url).toString();
    }
}
