package com.oflinetok.app.gallery

import android.content.Context
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import kotlin.math.roundToInt

internal data class PreviewSize(val width:Int,val height:Int){
    companion object{
        fun forViewport(width:Int,height:Int):PreviewSize=bounded(width,height,2560)
        private fun bounded(width:Int,height:Int,maxEdge:Int):PreviewSize{
            val w=width.coerceAtLeast(1)
            val h=height.coerceAtLeast(1)
            val ratio=(maxEdge.toDouble()/maxOf(w,h)).coerceAtMost(1.0)
            return PreviewSize((w*ratio).roundToInt().coerceAtLeast(1),(h*ratio).roundToInt().coerceAtLeast(1))
        }
    }
    fun forZoom()=bounded(width*2,height*2,4096)
}

internal fun photoThumbKey(photo:GalleryPhoto)="gallery-photo-thumb|${photo.uri}|${photo.dateModified}|${photo.size}"
private fun previewKey(photo:GalleryPhoto,size:PreviewSize)="gallery-photo-preview|${photo.uri}|${photo.dateModified}|${photo.size}|${size.width}x${size.height}"

internal fun photoPreviewRequest(context:Context,photo:GalleryPhoto,viewport:PreviewSize,zoomed:Boolean):ImageRequest{
    val size=if(zoomed)viewport.forZoom() else viewport
    return ImageRequest.Builder(context)
        .data(photo.uri)
        .size(size.width,size.height)
        .scale(Scale.FIT)
        .precision(Precision.INEXACT)
        .memoryCacheKey(previewKey(photo,size))
        .placeholderMemoryCacheKey(if(zoomed)previewKey(photo,viewport)else photoThumbKey(photo))
        .crossfade(false)
        .build()
}
