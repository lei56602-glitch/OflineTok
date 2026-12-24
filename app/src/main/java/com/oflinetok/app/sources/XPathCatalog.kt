package com.oflinetok.app.sources

import java.net.URI
import javax.xml.xpath.XPathFactory
import javax.xml.xpath.XPathConstants
import org.w3c.dom.Node
import org.w3c.dom.NodeList

/** Declarative XPath against XML/RSS. No JavaScript, JAR or remote code execution. */
internal object XPathCatalog{
    fun read(base:String,xml:String,rows:String="//*[local-name()='item' or local-name()='entry' or local-name()='video']",
        title:String="string((*[local-name()='title' or local-name()='name'])[1])",
        address:String="string((.//*[local-name()='enclosure' or local-name()='content']/@url | *[local-name()='url' or local-name()='playUrl']/text() | *[local-name()='link']/@href)[1])",
        cover:String="string((.//*[local-name()='thumbnail']/@url | *[local-name()='cover']/text())[1])"):List<SourceMedia>{
        val root=SourceXml.parse(xml)
        require(listOf(rows,title,address,cover).all{it.length<=512}){"XPath 表达式过长"}
        val factory=XPathFactory.newInstance()
        val xp=factory.newXPath()
        require(rows.isNotBlank()&&title.isNotBlank()&&address.isNotBlank()){"XPath 规则必须包含列表、标题和播放地址表达式"}
        val list=xp.evaluate(rows,root,XPathConstants.NODESET) as NodeList
        fun url(raw:String):String{
            if(raw.isBlank())return ""
            return runCatching{
                val u=URI(base).resolve(raw.trim())
                require(u.scheme in setOf("http","https")&&u.userInfo==null&&!u.host.isNullOrBlank())
                u.toASCIIString()
            }.getOrDefault("")
        }
        val media=mutableListOf<SourceMedia>()
        for(i in 0 until minOf(list.length,1500)){
            val row:Node=list.item(i)
            val stream=url(xp.evaluate(address,row))
            if(stream.isBlank()||!LibraryCatalog.isVideo(stream))continue
            media.add(LibraryCatalog.media(stream,xp.evaluate(title,row).ifBlank{"视频 "+(i+1)},stream,SourceKind.Film,if(cover.isBlank())""else url(xp.evaluate(cover,row))))
        }
        return media
    }
}
