package com.oflinetok.app.sources

import com.oflinetok.app.ui.DecodeMode
import org.junit.Assert.*
import org.junit.Test

class NetworkPlaybackProfileTest{
    @Test fun automaticEngineKeepsCompatibilityFallback(){
        val p=NetworkPlaybackProfile()
        assertFalse(p.usesVlc(false,false))
        assertTrue(p.usesVlc(true,false))
        assertTrue(p.usesVlc(false,true))
        assertTrue(p.copy(decode=DecodeMode.Software).usesVlc(false,false))
    }
    @Test fun explicitEngineIsNotSilentlyChanged(){
        assertFalse(NetworkPlaybackProfile(engine=NetworkEngine.Exo,decode=DecodeMode.Software).usesVlc(true,true))
        assertTrue(NetworkPlaybackProfile(engine=NetworkEngine.Vlc).usesVlc(false,false))
    }
    @Test fun profileRoundtrip(){
        val p=NetworkPlaybackProfile(NetworkEngine.Exo,DecodeMode.Software,NetworkRender.Texture)
        assertEquals(p,NetworkPlaybackProfile.parse(p.encode()))
        assertNull(NetworkPlaybackProfile.parse("invalid"))
    }
}
