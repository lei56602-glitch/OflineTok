package com.oflinetok.app.sources

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class RemoteCoverFetcherTest {
    @Test fun decryptsSyntheticWebpFixture() {
        // Synthetic 2×2 artwork encrypted with a public, test-only vector.
        val encrypted=Base64.getDecoder().decode("f6UWr6MWBg6E1S/YC4POqToJKyj6MSHmYyCjmL1Sw60r+O3khFRRwNDENyTEw961I/56wNSKB6B+680t2p6AWm18FbclDRGkL7ktoCq4Eww=")
        val key=ByteArray(16){it.toByte()}
        val iv=ByteArray(16){(it+16).toByte()}
        val plain=CoverBytes.decrypt(encrypted,key,iv)
        assertArrayEquals("RIFF".toByteArray(),plain.copyOfRange(0,4))
        assertEquals("image/webp",CoverBytes.mime(plain))
        assertArrayEquals(Base64.getDecoder().decode("UklGRjgAAABXRUJQVlA4ICwAAACwAQCdASoCAAIAAUAmJaACdLoABGaAAP7vdtf+N48CvJdlf/7FnLYFiAAAAA=="),plain)
    }

    @Test fun fitKeepsAspectAndNeverExceedsLimits() {
        assertEquals(420 to 630,CoverBytes.fit(1200,1800))
        assertEquals(420 to 236,CoverBytes.fit(1920,1080))
        assertEquals(200 to 100,CoverBytes.fit(200,100))
        assertTrue(CoverBytes.fit(50,10000).second<=1260)
        for (width in listOf(1,80,420,421,4000,10000)) {
            assertTrue(CoverBytes.fit(width,3000).first<=420)
        }
    }

    @Test fun hotlinkFallbackUsesImageHostRootReferer() {
        assertEquals("https://img.example.invalid/",CoverBytes.referer("https://img.example.invalid/a/b.jpg?x=1"))
        assertEquals("http://img.example.invalid:8080/",CoverBytes.referer("http://img.example.invalid:8080/p.jpg"))
        assertEquals("https://img.example.invalid/",CoverBytes.referer("https://img.example.invalid:443/p.jpg"))
        assertNull(CoverBytes.referer("ftp://img.example.invalid/a.jpg"))
        assertNull(CoverBytes.referer("https://user:pass@img.example.invalid/a.jpg"))
        assertTrue(CoverBytes.BROWSER_USER_AGENT.startsWith("Mozilla/5.0"))
    }

    @Test fun distinguishesOrdinaryAndInvalidArtwork() {
        assertEquals("image/svg+xml",CoverBytes.mime("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()))
        assertNull(CoverBytes.mime("<html>Forbidden</html>".toByteArray()))
        assertNull(CoverBytes.decodeKey(""))
        assertEquals(16,CoverBytes.decodeKey("hex:000102030405060708090a0b0c0d0e0f")?.size)
    }
}
