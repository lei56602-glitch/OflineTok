package com.oflinetok.app.gallery

import org.junit.Assert.*
import org.junit.Test

class PhotoPreviewSizeTest{
    @Test fun screenFitIsBoundedAndKeepsRatio(){
        assertEquals(PreviewSize(1080,2400),PreviewSize.forViewport(1080,2400))
        assertEquals(PreviewSize(1280,2560),PreviewSize.forViewport(2000,4000))
        val zoom=PreviewSize.forViewport(1080,2400).forZoom()
        assertEquals(4096,zoom.height)
        assertEquals(1843,zoom.width)
    }
    @Test fun zeroViewportDoesNotRequestInvalidSize(){
        assertEquals(PreviewSize(1,1),PreviewSize.forViewport(0,0))
    }
}
