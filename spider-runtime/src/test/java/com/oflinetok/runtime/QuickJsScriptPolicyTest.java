package com.oflinetok.runtime;

import org.junit.Test;
import static org.junit.Assert.*;

/** Runtime-independent checks. JNI behavior requires a real Android device/emulator. */
public class QuickJsScriptPolicyTest {
    @Test public void onlyHttpsScriptUrlsWithoutCredentials() {
        assertEquals("https://assets.example.invalid/short/drama.js",
                QuickJsScriptPolicy.url("https://assets.example.invalid/short/drama.js"));
        assertEquals("https://assets.example.invalid/site.mjs?t=1",
                QuickJsScriptPolicy.url("https://assets.example.invalid/site.mjs?t=1"));
        for (String url : new String[]{
                "http://assets.example.invalid/a.js",
                "https://user:secret@assets.example.invalid/a.js",
                "https://assets.example.invalid/a.py",
                "https://assets.example.invalid/a.js#frag",
                "file:///data/user.js",
                "https://assets.example.invalid/a.js\\other"}) {
            assertThrows(url, IllegalArgumentException.class, () -> QuickJsScriptPolicy.url(url));
        }
    }

    @Test public void acceptsOnlySmallSynchronousStandaloneScripts() {
        String simple = "globalThis.spider={homeContent(){return {class:[],list:[{vod_id:'ok',vod_name:'demo'}]}}};";
        assertEquals(simple, QuickJsScriptPolicy.source(simple));
        for(String script:new String[]{
                "",
                "import { Spider } from 'catvod'; export default class Test extends Spider {}",
                "export default class Test {}",
                "var data='\\u0000'",
                "x".repeat(QuickJsScriptPolicy.MAX_SOURCE_BYTES + 1)}) {
            if(script.contains("\\u0000"))script = "var data='\u0000'";
            final String current=script;
            assertThrows(IllegalArgumentException.class, () -> QuickJsScriptPolicy.source(current));
        }
    }
}
