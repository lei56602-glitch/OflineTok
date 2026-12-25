package com.oflinetok.app.sources

import org.junit.Assert.*
import org.junit.Test

class SourceAddressTest{
    @Test fun chineseDomainAndAsciiTransportAreEquivalent(){
        val original="https://肥猫.net/tv"
        val transport="https://xn--z7x900a.net/tv"
        assertEquals(transport,SourceAddress.request(original))
        assertTrue(SourceAddress.sameEndpoint(original,transport))
        assertFalse(SourceAddress.sameEndpoint("http://肥猫.net/tv",transport))
        assertFalse(SourceAddress.sameEndpoint(original,"https://xn--z7x900a.net/other"))
        assertEquals("https://肥猫.net/tv",original)
    }
    @Test fun unicodePathQueryAndRelativeRedirectAreEncoded(){
        assertEquals("https://xn--z7x900a.net/%E5%BD%B1%E8%A7%86?wd=%E7%94%B5%E5%BD%B1",
            SourceAddress.request("https://肥猫.net/影视?wd=电影"))
        assertEquals("https://xn--z7x900a.net/catalog?page=2",
            SourceAddress.redirect("https://肥猫.net/tv","/catalog?page=2"))
        assertEquals("https://xn--z7x900a.net/tv",SourceAddress.redirect("http://肥猫.net/tv","https://肥猫.net/tv"))
        assertEquals("https://xn--z7x900a.net/dir/catalog.json",SourceAddress.resolve("https://肥猫.net/dir/config.json","catalog.json")?.toString())
    }
    @Test fun credentialsAndUnsupportedSchemesStayRejected(){
        assertNull(SourceAddress.parse("https://user:pass@肥猫.net/tv"))
        assertNull(SourceAddress.parse("https://@肥猫.net/tv"))
        assertNull(SourceAddress.parse("file:///data/private"))
        assertNull(SourceAddress.parse("https:肥猫.net/tv"))
        assertNull(SourceAddress.redirect("https://肥猫.net/tv","http://肥猫.net/tv"))
        assertNull(SourceAddress.redirect("https://肥猫.net/tv","//user@other.example/tv"))
        assertNull(SourceAddress.redirect("https://肥猫.net/tv","javascript:alert(1)"))
    }
    @Test fun userAuthorizationMatchesBothHostSpellingsButNotOtherHosts(){
        val a=SourceAccess(SourceAddress.origin("https://肥猫.net/tv"),authorization="Bearer example")
        assertEquals("https://xn--z7x900a.net:443",a.origin)
        assertEquals("Bearer example",a.headers("https://xn--z7x900a.net/tv")["Authorization"])
        assertTrue(a.headers("https://different.example/tv").isEmpty())
        assertTrue(a.headers("http://肥猫.net/tv").isEmpty())
        assertTrue(a.headers("https://肥猫.net:444/tv").isEmpty())
    }
    @Test fun statusReportsOnlyHostAndRedirectCount(){
        val host=SourceAddress.diagnosticHost("https://肥猫.net/private?token=secret")
        val message=SourceImportErrors.message(SourceHttpStatus(404,host,1))
        assertTrue(message.contains("404"))
        assertTrue(message.contains("xn--z7x900a.net"))
        assertFalse(message.contains("token"))
        assertFalse(message.contains("secret"))
        assertFalse(message.contains("/private"))
    }
}
