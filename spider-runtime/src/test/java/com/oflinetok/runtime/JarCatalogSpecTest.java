package com.oflinetok.runtime;

import org.junit.Test;
import static org.junit.Assert.*;

public class JarCatalogSpecTest {
    @Test public void inlineHashAndHttpsRemoteHashAreRecognized() {
        String hash="0123456789abcdef0123456789abcdef";
        assertArrayEquals(new String[]{"https://example.invalid/spider.jar",hash},
                JarCatalog.parseSpec("https://example.invalid/spider.jar;md5;"+hash));
        assertArrayEquals(new String[]{"https://example.invalid/spider.jar","https://example.invalid/hash.txt"},
                JarCatalog.parseSpec("https://example.invalid/spider.jar;md5;https://example.invalid/hash.txt"));
    }
    @Test public void keepsCaseSensitiveMd5Paths() {
        String[] spec = JarCatalog.parseSpec("https://example.invalid/plugin.jar;md5;https://example.invalid/Checksums/ABC.MD5");
        assertNotNull(spec);
        assertEquals("https://example.invalid/Checksums/ABC.MD5",spec[1]);
    }
    @Test public void refusesMalformedAndUntrustedChecksumUrls() {
        assertNull(JarCatalog.parseSpec("https://example.invalid/spider.jar;md5;not-a-hash"));
        assertNull(JarCatalog.parseSpec("https://example.invalid/spider.jar;md5;http://example.invalid/hash.txt"));
        assertNull(JarCatalog.parseSpec("https://example.invalid/spider.jar;md5;https://user:pass@example.invalid/hash.txt"));
        assertNull(JarCatalog.parseSpec("ftp://example.invalid/spider.jar"));
    }
}
