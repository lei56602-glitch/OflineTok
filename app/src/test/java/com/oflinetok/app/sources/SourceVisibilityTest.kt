package com.oflinetok.app.sources

import org.junit.Assert.*
import org.junit.Test

class SourceVisibilityTest {
    @Test fun hiddenSourcesRequireRevealedSession(){
        assertTrue(SourceVisibility.allows("public",setOf("private"),false))
        assertFalse(SourceVisibility.allows("private",setOf("private"),false))
        assertTrue(SourceVisibility.allows("private",setOf("private"),true))
        assertFalse(SourceVisibility.allows("private",setOf("private"),false))
    }
    @Test fun publicAndPrivateCinemaNeverMix(){
        val ids=setOf("private")
        assertTrue(SourceVisibility.belongs("public",ids,false))
        assertFalse(SourceVisibility.belongs("private",ids,false))
        assertTrue(SourceVisibility.belongs("private",ids,true))
        assertFalse(SourceVisibility.belongs("public",ids,true))
        assertTrue(SourceVisibility.belongs("new",SourceVisibility.afterImport(ids,null,setOf("new")),false))
    }
    @Test fun refreshedPrivateSourcesRemainHidden(){
        val ids=SourceVisibility.afterImport(setOf("secret","other"),"secret",setOf("secret:1","secret:2"))
        assertEquals(setOf("other","secret:1","secret:2"),ids)
        assertEquals(setOf("other"),SourceVisibility.afterImport(setOf("other"),"public",setOf("new")))
    }
}
