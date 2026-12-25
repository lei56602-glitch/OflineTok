package com.github.catvod.crawler;
import android.content.Context;
import java.util.HashMap;
import java.util.List;
/**
 * Minimal, source-defined core lifecycle contract. Not the complete CatVod SDK.
 * Plugins requiring additional SDK helpers or native libraries must be rebuilt
 * against a matching, audited SDK before registration.
 */
public abstract class Spider implements AutoCloseable {
    public String siteKey = "";
    public void init(Context context) throws Exception {}
    public void init(Context context, String extend) throws Exception { init(context); }
    public String homeContent(boolean filter) throws Exception { return ""; }
    public String homeVideoContent() throws Exception { return ""; }
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String,String> extend) throws Exception { return ""; }
    public String detailContent(List<String> ids) throws Exception { return ""; }
    public String searchContent(String key, boolean quick) throws Exception { return ""; }
    public String searchContent(String key, boolean quick, String pg) throws Exception { return searchContent(key,quick); }
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception { return ""; }
    public void destroy() {}
    @Override public void close() { destroy(); }
}
