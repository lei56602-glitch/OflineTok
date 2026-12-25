package com.oflinetok.runtime;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** TVBoxOSC playerContent passthrough: keep parse/jx/header, validate only the URL shape. */
public class PlayerContentTest{
    @Test public void keepsParseChainFieldsForAppSideResolver() throws Exception{
        JSONObject parsed=RuntimeProtocol.sanitizePlayer(new JSONObject("{\"parse\":1,\"jx\":1,\"url\":\"https://v.qq.com/x/cover/a.html\",\"header\":{\"Referer\":\"https://v.qq.com\"},\"playUrl\":\"json:https://api.invalid/p?url=\"}"));
        assertEquals(1,parsed.optInt("parse"));
        assertEquals(1,parsed.optInt("jx"));
        assertEquals("https://v.qq.com",parsed.getJSONObject("header").getString("Referer"));
        assertEquals("json:https://api.invalid/p?url=",parsed.getString("playUrl"));
    }
    @Test public void stripsVideoSchemeAndKeepsQualityList(){
        try{
            JSONObject video=RuntimeProtocol.sanitizePlayer(new JSONObject("{\"url\":\"video://https://cdn.invalid/a.mp4\"}"));
            assertEquals("https://cdn.invalid/a.mp4",video.getString("url"));
            assertEquals(1,video.optInt("parse"));
        }catch(Exception e){fail(e.getMessage());}
        try{
            JSONObject list=RuntimeProtocol.sanitizePlayer(new JSONObject("{\"url\":[\"高清\",\"https://cdn.invalid/a.mp4\",\"标清\",\"https://cdn.invalid/b.mp4\"]}"));
            assertEquals(4,list.getJSONArray("url").length());
        }catch(Exception e){fail(e.getMessage());}
    }
    @Test public void rejectsNonHttpOrScriptSchemes() throws Exception{
        for(String raw:new String[]{"{\"url\":\"file:///data/secret\"}","{\"url\":\"javascript:alert(1)\"}","{\"url\":[\"高清\",\"ftp://cdn.invalid/a.mp4\"]}","{\"url\":\"proxy://go=abc\"}","{}"}){
            try{RuntimeProtocol.sanitizePlayer(new JSONObject(raw));fail("expected reject: "+raw);}catch(IllegalArgumentException expected){}
        }
    }
}
