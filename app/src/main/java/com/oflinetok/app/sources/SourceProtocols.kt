package com.oflinetok.app.sources

import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class LibraryProtocol(val label:String){
    WebDav("WebDAV"), Smb("SMB2/3"), Jellyfin("Jellyfin"), Emby("Emby"), Plex("Plex"), Dlna("DLNA"), Xtream("Xtream Codes"), XPath("XPath/XML")
}
internal data class LibraryLink(val protocol:LibraryProtocol,val endpoint:String){
    companion object{
        fun identify(raw:String,selected:String=""):LibraryLink?{
            val scheme=raw.substringBefore("://","").lowercase()
            val alias=when(scheme.substringBefore('+')){
                "webdav","webdavs"->LibraryProtocol.WebDav
                "smb"->LibraryProtocol.Smb
                "jellyfin"->LibraryProtocol.Jellyfin
                "emby"->LibraryProtocol.Emby
                "plex"->LibraryProtocol.Plex
                "dlna","upnp"->LibraryProtocol.Dlna
                "xtream"->LibraryProtocol.Xtream
                "xpath"->LibraryProtocol.XPath
                else->null
            }
            val http=raw.toHttpUrlOrNull()
            val path=http?.encodedPath.orEmpty().lowercase()
            val inferred=when{
                path.endsWith("/player_api.php")->LibraryProtocol.Xtream
                path.contains("/remote.php/dav/")||path.endsWith("/webdav")||path.contains("/webdav/")||path.startsWith("/dav/")->LibraryProtocol.WebDav
                path.startsWith("/jellyfin/")||path=="/jellyfin"->LibraryProtocol.Jellyfin
                path.startsWith("/emby/")||path=="/emby"->LibraryProtocol.Emby
                else->null
            }
            val protocol=LibraryProtocol.entries.firstOrNull{it.name==selected}?:alias?:inferred?:return null
            val endpoint=if(protocol==LibraryProtocol.Smb){
                require(scheme=="smb"){"SMB 请使用 smb://服务器/共享目录"}
                val uri=URI(raw);require(!uri.host.isNullOrBlank()&&uri.userInfo==null&&uri.query==null&&uri.fragment==null){"SMB 地址格式不正确"}
                raw
            }else{
                val normalized=if(alias!=null){
                    val transport=when{
                        scheme.endsWith("+http")->"http"
                        scheme.endsWith("+https")->"https"
                        scheme in setOf("webdav","dlna","upnp")->"http"
                        else->"https"
                    }
                    transport+"://"+raw.substringAfter("://")
                }else raw
                val parsed=normalized.toHttpUrlOrNull()?:error("请输入有效的 HTTP 或 HTTPS 服务地址")
                require(parsed.username.isBlank()&&parsed.password.isBlank()){"请在高级授权参数填写用户名和密码"}
                require(parsed.queryParameterNames.none{it.lowercase() in setOf("username","password","api_key","apikey","token","x-plex-token","access_token")}){"请把地址中的账号、密码或令牌填入高级授权参数，不要放在链接里"}
                parsed.newBuilder().fragment(null).build().toString()
            }
            return LibraryLink(protocol,endpoint)
        }
    }
}
