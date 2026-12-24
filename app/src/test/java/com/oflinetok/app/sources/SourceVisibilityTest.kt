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
    @Test fun liveAndOnDemandAreIndependent(){
        assertEquals(listOf(SourceKind.Live),SourceProject.Live.kinds)
        assertEquals(setOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video),SourceProject.OnDemand.kinds.toSet())
        assertTrue(SourceProject.Live.kinds.intersect(SourceProject.OnDemand.kinds.toSet()).isEmpty())
        for(kind in SourceKind.entries)assertEquals(1,SourceProject.entries.count{kind in it.kinds})
        assertEquals(SourceProject.Other,SourceProject.of(SourceKind.Plugin))
    }
    @Test fun mixedSourceCanBeClassifiedWithoutMovingItsIdentity(){
        val mixed=MediaSource("mixed","Mixed","",null,listOf(
            SourceMedia("channel","Channel",kind=SourceKind.Live,episodes=emptyList()),
            SourceMedia("film","Film",kind=SourceKind.Film,episodes=emptyList())
        ))
        assertTrue(SourceProject.hasKind(mixed,SourceKind.Live))
        assertTrue(SourceProject.hasKind(mixed,SourceKind.Film))
        assertFalse(SourceProject.hasKind(mixed,SourceKind.Drama))
        assertEquals(1,mixed.items.count{it.kind in SourceProject.Live.kinds})
        assertEquals(1,mixed.items.count{it.kind in SourceProject.OnDemand.kinds})
        assertFalse(SourceVisibility.belongs(mixed.id,setOf(mixed.id),false))
    }
    @Test fun refreshedPrivateSourcesRemainHidden(){
        val ids=SourceVisibility.afterImport(setOf("secret","other"),"secret",setOf("secret:1","secret:2"))
        assertEquals(setOf("other","secret:1","secret:2"),ids)
        assertEquals(setOf("other"),SourceVisibility.afterImport(setOf("other"),"public",setOf("new")))
    }
}
