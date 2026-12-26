package com.oflinetok.runtime;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.quickjs.utils.Module;
import com.github.catvod.Runtime;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.*;

/** Native Android smoke test: run this on an ARM device/emulator to verify actual JNI execution. */
@RunWith(AndroidJUnit4.class)
public final class QuickJsNativeSmokeTest {

    @Before public void setUp() {
        Runtime.set(InstrumentationRegistry.getInstrumentation().getTargetContext());
    }

    /** Serves the entry script from memory; bundled catvod/net/spider assets still load from the APK. */
    private static final class StaticModule extends Module {
        private final String api;
        private final String source;

        StaticModule(String api, String source) {
            this.api = api;
            this.source = source;
        }

        @Override public String load(String name) {
            if (api.equals(name)) return source;
            return super.load(name);
        }
    }

    @Test public void asyncModuleSpiderRunsPromiseAndFongMiHost() throws Exception {
        String url = "https://assets.example.invalid/short/main.js";
        String module = "import { Spider } from 'catvod';\n"
                + "export default class Demo extends Spider {\n"
                + "  async init(ext){ await Promise.resolve(); this.prefix=ext; }\n"
                + "  async homeContent(){ await Promise.resolve();\n"
                + "    return {class:[{type_id:'short',type_name:'短剧'}],list:[{vod_id:'one',vod_name:this.prefix+joinUrl('异步','短剧')}]};}\n"
                + "  async detailContent(ids){ return {list:[{vod_id:ids[0],vod_play_from:'官方',vod_play_url:'第一集$sample'}]};}\n"
                + "  async playerContent(flag,id,vip){ return {parse:0,url:'https://media.example.invalid/'+id+'.mp4'};}\n"
                + "}";
        QuickJsCatalog.ScriptSpider spider = new QuickJsCatalog.ScriptSpider(
                url, "演示", "esm-key", new StaticModule(url, module));
        try {
            JSONObject home = RuntimeProtocol.catalog(spider, 1, "", "");
            assertEquals("演示异步短剧", home.getJSONArray("list").getJSONObject(0).getString("vod_name"));
            assertEquals("short", home.getJSONArray("class").getJSONObject(0).getString("type_id"));
            JSONObject detail = RuntimeProtocol.detail(spider, "one");
            assertEquals("one", detail.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            JSONObject player = RuntimeProtocol.player(spider, "官方", "sample", List.of());
            assertEquals("https://media.example.invalid/sample.mp4", player.getString("url"));
        } finally {
            spider.destroy();
        }
    }

    @Test public void moduleSpiderSupportsImportFromAssetsAndRelativeDependency() throws Exception {
        String url = "https://assets.example.invalid/short/main.js";
        String module = "import { Spider } from 'catvod';\n"
                + "export default class Demo extends Spider {\n"
                + "  homeContent(){ return {class:[],list:[{vod_id:'asset',vod_name:'资产模块可用'}]}; }\n"
                + "}";
        QuickJsCatalog.ScriptSpider spider = new QuickJsCatalog.ScriptSpider(
                url, "", "asset-key", new StaticModule(url, module));
        try {
            JSONObject home = RuntimeProtocol.catalog(spider, 1, "", "");
            assertEquals("asset", home.getJSONArray("list").getJSONObject(0).getString("vod_id"));
        } finally {
            spider.destroy();
        }
    }

    @Test public void classicGlobalSpiderStillWorks() throws Exception {
        String script = "globalThis.spider={"
                + "init(ext){this.prefix=ext;},"
                + "homeContent(){return {class:[{type_id:'drama',type_name:'短剧'}],list:[{vod_id:'one',vod_name:this.prefix+'短剧'}]};},"
                + "categoryContent(tid,pg){return {page:Number(pg),pagecount:2,list:[{vod_id:tid+pg,vod_name:'演示'}]};},"
                + "detailContent(ids){return {list:[{vod_id:ids[0],vod_play_from:'官方',vod_play_url:'第一集$demo-media'}]};},"
                + "playerContent(flag,id,flags){return {parse:0,url:'https://media.example.invalid/'+id+'.mp4'};}"
                + "};";
        QuickJsCatalog.ScriptSpider spider = new QuickJsCatalog.ScriptSpider(
                "https://assets.example.invalid/sample.js", "演示", "demo-key");
        try {
            JSONObject home = RuntimeProtocol.catalog(spider, 1, "", "");
            assertEquals("one", home.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            JSONObject page = RuntimeProtocol.catalog(spider, 2, "drama", "");
            assertEquals("drama2", page.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            JSONObject player = RuntimeProtocol.player(spider, "官方", "demo-media", List.of("qq"));
            assertEquals("https://media.example.invalid/demo-media.mp4", player.getString("url"));
        } finally {
            spider.destroy();
        }
    }
}
