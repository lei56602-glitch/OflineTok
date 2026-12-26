package com.oflinetok.runtime;

import org.junit.Test;
import static org.junit.Assert.*;

public final class FongMiCompatHostTest {
    @Test public void cookiesAreIsolatedAcrossImportedSites() {
        FongMiCompatHost first = new FongMiCompatHost();
        FongMiCompatHost second = new FongMiCompatHost();
        assertTrue(first.setCookie("https://example.org/path", "sid=one; Path=/"));
        assertTrue(first.getCookie("https://example.org/next").contains("sid=one"));
        assertEquals("", second.getCookie("https://example.org/next"));
        assertEquals("", first.getCookie("https://elsewhere.org/next"));
    }

    @Test public void rejectsInvalidCookieRequests() {
        FongMiCompatHost host = new FongMiCompatHost();
        assertFalse(host.setCookie("file:///private", "sid=one"));
        assertFalse(host.setCookie("https://example.org/", "sid=two\r\nX-Unsafe: true"));
        assertEquals("", host.getCookie("file:///private"));
        assertFalse(host.getUserAgent().isBlank());
    }
}
