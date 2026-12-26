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
            JSONObject home=parse(spider.homeContent(true));
            JSONArray classes=home.optJSONArray("class");
            JSONArray first=home.optJSONArray("list");
            if(page==1 && (first==null||first.length()==0)){
                // Many CSP spiders only support categoryContent; a failed home-video
                // call must not prevent fallback to an available category.
                try {
                    JSONObject video=parse(spider.homeVideoContent());
                    first=video.optJSONArray("list");
                    if(first!=null) home.put("list",first);
                }catch(Exception ignored){
                    // Keep home categories and try a bounded number of groups.
                }
            }
            if((first==null||first.length()==0||page>1)&&classes!=null&&classes.length()>0){
                JSONObject empty=null;
                // TVBox site feeds may advertise a first empty category (e.g. 热门).
                // Try at most three on the first page; later pages stay in the
                // requested first category and never scan unrelated groups.
                int tries=page==1?Math.min(3,classes.length()):1;
                for(int i=0;i<tries;i++){
                    JSONObject entry=classes.optJSONObject(i);
                    if(entry==null||entry.optString("type_id").isBlank())continue;
                    try {
                        result=parse(spider.categoryContent(entry.optString("type_id"),Integer.toString(page),false,new HashMap<>()));
                        if(!result.has("class")) result.put("class",classes);
                        JSONArray rows=result.optJSONArray("list");
                        if(rows!=null&&rows.length()>0) {
                            // Tell the Android catalog which category actually provided
                            // the default page, so page 2 never jumps back to an empty one.
                            result.put("_xiaoliFallbackCategory",entry.optString("type_id"));
                            return result;
                        }
                        if(empty==null) empty=result;
                    }catch(Exception ignored){
                        // One unsupported group should not hide later working ones.
                    }
                }
                if(empty!=null) return empty;
            }
            return home;
        }
        return result;
    }
    static JSONObject detail(Spider spider,String id) throws Exception {return parse(spider.detailContent(Collections.singletonList(id)));}
    static JSONObject play(Spider spider,String flag,String id) throws Exception {return parse(spider.playerContent(flag,id,Collections.emptyList()));}
    /** TVBoxOSC playerContent: keep parse/jx/header for the app-side parse chain. */
    static JSONObject player(Spider spider,String flag,String id) throws Exception {return player(spider,flag,id,Collections.emptyList());}
    static JSONObject player(Spider spider,String flag,String id,List<String> vipFlags) throws Exception {
        return sanitizePlayer(parse(spider.playerContent(flag,id,vipFlags)));
    }
    /** TVBox spider playerContent: forward VIP flags used by some source-specific parsers. */
    static JSONObject playerJar(Spider spider,String flag,String id) throws Exception {return playerJar(spider,flag,id,Collections.emptyList());}
    static JSONObject playerJar(Spider spider,String flag,String id,List<String> vipFlags) throws Exception {
        JSONObject raw=parse(spider.playerContent(flag,id,vipFlags));
        Object url=raw.opt("url");
        if(url instanceof String){if(((String)url).length()>16384)throw new IllegalArgumentException("player url");}
        else if(url instanceof JSONArray){
            JSONArray array=(JSONArray)url;
            if(array.length()>64)throw new IllegalArgumentException("player url");
            for(int i=0;i<array.length();i++)if(array.optString(i,"").length()>16384)throw new IllegalArgumentException("player url");
        }
        return raw;
    }
    static JSONObject sanitizePlayer(JSONObject raw) throws JSONException {
        Object url=raw.opt("url");
        if(url instanceof String){
            String value=((String)url).trim();
            if(value.startsWith("video://")){raw.put("parse",1);value=value.substring(8);}
            if(!(value.startsWith("https://")||value.startsWith("http://"))||value.length()>8192)throw new IllegalArgumentException("player url");
            raw.put("url",value);
        } else if(url instanceof JSONArray){
            JSONArray source=(JSONArray)url,clean=new JSONArray();
            boolean media=false;
            for(int i=0;i<source.length();i++){
                String value=source.optString(i,"").trim();
                if(value.startsWith("video://")){raw.put("parse",1);value=value.substring(8);}
                if(value.isEmpty()||value.length()>8192)throw new IllegalArgumentException("player url");
                if(value.contains("://")&&!(value.startsWith("https://")||value.startsWith("http://")))throw new IllegalArgumentException("player url");
                if(value.startsWith("https://")||value.startsWith("http://"))media=true;
                clean.put(value);
            }
            if(!media)throw new IllegalArgumentException("player url");
            raw.put("url",clean);
        } else throw new IllegalArgumentException("player url");
        return raw;
    }
}
