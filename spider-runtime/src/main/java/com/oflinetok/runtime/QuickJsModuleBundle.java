package com.oflinetok.runtime;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;

/**
 * Offline-prepared dependency graph for the native QuickJS module loader.
 *
 * All source fetching finishes before entering JNI. Only same-origin HTTPS
 * modules and the local, deliberately minimal "catvod" base class are allowed.
 * Unsupported imports fail instead of reaching the Android app's permissions.
 */
final class QuickJsModuleBundle {
    static final int MAX_MODULES = 12;
    static final int MAX_TOTAL_BYTES = 1024 * 1024;
    static final int MAX_DEPTH = 6;
    static final int MODULE_FETCH_BUDGET_SECONDS = 35;

    // Intentionally minimal compatibility contract, independently written.
    // Only a bounded synchronous net.req/json is provided here. FongMi's
    // catvod:host, its asynchronous net API, stream/proxy, etc. are NOT provided.
    static final String CATVOD =
            "export const net=Object.freeze({\n"
            + "  req(url,options={}){const reply=JSON.parse(globalThis.__xiaoliNetReq(String(url),JSON.stringify(options)));return reply;},\n"
            + "  json(url,options={}){const r=this.req(url,options);if(r.error)throw new Error(r.error);if(r.code<200||r.code>=300)throw new Error('HTTP '+r.code);return JSON.parse(r.content);}\n"
            + "});\n"
            + "export class Spider {\n"
            + "  constructor(){this.net=net;}\n"
            + "  init(ext) {}\n"
            + "  homeContent(filter) { return {class:[],list:[]}; }\n"
            + "  homeVideoContent() { return {list:[]}; }\n"
            + "  categoryContent(tid,pg,filter,extend) { return {list:[]}; }\n"
            + "  detailContent(ids) { return {list:[]}; }\n"
            + "  searchContent(key,quick,page) { return {list:[]}; }\n"
            + "  playerContent(flag,id,vip) { return {parse:1,url:id}; }\n"
            + "}\nexport default {Spider,net};\n";

    private static final Pattern IMPORT_FROM = Pattern.compile(
            "(?m)^\\s*(?:import\\s+(?:[^;\\r\\n]*?\\s+from\\s+)?|"
            + "export\\s+[^;\\r\\n]*?\\s+from\\s+)(['\"])([^'\"\\r\\n]+)\\1");
    private static final Pattern DYNAMIC = Pattern.compile("\\bimport\\s*\\(|\\brequire\\s*\\(");

    interface Fetcher {
        String get(String url) throws Exception;
    }

    final String entryUrl;
    final Map<String, String> modules;

    private QuickJsModuleBundle(String url, LinkedHashMap<String,String> modules) {
        this.entryUrl = url;
        this.modules = Collections.unmodifiableMap(new LinkedHashMap<>(modules));
    }

    static boolean isModule(String text) {
        return QuickJsScriptPolicy.hasModuleSyntax(text);
    }

    static QuickJsModuleBundle prepare(String url, String source, Fetcher fetcher) throws Exception {
        String origin=QuickJsScriptPolicy.url(url);
        LinkedHashMap<String, String> sources = new LinkedHashMap<>();
        sources.put("catvod",CATVOD);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(MODULE_FETCH_BUDGET_SECONDS);
        load(origin,origin,source,fetcher,sources,0,new int[]{CATVOD.getBytes(StandardCharsets.UTF_8).length},deadline);
        return new QuickJsModuleBundle(origin,sources);
    }

    private static void load(String url,String root,String source,Fetcher fetcher,
            LinkedHashMap<String,String> sources,int depth,int[] bytes,long deadline) throws Exception {
        if(System.nanoTime()-deadline>=0)throw new IllegalStateException("JS 模块下载总时间超限");
        if(depth>MAX_DEPTH)throw new IllegalArgumentException("JS 模块依赖层级过深");
        if(sources.containsKey(url))return;
        source=QuickJsScriptPolicy.text(source);
        int length=source.getBytes(StandardCharsets.UTF_8).length;
        if(length>MAX_TOTAL_BYTES-bytes[0] || sources.size()>=MAX_MODULES+1) {
            throw new IllegalArgumentException("JS 模块依赖超出总量限制");
        }
        if(DYNAMIC.matcher(source).find()) {
            throw new IllegalArgumentException("当前 QuickJS 不支持动态 import() 或 require()");
        }
        // Mark before following imports to safely terminate cyclic dependencies.
        bytes[0]+=length;
        sources.put(url,source);
        Matcher match=IMPORT_FROM.matcher(source);
        while(match.find()){
            String name=match.group(2);
            String dependency=resolve(root,url,name);
            if(!"catvod".equals(dependency)&&!sources.containsKey(dependency)) {
                String loaded=fetcher.get(dependency);
                if(System.nanoTime()-deadline>=0)throw new IllegalStateException("JS 模块下载总时间超限");
                load(dependency,root,loaded,fetcher,sources,depth+1,bytes,deadline);
            }
        }
    }

    static String resolve(String root,String base,String name){
        if("catvod".equals(name))return name;
        if(name==null||name.isBlank()||name.length()>2048||name.startsWith("catvod:")) {
            throw new IllegalArgumentException("JS 站源要求尚未支持的 CatVod 宿主模块: "+name);
        }
        // Never allow a script to ask for a local file, Android content URI,
        // arbitrary host, insecure protocol or another package.
        if(!name.startsWith("./")&&!name.startsWith("../")&&!name.startsWith("https://")) {
            throw new IllegalArgumentException("JS 模块只允许相对 HTTPS 地址或 catvod 基础模块");
        }
        HttpUrl rootUrl=HttpUrl.parse(QuickJsScriptPolicy.url(root));
        HttpUrl baseUrl=HttpUrl.parse(QuickJsScriptPolicy.url(base));
        HttpUrl target=baseUrl==null?null:baseUrl.resolve(name);
        if(rootUrl==null||target==null||!target.isHttps()
                ||!rootUrl.host().equalsIgnoreCase(target.host())||rootUrl.port()!=target.port()
                ||!target.username().isBlank()||!target.password().isBlank()) {
            throw new IllegalArgumentException("JS 模块不得跨站或降级网络协议");
        }
        return QuickJsScriptPolicy.url(target.toString());
    }
}
