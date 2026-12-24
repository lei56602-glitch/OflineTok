package com.oflinetok.app.sources

import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

internal object SourceXml{
    fun parse(xml:String):Element{
        require(!xml.contains("<!DOCTYPE",true)&&!xml.contains("<!ENTITY",true)){"不支持包含外部实体的 XML"}
        val factory=DocumentBuilderFactory.newInstance().apply{
            isNamespaceAware=true
            isExpandEntityReferences=false
            runCatching{setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}
            runCatching{setFeature("http://xml.org/sax/features/external-general-entities",false)}
            runCatching{setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
            runCatching{setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD","")}
            runCatching{setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema","")}
        }
        val builder=factory.newDocumentBuilder()
        builder.setEntityResolver{_,_->InputSource(StringReader(""))}
        return builder.parse(InputSource(StringReader(xml))).documentElement
    }
    fun children(node:Element,name:String=""):List<Element>{
        val rows=mutableListOf<Element>()
        for(i in 0 until node.childNodes.length){
            val child=node.childNodes.item(i)
            if(child.nodeType==Node.ELEMENT_NODE&&child is Element&&(name.isBlank()||(child.localName?:child.nodeName.substringAfter(':'))==name))rows.add(child)
        }
        return rows
    }
    fun descendants(node:Element,name:String):List<Element>{
        val ns=node.getElementsByTagNameNS("*",name)
        return (0 until ns.length).mapNotNull{ns.item(it) as? Element}
    }
    fun text(node:Element,name:String)=children(node,name).firstOrNull()?.textContent?.trim().orEmpty()
    fun escape(value:String)=value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
}
