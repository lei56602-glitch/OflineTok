package com.oflinetok.app.gallery

import android.graphics.Color as AColor
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.DashPathEffect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private data class LabelRequest(val mark:EditMark,val index:Int=-1)
private fun nearest(s:PhotoEditState,p:Offset,labelsOnly:Boolean=false):Int {
    val candidates=s.marks.indices.filter{!labelsOnly || s.marks[it].tool in listOf(EditTool.Ruler,EditTool.Text)}
    fun distance(i:Int):Float {
        val mark=s.marks[i];val a=mark.points.first();val b=mark.points.last();val d=b-a
        val n=d.x*d.x+d.y*d.y
        val t=if(n<=0f)0f else (((p.x-a.x)*d.x+(p.y-a.y)*d.y)/n).coerceIn(0f,1f)
        return minOf((p-a-d*t).getDistance(),mark.points.minOf{(p-it).getDistance()})
    }
    return candidates.minByOrNull{distance(it)}?.takeIf{distance(it)<.10f} ?: -1
}
@Composable
internal fun PhotoEditor(photo:GalleryPhoto,onBack:()->Unit,onSaved:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(photo.uri){mutableStateOf<PhotoEditState?>(null)}
    var original by remember(photo.uri){mutableStateOf<PhotoEditState?>(null)}
    var error by remember{mutableStateOf(false)}
    var saving by remember{mutableStateOf(false)}
    var changed by remember{mutableStateOf(false)}
    var confirmExit by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf<String?>(null)}
    val undo=remember{mutableStateListOf<PhotoEditState>()};val redo=remember{mutableStateListOf<PhotoEditState>()}
    var section by remember{mutableStateOf("涂鸦")}
    var tool by remember{mutableStateOf(EditTool.Pen)}
    var color by remember{mutableIntStateOf(AColor.RED)}
    var width by remember{mutableFloatStateOf(.009f)}
    var font by remember{mutableFloatStateOf(.045f)}
    var draft by remember{mutableStateOf<EditMark?>(null)}
    var crop by remember{mutableStateOf<Pair<Offset,Offset>?>(null)}
    var ratio by remember{mutableStateOf("自由")}
    var label by remember{mutableStateOf<LabelRequest?>(null)}
    var input by remember{mutableStateOf("")}
    var prefix by remember{mutableStateOf("长")}
    var unit by remember{mutableStateOf("cm")}
    var compare by remember{mutableStateOf(false)}
    var custom by remember{mutableStateOf(false)}
    var dragIndex by remember{mutableIntStateOf(-1)}
    var dragEnd by remember{mutableIntStateOf(0)}
    fun commit(next:PhotoEditState){
        val old=state?:return;undo.add(old)
        while(undo.size>8)undo.removeAt(0)
        redo.clear();state=next;changed=true
    }
    fun add(mark:EditMark){state?.let{commit(it.copy(marks=it.marks+mark))}}
    fun editLabel(mark:EditMark,index:Int=-1){
        label=LabelRequest(mark,index);input=if(index>=0)mark.label else "";prefix="长";unit="cm"
    }
    fun leave(){if(changed)confirmExit=true else onBack()}
    LaunchedEffect(photo.uri){
        val bmp=withContext(Dispatchers.IO){runCatching{PhotoEditEngine.decode(context,photo)}.getOrNull()}
        if(bmp==null)error=true else {val loaded=PhotoEditState(bmp);original=loaded;state=loaded}
    }
    BackHandler{if(!saving)leave()}
    val s=state
    if(s==null){
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
            if(error)Column{Text("图片读取失败");TextButton(onClick=onBack){Text("返回")}}else CircularProgressIndicator()
        };return
    }
    val latest by rememberUpdatedState(s);val activeTool by rememberUpdatedState(tool)
    val activeColor by rememberUpdatedState(color);val activeWidth by rememberUpdatedState(width)
    val activeFont by rememberUpdatedState(font);val activeRatio by rememberUpdatedState(ratio)
    Column(Modifier.fillMaxSize().background(Color(0xFF181818)).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={leave()},enabled=!saving){Text("取消")}
            Text("图片编辑",modifier=Modifier.weight(1f))
            TextButton(enabled=!saving,onClick={
                saving=true
                val snapshot=s
                scope.launch{
                    val ok=withContext(Dispatchers.IO){runCatching{PhotoEditEngine.save(context,photo,snapshot)}.isSuccess}
                    saving=false
                    if(ok){android.widget.Toast.makeText(context,"已保存新图片",android.widget.Toast.LENGTH_SHORT).show();onSaved()}
                    else notice="保存失败，请检查空间和权限"
                }
            }){Text(if(saving)"保存中…" else "保存副本")}
        }
        Canvas(Modifier.weight(1f).fillMaxWidth().background(Color.Black)
            .pointerInput(s.bitmap,saving,compare){
                if(saving||compare)return@pointerInput
                fun rect():RectF{
                    val b=latest.bitmap;val f=minOf(size.width.toFloat()/b.width,size.height.toFloat()/b.height)
                    val w=b.width*f;val h=b.height*f
                    return RectF((size.width-w)/2,(size.height-h)/2,(size.width+w)/2,(size.height+h)/2)
                }
                fun norm(p:Offset):Offset{val r=rect();return Offset(((p.x-r.left)/r.width()).coerceIn(0f,1f),((p.y-r.top)/r.height()).coerceIn(0f,1f))}
                detectDragGestures(onDragStart={p->
                    if(rect().contains(p.x,p.y)){
                        val a=norm(p)
                        when(activeTool){
                            EditTool.Crop->crop=a to a
                            EditTool.Adjust->{
                                dragIndex=nearest(latest,a,true)
                                if(dragIndex>=0){
                                    val mark=latest.marks[dragIndex];draft=mark
                                    dragEnd=if((a-mark.points.first()).getDistance()<(a-mark.points.last()).getDistance())0 else mark.points.lastIndex
                                }
                            }
                            EditTool.Erase->{val i=nearest(latest,a);if(i>=0)commit(latest.copy(marks=latest.marks.filterIndexed{index,_->index!=i}))}
                            EditTool.Text,EditTool.Sample->Unit
                            else->draft=EditMark(activeTool,listOf(a),activeColor,activeWidth,textSize=activeFont)
                        }
                    }
                },onDrag={change,_->
                    change.consume();val p=norm(change.position)
                    if(activeTool==EditTool.Crop)crop=crop?.let{(a,_)->
                        val r=when(activeRatio){"1:1"->1f;"4:3"->4f/3;"16:9"->16f/9;else->0f}
                        if(r==0f)a to p else {
                            val dx=p.x-a.x;val dy=abs(dx)*latest.bitmap.width/latest.bitmap.height/r*(if(p.y>=a.y)1 else -1)
                            a to Offset(p.x,(a.y+dy).coerceIn(0f,1f))
                        }
                    }
                    else draft=draft?.let{m->
                        if(dragIndex>=0)m.copy(points=m.points.mapIndexed{i,v->if(i==dragEnd)p else v})
                        else m.copy(points=if(m.tool in listOf(EditTool.Pen,EditTool.Highlight,EditTool.Glow,EditTool.Chalk,EditTool.Dash,EditTool.Mosaic))m.points+p else listOf(m.points.first(),p))
                    }
                },onDragEnd={
                    draft?.let{m->
                        if(dragIndex>=0){val idx=dragIndex;commit(latest.copy(marks=latest.marks.mapIndexed{i,v->if(i==idx)m else v}))}
                        else if(m.tool==EditTool.Ruler)editLabel(m) else add(m)
                    }
                    draft=null;dragIndex=-1
                },onDragCancel={draft=null;dragIndex=-1})
            }.pointerInput(s.bitmap,saving,compare){
                if(saving||compare)return@pointerInput
                detectTapGestures{raw->
                    val b=latest.bitmap;val f=minOf(size.width.toFloat()/b.width,size.height.toFloat()/b.height)
                    val w=b.width*f;val h=b.height*f;val x=(size.width-w)/2;val y=(size.height-h)/2
                    if(raw.x in x..(x+w)&&raw.y in y..(y+h)){
                        val p=Offset((raw.x-x)/w,(raw.y-y)/h)
                        when(activeTool){
                            EditTool.Text->editLabel(EditMark(EditTool.Text,listOf(p),activeColor,activeWidth,textSize=activeFont))
                            EditTool.Adjust->{val i=nearest(latest,p,true);if(i>=0)editLabel(latest.marks[i],i)}
                            EditTool.Erase->{val i=nearest(latest,p);if(i>=0)commit(latest.copy(marks=latest.marks.filterIndexed{idx,_->idx!=i}))}
                            EditTool.Sample->{color=b.getPixel((p.x*b.width).toInt().coerceIn(0,b.width-1),(p.y*b.height).toInt().coerceIn(0,b.height-1));tool=EditTool.Pen}
                            EditTool.Pen,EditTool.Highlight,EditTool.Glow,EditTool.Chalk,EditTool.Dash,EditTool.Mosaic->add(EditMark(activeTool,listOf(p),activeColor,activeWidth,textSize=activeFont))
                            else->Unit
                        }
                    }
                }
            }){
            val shown=if(compare)original?:s else if(dragIndex>=0)s.copy(marks=s.marks.filterIndexed{i,_->i!=dragIndex})else s
            val f=minOf(size.width/shown.bitmap.width,size.height/shown.bitmap.height)
            val w=shown.bitmap.width*f;val h=shown.bitmap.height*f
            val r=RectF((size.width-w)/2,(size.height-h)/2,(size.width+w)/2,(size.height+h)/2)
            drawIntoCanvas{c->
                PhotoEditEngine.render(c.nativeCanvas,shown,r,if(compare)null else draft)
                if(!compare&&tool==EditTool.Crop)crop?.let{(a,b)->
                    val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=AColor.WHITE;style=Paint.Style.STROKE;strokeWidth=3f;pathEffect=DashPathEffect(floatArrayOf(10f,6f),0f)}
                    c.nativeCanvas.drawRect(r.left+minOf(a.x,b.x)*w,r.top+minOf(a.y,b.y)*h,r.left+maxOf(a.x,b.x)*w,r.top+maxOf(a.y,b.y)*h,p)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())){
            TextButton(enabled=undo.isNotEmpty()&&!saving,onClick={redo.add(s);state=undo.removeAt(undo.lastIndex);draft=null;crop=null}){Text("撤销")}
            TextButton(enabled=redo.isNotEmpty()&&!saving,onClick={undo.add(s);state=redo.removeAt(redo.lastIndex);draft=null;crop=null}){Text("重做")}
            TextButton(onClick={compare=!compare}){Text(if(compare)"返回编辑" else "原图对比")}
        }
        Row(Modifier.horizontalScroll(rememberScrollState())){
            listOf("涂鸦","裁剪","旋转","滤镜","调色","文字","标识","标尺","马赛克","水印").forEach{tab->
                FilterChip(selected=section==tab,onClick={section=tab;compare=false;tool=when(tab){"裁剪"->EditTool.Crop;"标尺"->EditTool.Ruler;"文字","标识","水印"->EditTool.Text;"马赛克"->EditTool.Mosaic;else->EditTool.Pen}},label={Text(tab)})
                Spacer(Modifier.width(4.dp))
            }
        }
        when(section){
            "旋转"->Row(Modifier.horizontalScroll(rememberScrollState())){
                TextButton(onClick={commit(PhotoEditEngine.transform(s,90f))}){Text("顺时针90°")}
                TextButton(onClick={commit(PhotoEditEngine.transform(s,-90f))}){Text("逆时针90°")}
                TextButton(onClick={commit(PhotoEditEngine.transform(s,flipX=true))}){Text("水平翻转")}
                TextButton(onClick={commit(PhotoEditEngine.transform(s,flipY=true))}){Text("垂直翻转")}
            }
            "裁剪"->Row(Modifier.horizontalScroll(rememberScrollState())){
                listOf("自由","1:1","4:3","16:9").forEach{r->FilterChip(selected=ratio==r,onClick={ratio=r},label={Text(r)})}
                TextButton(enabled=crop!=null,onClick={crop?.let{commit(PhotoEditEngine.crop(s,it.first,it.second))};crop=null}){Text("应用裁剪")}
            }
            "滤镜"->Row(Modifier.horizontalScroll(rememberScrollState())){
                listOf("原图","鲜艳","黑白","复古","暖色","冷色").forEach{f->FilterChip(selected=s.filter==f,onClick={commit(s.copy(filter=f))},label={Text(f)})}
            }
            "调色"->Column(Modifier.padding(horizontal=12.dp)){
                var kind by remember{mutableStateOf("亮度")}
                var value by remember(kind,s){mutableFloatStateOf(when(kind){"对比度"->s.contrast;"饱和度"->s.saturation;"色温"->s.warmth;else->s.brightness})}
                Row(Modifier.horizontalScroll(rememberScrollState())){listOf("亮度","对比度","饱和度","色温").forEach{k->FilterChip(selected=kind==k,onClick={kind=k},label={Text(k)})}}
                Slider(value=value,onValueChange={value=it},valueRange=if(kind in listOf("对比度","饱和度"))0f..2f else -1f..1f,onValueChangeFinished={commit(when(kind){"对比度"->s.copy(contrast=value);"饱和度"->s.copy(saturation=value);"色温"->s.copy(warmth=value);else->s.copy(brightness=value)})})
            }
            else->Column{
                Row(Modifier.padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("粗细");Slider(value=width,onValueChange={width=it},valueRange=.002f.. .05f,modifier=Modifier.weight(1f))
                    TextButton(onClick={custom=true}){Text("自定义")}
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    listOf(AColor.BLACK,AColor.WHITE,AColor.RED,0xFFFF9900.toInt(),0xFF70B654.toInt(),0xFF4488EE.toInt(),0xFFBB66DD.toInt()).forEach{c->
                        Box(Modifier.size(30.dp).background(Color(c),CircleShape).clickable{color=c},contentAlignment=Alignment.Center){if(color==c)Text("✓",color=if(c==AColor.WHITE)Color.Black else Color.White)}
                    }
                    TextButton(onClick={tool=EditTool.Sample}){Text("吸管")}
                }
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    val tools=when(section){"标尺"->listOf(EditTool.Ruler,EditTool.Adjust,EditTool.Erase);"文字","标识","水印"->listOf(EditTool.Text,EditTool.Adjust,EditTool.Erase);"马赛克"->listOf(EditTool.Mosaic,EditTool.Erase);else->EditTool.entries.filter{it !in listOf(EditTool.Crop,EditTool.Sample)}}
                    tools.forEach{t->FilterChip(selected=tool==t,onClick={tool=t},label={Text(t.label)});Spacer(Modifier.width(4.dp))}
                }
                if(section in listOf("标尺","文字","标识","水印")){
                    Row(Modifier.padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){Text("字号");Slider(value=font,onValueChange={font=it},valueRange=.018f.. .1f,modifier=Modifier.weight(1f))}
                    Text(if(section=="标尺")"拖动标尺后填写实际尺寸；调整标注可移动端点或点击改字。" else "点击图片放置文字。",modifier=Modifier.padding(8.dp),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    label?.let{req->
        AlertDialog(onDismissRequest={label=null},title={Text(if(req.mark.tool==EditTool.Ruler)"输入尺寸" else "输入文字或标识")},text={Column{
            if(req.mark.tool==EditTool.Ruler&&req.index<0)Row(Modifier.horizontalScroll(rememberScrollState())){listOf("长","宽","高","直径","").forEach{v->FilterChip(selected=prefix==v,onClick={prefix=v},label={Text(v.ifEmpty{"无前缀"})})}}
            OutlinedTextField(value=input,onValueChange={input=it},label={Text("填写内容")},singleLine=true)
            if(req.mark.tool==EditTool.Ruler&&req.index<0)Row(Modifier.horizontalScroll(rememberScrollState())){listOf("mm","cm","m","").forEach{v->FilterChip(selected=unit==v,onClick={unit=v},label={Text(v.ifEmpty{"无单位"})})}}
            if(section=="标识")Row(Modifier.horizontalScroll(rememberScrollState())){listOf("✓","✗","⚠","①","②","③","→").forEach{v->TextButton(onClick={input=v}){Text(v)}}}
            if(section=="水印")TextButton(onClick={input=java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.CHINA).format(java.util.Date())}){Text("插入日期")}
        }},confirmButton={TextButton(enabled=input.isNotBlank(),onClick={
            val text=if(req.mark.tool==EditTool.Ruler&&req.index<0)listOf(prefix,input.trim(),unit).filter{it.isNotBlank()}.joinToString(" ")else input
            val mark=req.mark.copy(label=text,textSize=font)
            if(req.index>=0)commit(s.copy(marks=s.marks.mapIndexed{i,m->if(i==req.index)mark else m}))else add(mark)
            label=null
        }){Text("确定")}},dismissButton={TextButton(onClick={label=null}){Text("取消")}})
    }
    if(custom){
        var r by remember{mutableFloatStateOf(AColor.red(color).toFloat())};var g by remember{mutableFloatStateOf(AColor.green(color).toFloat())};var b by remember{mutableFloatStateOf(AColor.blue(color).toFloat())}
        AlertDialog(onDismissRequest={custom=false},title={Text("自定义颜色")},text={Column{
            Box(Modifier.fillMaxWidth().height(32.dp).background(Color(AColor.rgb(r.toInt(),g.toInt(),b.toInt()))))
            Text("红");Slider(r,{r=it},valueRange=0f..255f);Text("绿");Slider(g,{g=it},valueRange=0f..255f);Text("蓝");Slider(b,{b=it},valueRange=0f..255f)
        }},confirmButton={TextButton(onClick={color=AColor.rgb(r.toInt(),g.toInt(),b.toInt());custom=false}){Text("确定")}},dismissButton={TextButton(onClick={custom=false}){Text("取消")}})
    }
    if(confirmExit)AlertDialog(onDismissRequest={confirmExit=false},title={Text("放弃未保存的修改？")},text={Text("原图片不会被修改。")},confirmButton={TextButton(onClick=onBack){Text("放弃修改")}},dismissButton={TextButton(onClick={confirmExit=false}){Text("继续编辑")}})
    notice?.let{AlertDialog(onDismissRequest={notice=null},title={Text("提示")},text={Text(it)},confirmButton={TextButton(onClick={notice=null}){Text("确定")}})}
}
