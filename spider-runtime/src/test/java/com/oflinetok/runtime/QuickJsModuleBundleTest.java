package com.oflinetok.runtime;

import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

/** Validate the actual graph passed to native QuickJS without device dependencies. */
public class QuickJsModuleBundleTest {
    private static final String ROOT="https://scripts.example.invalid/apps/main.js";
    private static final String ENTRY="import { Spider } from 'catvod';\n"
            +"import { title } from './util.js';\n"
            +"export default class Demo extends Spider { homeContent(){return {class:[],list:[{vod_id:'a',vod_name:title}]};} }";

    @Test public void preparesLocalCatVodModuleAndSameOriginDependencies() throws Exception {
        Map<String,String> supplied=Map.of(
                "https://scripts.example.invalid/apps/util.js","export const title='licensed demo';");
        QuickJsModuleBundle bundle=QuickJsModuleBundle.prepare(ROOT,ENTRY,supplied::get);
        assertEquals(ROOT,bundle.entryUrl);
        assertEquals(3,bundle.modules.size());
        assertEquals(ENTRY,bundle.modules.get(ROOT));
        assertEquals(supplied.get("https://scripts.example.invalid/apps/util.js"),
                bundle.modules.get("https://scripts.example.invalid/apps/util.js"));
        assertTrue(bundle.modules.get("catvod").contains("export class Spider"));
        assertTrue(QuickJsModuleBundle.isModule(ENTRY));
        assertFalse(QuickJsModuleBundle.isModule("globalThis.spider={homeContent(){return {list:[]}}};"));
    }

    @Test public void cyclesDoNotLoopOrDownloadModulesRepeatedly() throws Exception {
        String start="import {get} from './a.js';\nexport default class Demo {}";
        Map<String,String> dep=Map.of("https://scripts.example.invalid/apps/a.js",
                "import './main.js';\nexport const get=()=>1;");
        int[] reads={0};
        QuickJsModuleBundle bundle=QuickJsModuleBundle.prepare(ROOT,start,u->{reads[0]++;return dep.get(u);});
        assertEquals(1,reads[0]);
        assertEquals(3,bundle.modules.size());
    }

    @Test public void rejectsCrossSiteInsecureAndNativeHostImports() {
        String[] disallowed={
                "import {host} from 'catvod:host';\nexport default class Demo {}",
                "import './script.py';\nexport default class Demo {}",
                "import 'https://other.example.invalid/bad.js';\nexport default class Demo {}",
                "import 'http://scripts.example.invalid/bad.js';\nexport default class Demo {}",
                "import '../bad.apk';\nexport default class Demo {}",
                "const x = import('./bad.js');\nexport default class Demo {}",
                "const x = require('./bad.js');\nexport default class Demo {}"
        };
        for(String script:disallowed){
            assertThrows(script,IllegalArgumentException.class,
                    ()->QuickJsModuleBundle.prepare(ROOT,script,u->{throw new AssertionError("Unexpected download "+u);}));
        }
        assertEquals("https://scripts.example.invalid/apps/p.js",
                QuickJsModuleBundle.resolve(ROOT,ROOT,"./p.js"));
    }

    @Test public void restrictsDeepGraphsAndOversizedTotals() {
        assertThrows(IllegalArgumentException.class,
                ()->QuickJsModuleBundle.prepare(ROOT,"import './step1.js';\nexport default class Demo {}",
                        u->{
                            String stem=u.substring(u.lastIndexOf("step")+4,u.lastIndexOf(".js"));
                            int next=Integer.parseInt(stem)+1;
                            return "import './step"+next+".js';\nexport const step="+next+";";
                        }));
        String huge="export default class Demo{}\n"+ "x".repeat(QuickJsScriptPolicy.MAX_SOURCE_BYTES+1);
        assertThrows(IllegalArgumentException.class,
                ()->QuickJsModuleBundle.prepare(ROOT,huge,u->""));
    }
}
