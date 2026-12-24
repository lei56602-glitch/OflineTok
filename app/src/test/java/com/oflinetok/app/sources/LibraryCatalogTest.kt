package com.oflinetok.app.sources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class LibraryCatalogTest{
    @Test fun protocolAliasesAndCredentials(){
        val dav=LibraryLink.identify("webdavs://example.com/media/")!!
        assertEquals(LibraryProtocol.WebDav,dav.protocol)
        assertEquals("https://example.com/media/",dav.endpoint)
        val a=SourceAccess(username="user",password="secret").configured("webdavs://example.com/media/")
        assertTrue(a.headers("https://example.com/media/movie.mp4").containsKey("Authorization"))
        assertTrue(a.headers("https://second.example.com/media").isEmpty())
        assertTrue(a.headers("http://example.com/media").isEmpty())
        assertEquals(LibraryProtocol.Smb,LibraryLink.identify("smb://example.com/share/")!!.protocol)
        assertTrue(runCatching{LibraryLink.identify("https://example.com/player_api.php?username=a&password=b")}.isFailure)
    }
    @Test fun webdavParsesFoldersAndPlayableFilesOnly(){
        val response="""<D:multistatus xmlns:D="DAV:">
          <D:response><D:href>/media/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
          <D:response><D:href>/media/example.mp4</D:href><D:propstat><D:prop><D:displayname>示例</D:displayname><D:getcontenttype>video/mp4</D:getcontenttype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
          <D:response><D:href>https://other.example.com/movie.mp4</D:href><D:propstat><D:prop><D:getcontenttype>video/mp4</D:getcontenttype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
          <D:response><D:href>/media/readme.txt</D:href><D:propstat><D:prop><D:getcontenttype>text/plain</D:getcontenttype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
        </D:multistatus>"""
        val items=LibraryCatalog.webDav("https://example.com/media/"){response}
        assertEquals(1,items.size)
        assertEquals("https://example.com/media/example.mp4",items.first().episodes.first().lines.first().url)
        assertEquals(SourceKind.Library,items.first().kind)
    }
    @Test fun jellyfinUsesUserDirectoryAndDirectMedia(){
        val rows=LibraryCatalog.jellyfin("https://example.com/jellyfin",LibraryProtocol.Jellyfin){url->
            if(url.endsWith("/Users/Me"))JSONObject("""{"Id":"user1"}""")
            else {
                assertEquals("user1",url.toHttpUrl().queryParameter("UserId"))
                JSONObject("""{"Items":[{"Id":"video1","Type":"Movie","Name":"示例","ImageTags":{"Primary":"tag"}}],"TotalRecordCount":1}""")
            }
        }
        assertEquals(1,rows.size)
        assertTrue(rows.first().episodes.first().lines.first().url.contains("/jellyfin/Videos/video1/stream"))
        assertTrue(rows.first().cover.contains("/jellyfin/Items/video1/Images/Primary"))
    }
    @Test fun plexDirectoryMapsDirectPart(){
        val rows=LibraryCatalog.plex("https://example.com"){url->
            if(url.endsWith("/library/sections"))JSONObject("""{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"影片"}]}}""")
            else JSONObject("""{"MediaContainer":{"Metadata":[{"type":"movie","ratingKey":"7","title":"示例","Media":[{"Part":[{"key":"/library/parts/7/file.mp4"}]}]}],"totalSize":1}}""")
        }
        assertEquals("https://example.com/library/parts/7/file.mp4",rows.single().episodes.single().lines.single().url)
    }
    @Test fun xpathAndXmlRejectExternalEntities(){
        val xml="""<rss><channel><item><title>测试</title><enclosure url="https://example.com/test.mp4"/></item></channel></rss>"""
        assertEquals("测试",XPathCatalog.read("https://example.com/feed.xml",xml).single().title)
        assertTrue(runCatching{SourceXml.parse("""<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><x>&e;</x>""")}.isFailure)
    }
    @Test fun xtreamCredentialsAreAbsentFromSavedStream(){
        val access=SourceAccess(username="user",password="private-password").configured("xtream://example.com/")
        val rows=XtreamCatalog.catalog(access.endpoint,access){url->
            when(url.toHttpUrl().queryParameter("action")){
                null->"""{"user_info":{"auth":1}}"""
                "get_live_streams"->"""[{"stream_id":42,"name":"示例"}]"""
                else->"[]"
            }
        }
        val stream=rows.single().episodes.single().lines.single().url
        assertEquals("xtream-item://media/live/42.ts",stream)
        assertFalse(stream.contains(access.password))
        assertEquals("https://example.com/live/user/private-password/42.ts",XtreamCatalog.playback(stream,access))
    }
    @Test fun smbIsBoundToSelectedShare(){
        assertTrue(SmbConnector.allowed("smb://example.com/share/","smb://example.com/share/clip.mp4"))
        assertFalse(SmbConnector.allowed("smb://example.com/share/","smb://example.com/other/clip.mp4"))
        assertFalse(SmbConnector.allowed("smb://example.com/share/","smb://second.example.com/share/clip.mp4"))
    }
}
