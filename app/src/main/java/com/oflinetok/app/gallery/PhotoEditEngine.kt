package com.oflinetok.app.gallery

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import java.io.File
import kotlin.math.*

internal enum class EditTool(val label:String) {
    Pen("普通笔"), Highlight("荧光笔"), Glow("发光笔"), Chalk("粉笔"), Dash("虚线"),
    Line("直线"), Arrow("箭头"), Rect("矩形"), RoundRect("圆角矩形"), Oval("圆形"),
    Ruler("标尺"), Text("文字"), Mosaic("马赛克"), Erase("橡皮"), Adjust("调整标注"), Sample("吸管"), Crop("裁剪")
}
internal data class EditMark(val tool:EditTool,val points:List<Offset>,val color:Int,val width:Float,
    val label:String="",val textSize:Float=.045f,val rotation:Float=0f,val bold:Boolean=true,val textBackground:Boolean=false)
internal data class PhotoEditState(val bitmap:Bitmap,val marks:List<EditMark> = emptyList(),
    val filter:String="原图",val brightness:Float=0f,val contrast:Float=1f,val saturation:Float=1f,val warmth:Float=0f)

internal object PhotoEditEngine {
    fun decode(context:Context,photo:GalleryPhoto):Bitmap? {
        if(Build.VERSION.SDK_INT>=28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver,photo.uri)){ decoder, info,_ ->
                val ratio=minOf(1f,3072f/maxOf(info.size.width,info.size.height))
                decoder.setTargetSize((info.size.width*ratio).toInt().coerceAtLeast(1),(info.size.height*ratio).toInt().coerceAtLeast(1))
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        context.contentResolver.openInputStream(photo.uri)?.use{BitmapFactory.decodeStream(it,null,opts)}
        var sample=1
        while(maxOf(opts.outWidth,opts.outHeight)/sample>3072) sample*=2
        return context.contentResolver.openInputStream(photo.uri)?.use{
            BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888})
        }
    }
    private fun colorMatrix(s:PhotoEditState):ColorMatrix {
        val m=ColorMatrix()
        m.setSaturation(if(s.filter=="黑白") 0f else s.saturation * if(s.filter=="鲜艳") 1.4f else 1f)
        val c=s.contrast;val b=s.brightness*100f+(1f-c)*128f
        val t=s.warmth*45f+when(s.filter){"暖色"->24f;"冷色"->-24f;else->0f}
        m.postConcat(ColorMatrix(floatArrayOf(c,0f,0f,0f,b+t,0f,c,0f,0f,b,0f,0f,c,0f,b-t,0f,0f,0f,1f,0f)))
        if(s.filter=="复古")m.postConcat(ColorMatrix(floatArrayOf(.393f,.769f,.189f,0f,0f,.349f,.686f,.168f,0f,0f,.272f,.534f,.131f,0f,0f,0f,0f,0f,1f,0f)))
        return m
    }
    private fun arrow(c:Canvas,a:Offset,b:Offset,p:Paint,head:Float){
        c.drawLine(a.x,a.y,b.x,b.y,p)
        val angle=atan2((b.y-a.y).toDouble(),(b.x-a.x).toDouble())
        for(d in listOf(-.48,.48))c.drawLine(b.x,b.y,b.x-head*cos(angle+d).toFloat(),b.y-head*sin(angle+d).toFloat(),p)
    }
    private fun drawMark(c:Canvas,m:EditMark,w:Float,h:Float,source:Bitmap){
        if(m.points.isEmpty())return
        val pts=m.points.map{Offset(it.x*w,it.y*h)}
        val a=pts.first();val b=pts.last();val u=minOf(w,h)
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=m.color;strokeWidth=(m.width*u).coerceAtLeast(1f);style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        when(m.tool){
            EditTool.Line->c.drawLine(a.x,a.y,b.x,b.y,p)
            EditTool.Arrow->arrow(c,a,b,p,maxOf(p.strokeWidth*3,u*.025f))
            EditTool.Rect,EditTool.RoundRect,EditTool.Oval->{
                val r=RectF(minOf(a.x,b.x),minOf(a.y,b.y),maxOf(a.x,b.x),maxOf(a.y,b.y))
                when(m.tool){EditTool.Oval->c.drawOval(r,p);EditTool.RoundRect->c.drawRoundRect(r,u*.025f,u*.025f,p);else->c.drawRect(r,p)}
            }
            EditTool.Ruler->{
                val head=maxOf(u*.025f,p.strokeWidth*3)
                arrow(c,a,b,p,head);arrow(c,b,a,p,head)
                val len=hypot(b.x-a.x,b.y-a.y).coerceAtLeast(1f)
                val nx=-(b.y-a.y)/len*head*.6f;val ny=(b.x-a.x)/len*head*.6f
                c.drawLine(a.x-nx,a.y-ny,a.x+nx,a.y+ny,p);c.drawLine(b.x-nx,b.y-ny,b.x+nx,b.y+ny,p)
                p.style=Paint.Style.FILL;p.textSize=u*m.textSize;p.textAlign=Paint.Align.CENTER;p.typeface=Typeface.DEFAULT_BOLD
                p.setShadowLayer(p.textSize*.12f,1f,1f,Color.BLACK)
                c.drawText(m.label,(a.x+b.x)/2,(a.y+b.y)/2-p.textSize*.5f,p)
            }
            EditTool.Text->{
                p.style=Paint.Style.FILL;p.textSize=u*m.textSize;p.typeface=if(m.bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                p.textAlign=Paint.Align.CENTER
                val baseline=a.y-(p.ascent()+p.descent())/2
                c.save();c.rotate(m.rotation,a.x,a.y)
                if(m.textBackground){
                    val half=p.measureText(m.label)/2;val pad=p.textSize*.22f
                    val bg=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0xAA000000.toInt()}
                    c.drawRoundRect(RectF(a.x-half-pad,baseline+p.ascent()-pad,a.x+half+pad,baseline+p.descent()+pad),pad,pad,bg)
                }
                p.setShadowLayer(p.textSize*.09f,1f,1f,Color.BLACK);c.drawText(m.label,a.x,baseline,p);c.restore()
            }
            EditTool.Mosaic->{
                p.style=Paint.Style.FILL
                val block=(m.width*u*2).coerceAtLeast(u*.012f)
                pts.forEach{v->
                    val x=floor(v.x/block)*block;val y=floor(v.y/block)*block
                    p.color=source.getPixel((x/w*source.width).toInt().coerceIn(0,source.width-1),(y/h*source.height).toInt().coerceIn(0,source.height-1))
                    c.drawRect(x,y,x+block,y+block,p)
                }
            }
            EditTool.Erase,EditTool.Adjust,EditTool.Sample,EditTool.Crop->Unit
            else->{
                if(m.tool==EditTool.Highlight){p.alpha=100;p.strokeWidth*=2}
                if(m.tool==EditTool.Dash)p.pathEffect=DashPathEffect(floatArrayOf(p.strokeWidth*2,p.strokeWidth*2),0f)
                if(m.tool==EditTool.Chalk){p.alpha=170;p.pathEffect=DashPathEffect(floatArrayOf(p.strokeWidth*.3f,p.strokeWidth*.2f),0f)}
                if(m.tool==EditTool.Glow)p.setShadowLayer(p.strokeWidth*1.5f,0f,0f,m.color)
                val path=Path().apply{moveTo(a.x,a.y);pts.drop(1).forEach{lineTo(it.x,it.y)}}
                if(pts.size==1)c.drawPoint(a.x,a.y,p) else c.drawPath(path,p)
            }
        }
    }
    fun render(c:Canvas,s:PhotoEditState,r:RectF,draft:EditMark?=null){
        c.save();c.clipRect(r);c.translate(r.left,r.top)
        val w=r.width();val h=r.height()
        c.drawBitmap(s.bitmap,null,RectF(0f,0f,w,h),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply{colorFilter=ColorMatrixColorFilter(colorMatrix(s))})
        s.marks.forEach{drawMark(c,it,w,h,s.bitmap)};draft?.let{drawMark(c,it,w,h,s.bitmap)}
        c.restore()
    }
    fun flatten(s:PhotoEditState):Bitmap {
        val b=Bitmap.createBitmap(s.bitmap.width,s.bitmap.height,Bitmap.Config.ARGB_8888)
        render(Canvas(b),s,RectF(0f,0f,b.width.toFloat(),b.height.toFloat()));return b
    }
    fun transform(s:PhotoEditState,rotation:Float=0f,flipX:Boolean=false,flipY:Boolean=false):PhotoEditState {
        val b=flatten(s)
        val m=Matrix().apply{postScale(if(flipX)-1f else 1f,if(flipY)-1f else 1f);postRotate(rotation)}
        val result=Bitmap.createBitmap(b,0,0,b.width,b.height,m,true)
        if(result!==b)b.recycle()
        return PhotoEditState(result)
    }
    fun crop(s:PhotoEditState,a:Offset,b:Offset):PhotoEditState{
        val bmp=flatten(s)
        val x=(minOf(a.x,b.x)*bmp.width).toInt().coerceIn(0,bmp.width-1)
        val y=(minOf(a.y,b.y)*bmp.height).toInt().coerceIn(0,bmp.height-1)
        val r=(maxOf(a.x,b.x)*bmp.width).toInt().coerceIn(x+1,bmp.width)
        val d=(maxOf(a.y,b.y)*bmp.height).toInt().coerceIn(y+1,bmp.height)
        val result=Bitmap.createBitmap(bmp,x,y,r-x,d-y)
        if(result!==bmp)bmp.recycle()
        return PhotoEditState(result)
    }
    fun save(context:Context,photo:GalleryPhoto,s:PhotoEditState){
        val bitmap=flatten(s)
        val name=photo.name.substringBeforeLast('.')+"_编辑_"+System.currentTimeMillis()+".jpg"
        try{
            if(Build.VERSION.SDK_INT>=29){
                val resolver=context.contentResolver
                val values=ContentValues().apply{
                    put(MediaStore.Images.Media.DISPLAY_NAME,name);put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/小李视频");put(MediaStore.Images.Media.IS_PENDING,1)
                }
                val uri=checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values))
                try{
                    check(resolver.openOutputStream(uri)?.use{bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)}==true)
                    check(resolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)>0)
                }catch(e:Exception){resolver.delete(uri,null,null);throw e}
            }else{
                val dir=File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),"小李视频");dir.mkdirs()
                val file=File(dir,name)
                try{check(file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)})}catch(e:Exception){file.delete();throw e}
                MediaScannerConnection.scanFile(context,arrayOf(file.path),arrayOf("image/jpeg"),null)
            }
        }finally{bitmap.recycle()}
    }
}
