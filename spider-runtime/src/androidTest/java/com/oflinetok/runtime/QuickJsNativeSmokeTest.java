package com.oflinetok.runtime;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.*;

/** Native Android smoke test: run this on ARM device to verify actual JNI execution. */
@RunWith(AndroidJUnit4.class)
public final class QuickJsNativeSmokeTest {
    @Test public void esModuleWithRelativeImportWorksInNativeQuickJS() throws Exception {
        String url="https://assets.example.invalid/short/main.js";
        String module="import { Spider } from 'catvod';\n"
                +"import { label } from './label.js';\n"
                +"export default class Demo extends Spider {\n"
                +"  init(ext){this.prefix=ext;}\n"
                +"  homeContent(){return {class:[{type_id:'short',type_name:'短剧'}],list:[{vod_id:'one',vod_name:this.prefix+label}]};}\n"
                +"  detailContent(ids){return {list:[{vod_id:ids[0],vod_play_from:'官方',vod_play_url:'第一集$sample'}]};}\n"
                +"  playerContent(flag,id,vip){return {parse:0,url:'https://media.example.invalid/'+id+'.mp4'};}\n"
                +"}";
        QuickJsModuleBundle prepared=QuickJsModuleBundle.prepare(
                url,module,dep->"export const label='短剧';");
        QuickJsCatalog.ScriptSpider spider=new QuickJsCatalog.ScriptSpider(
                module,url,"演示","esm-key",prepared);
        try {
            JSONObject home=RuntimeProtocol.catalog(spider,1,"","");
            assertEquals("演示短剧",home.getJSONArray("list").getJSONObject(0).getString("vod_name"));
            assertEquals("short",home.getJSONArray("class").getJSONObject(0).getString("type_id"));
            JSONObject detail=RuntimeProtocol.detail(spider,"one");
            assertEquals("one",detail.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            JSONObject player=RuntimeProtocol.player(spider,"官方","sample",List.of());
            assertEquals("https://media.example.invalid/sample.mp4",player.getString("url"));
        } finally {
            spider.destroy();
        }
    }

    @Test public void esmSpiderCanReadBoundedSameOriginJsonIntoCatalogue() throws Exception {
        String url="https://assets.example.invalid/short/main.js";
        String module="import {Spider,net} from 'catvod';\n"
                + "export default class Demo extends Spider {\n"
                + "  homeContent(){return this.net.json('/api/catalogue');}\n"
                + "}";
        QuickJsModuleBundle prepared=QuickJsModuleBundle.prepare(url,module,u->{
            throw new AssertionError("Unexpected network dependency: "+u);
        });
        QuickJsHttpBridge mock=new QuickJsHttpBridge(url,request->
                new okhttp3.Response.Builder().request(request)
                        .protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                        .header("Content-Type","application/json")
                        .body(okhttp3.ResponseBody.create(
                                "{\"class\":[],\"list\":[{\"vod_id\":\"licensed\",\"vod_name\":\"同步授权短剧\"}]}",
                                okhttp3.MediaType.parse("application/json"))).build());
        QuickJsCatalog.ScriptSpider spider=new QuickJsCatalog.ScriptSpider(
                module,url,"","http-demo",prepared,mock);
        try {
            JSONObject catalog=RuntimeProtocol.catalog(spider,1,"","");
            assertEquals("licensed",catalog.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            assertEquals("同步授权短剧",catalog.getJSONArray("list").getJSONObject(0).getString("vod_name"));
        } finally {
            spider.destroy();
        }
    }

    @Test public void nativeBridgeRejectsCrossOriginWithoutContactingTransport() throws Exception {
        String url="https://assets.example.invalid/short/main.js";
        String module="import {Spider} from 'catvod';\n"
                + "export default class Demo extends Spider {\n"
                + "  homeContent(){let result=this.net.req('https://outside.example.invalid/private');\n"
                + "    return {class:[],list:[{vod_id:'policy',vod_name:result.error?'blocked':'UNSAFE'}]};}\n"
                + "}";
        QuickJsModuleBundle bundle=QuickJsModuleBundle.prepare(url,module,u->{
            throw new AssertionError("Unexpected dependency: "+u);
        });
        QuickJsHttpBridge transport=new QuickJsHttpBridge(url,request->{
            throw new AssertionError("Denied cross-origin request reached transport");
        });
        QuickJsCatalog.ScriptSpider spider=new QuickJsCatalog.ScriptSpider(
                module,url,"","same-origin-check",bundle,transport);
        try {
            JSONObject home=RuntimeProtocol.catalog(spider,1,"","");
            assertEquals("blocked",home.getJSONArray("list")
                    .getJSONObject(0).getString("vod_name"));
        } finally {
            spider.destroy();
        }
    }

    @Test public void scriptSupportsCatalogDetailAndPlayer() throws Exception {
        String script = "globalThis.spider={"
                + "init(ext){this.prefix=ext;},"
                + "homeContent(){return {class:[{type_id:'drama',type_name:'短剧'}],list:[{vod_id:'one',vod_name:this.prefix+'短剧'}]};},"
                + "categoryContent(tid,pg){return {page:Number(pg),pagecount:2,list:[{vod_id:tid+pg,vod_name:'演示'}]};},"
                + "detailContent(ids){return {list:[{vod_id:ids[0],vod_play_from:'官方',vod_play_url:'第一集$demo-media'}]};},"
                + "playerContent(flag,id,flags){return {parse:0,url:'https://media.example.invalid/'+id+'.mp4'};}"
                + "};";
        QuickJsCatalog.ScriptSpider spider = new QuickJsCatalog.ScriptSpider(
                script,"https://assets.example.invalid/sample.js","演示","demo-key");
        try {
            JSONObject home = RuntimeProtocol.catalog(spider,1,"","");
            assertEquals("演示短剧", home.getJSONArray("list").getJSONObject(0).getString("vod_name"));
            assertEquals("drama", home.getJSONArray("class").getJSONObject(0).getString("type_id"));
            JSONObject page = RuntimeProtocol.catalog(spider,2,"drama","");
            assertEquals(2,page.getInt("page"));
            assertEquals("drama2",page.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            JSONObject detail = RuntimeProtocol.detail(spider,"one");
            assertEquals("one",detail.getJSONArray("list").getJSONObject(0).getString("vod_id"));
            JSONObject player = RuntimeProtocol.player(spider,"官方","demo-media",List.of("qq"));
            assertEquals("https://media.example.invalid/demo-media.mp4",player.getString("url"));
        } finally {
            spider.destroy();
        }
    }
}
