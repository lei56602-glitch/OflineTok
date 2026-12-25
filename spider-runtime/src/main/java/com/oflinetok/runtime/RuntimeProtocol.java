package com.oflinetok.runtime;
import com.github.catvod.crawler.Spider;
import org.json.*;
import java.util.*;
final class RuntimeProtocol {
    static final int MAX_RESULT = 240_000; // Binder has a shared 1 MiB transaction buffer.
    static JSONObject parse(String raw) throws JSONException {
        if(raw==null||raw.length()>MAX_RESULT) throw new IllegalArgumentException("catalog size");
        if(raw.trim().isEmpty()) return new JSONObject();
        return new JSONObject(raw);
    }
    static JSONObject catalog(Spider spider,int page,String category,String query) throws Exception {
        JSONObject result;
        if(!query.isEmpty()) result=parse(spider.searchContent(query,false,Integer.toString(page)));
        else if(!category.isEmpty()) result=parse(spider.categoryContent(category,Integer.toString(page),false,new HashMap<>()));
        else {
            JSONObject home=parse(spider.homeContent(false));
            JSONArray classes=home.optJSONArray("class");
            JSONArray first=home.optJSONArray("list");
            if(page==1 && (first==null||first.length()==0)){
                JSONObject video=parse(spider.homeVideoContent());
                first=video.optJSONArray("list");
                if(first!=null) home.put("list",first);
            }
            if((first==null||first.length()==0||page>1)&&classes!=null&&classes.length()>0){
                JSONObject entry=classes.optJSONObject(0);
                if(entry!=null) {
                    result=parse(spider.categoryContent(entry.optString("type_id"),Integer.toString(page),false,new HashMap<>()));
                    if(!result.has("class")) result.put("class",classes);
                    return result;
                }
            }
            return home;
        }
        return result;
    }
    static JSONObject detail(Spider spider,String id) throws Exception {return parse(spider.detailContent(Collections.singletonList(id)));}
    static JSONObject play(Spider spider,String flag,String id) throws Exception {return parse(spider.playerContent(flag,id,Collections.emptyList()));}
}
