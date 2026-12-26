package com.oflinetok.runtime;

import org.junit.Test;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import static org.junit.Assert.*;

/** Multiple CatVod spiders must not steal each other's local proxy requests. */
public class JarProxyRoutingTest {
    public static Object[] one(Map<String, String> params) {
        return new Object[]{"first"};
    }
    public static Object[] two(Map<String, String> params) {
        return new Object[]{"second"};
    }
    @Test public void routeBySiteKeyAndNeverGuessAcrossPlugins() throws Exception {
        Method first=JarProxyRoutingTest.class.getMethod("one", Map.class);
        Method second=JarProxyRoutingTest.class.getMethod("two", Map.class);
        Map<String,Method> registered=Map.of("station-A",first,"station-B",second);
        Map<String,Method> loaded=Map.of("jar-A",first,"jar-B",second);
        assertEquals("first",JarCatalog.routeProxy(Map.of("siteKey","station-A"),registered,loaded,Set.of())[0]);
        assertEquals("second",JarCatalog.routeProxy(Map.of("siteKey","station-B"),registered,loaded,Set.of())[0]);
        assertNull(JarCatalog.routeProxy(Map.of("siteKey","station-C"),registered,loaded,Set.of()));
        assertNull(JarCatalog.routeProxy(Map.of(),registered,loaded,Set.of()));
        assertNull(JarCatalog.routeProxy(Map.of("siteKey","station-A"),registered,loaded,Set.of("station-A")));
        assertEquals("first",JarCatalog.routeProxy(Map.of(),registered,Map.of("jar-A",first),Set.of())[0]);
    }
}
