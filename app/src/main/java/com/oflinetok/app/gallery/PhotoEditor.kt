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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import kotlin.math.max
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
    var selectedIndex by remember{mutableIntStateOf(-1)}
    var anchor by remember{mutableStateOf(Offset.Zero)}
    var dragOriginal by remember{mutableStateOf<EditMark?>(null)}
    var magnifier by remember{mutableStateOf<Offset?>(null)}
    var magnifierEnabled by remember{mutableStateOf(true)}
    var dragMoved by remember{mutableStateOf(false)}
    fun commit(next:PhotoEditState){
        val old=state?:return;undo.add(old)
        while(undo.size>8)undo.removeAt(0)
        redo.clear();state=next;changed=true
    }
    fun add(mark:EditMark){state?.let{commit(it.copy(marks=it.marks+mark));selectedIndex=it.marks.size}}
    fun patchSelected(change:(EditMark)->EditMark){
        state?.let{current->if(selectedIndex in current.marks.indices)commit(current.copy(marks=current.marks.mapIndexed{i,m->if(i==selectedIndex)change(m)else m}))}
    }
    fun selectMark(index:Int){
        selectedIndex=index
        state?.marks?.getOrNull(index)?.let{color=it.color;width=it.width;font=it.textSize}
    }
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
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(onClick={leave()},enabled=!saving){Icon(Icons.Filled.Close,"取消")}
            Column(Modifier.weight(1f)){
                Text("图片编辑",style=MaterialTheme.typography.titleMedium)
            }
            Button(enabled=!saving,onClick={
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
                            EditTool.Adjust,EditTool.Text,EditTool.Ruler->{
                                val hit=nearest(latest,a,true)
                                if(hit>=0){
                                    dragIndex=hit;selectedIndex=hit
                                    val mark=latest.marks[hit];draft=mark;dragOriginal=mark;anchor=a;dragMoved=false
                                    val first=(a-mark.points.first()).getDistance();val last=(a-mark.points.last()).getDistance()
                                    dragEnd=if(mark.tool==EditTool.Ruler&&minOf(first,last)<.055f){if(first<last)0 else mark.points.lastIndex}else -1
                                    if(mark.tool==EditTool.Ruler&&dragEnd>=0)magnifier=a
                                }else if(activeTool==EditTool.Ruler){
                                    selectedIndex=-1;draft=EditMark(EditTool.Ruler,listOf(a),activeColor,activeWidth,textSize=activeFont);magnifier=a
                                }else selectedIndex=-1
                            }
                            EditTool.Erase->{val i=nearest(latest,a);if(i>=0)commit(latest.copy(marks=latest.marks.filterIndexed{index,_->index!=i}))}
                            EditTool.Sample->Unit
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
                        if(dragIndex>=0){
                            dragMoved=true
                            val originalMark=dragOriginal?:m
                            if(dragEnd>=0){
                                magnifier=p
                                originalMark.copy(points=originalMark.points.mapIndexed{i,v->if(i==dragEnd)p else v})
                            }else{
                                val delta=p-anchor
                                val dx=delta.x.coerceIn(-originalMark.points.minOf{it.x},1f-originalMark.points.maxOf{it.x})
                                val dy=delta.y.coerceIn(-originalMark.points.minOf{it.y},1f-originalMark.points.maxOf{it.y})
                                originalMark.copy(points=originalMark.points.map{it+Offset(dx,dy)})
                            }
                        }else {
                            if(m.tool==EditTool.Ruler)magnifier=p
                            m.copy(points=if(m.tool in listOf(EditTool.Pen,EditTool.Highlight,EditTool.Glow,EditTool.Chalk,EditTool.Dash,EditTool.Mosaic))m.points+p else listOf(m.points.first(),p))
                        }
                    }
                },onDragEnd={
                    draft?.let{m->
                        if(dragIndex>=0){val idx=dragIndex;if(dragMoved)commit(latest.copy(marks=latest.marks.mapIndexed{i,v->if(i==idx)m else v}));selectedIndex=idx}
                        else if(m.tool==EditTool.Ruler)editLabel(m) else add(m)
                    }
                    draft=null;dragIndex=-1;dragOriginal=null;magnifier=null
                },onDragCancel={draft=null;dragIndex=-1;dragOriginal=null;magnifier=null})
            }.pointerInput(s.bitmap,saving,compare){
                if(saving||compare)return@pointerInput
                detectTapGestures{raw->
                    val b=latest.bitmap;val f=minOf(size.width.toFloat()/b.width,size.height.toFloat()/b.height)
                    val w=b.width*f;val h=b.height*f;val x=(size.width-w)/2;val y=(size.height-h)/2
                    if(raw.x in x..(x+w)&&raw.y in y..(y+h)){
                        val p=Offset((raw.x-x)/w,(raw.y-y)/h)
                        when(activeTool){
                            EditTool.Text,EditTool.Ruler,EditTool.Adjust->{
                                val i=nearest(latest,p,true)
                                if(i>=0)selectMark(i)
                                else{
                                    selectedIndex=-1
                                    if(activeTool==EditTool.Text)editLabel(EditMark(EditTool.Text,listOf(p),activeColor,activeWidth,textSize=activeFont))
                                }
                            }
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
                if(!compare){
                    val nc=c.nativeCanvas
                    val chosen=if(dragIndex>=0)draft else s.marks.getOrNull(selectedIndex)
                    if(chosen!=null&&chosen.tool in listOf(EditTool.Text,EditTool.Ruler)&&tool in listOf(EditTool.Text,EditTool.Ruler,EditTool.Adjust)){
                        val hp=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0xFF65D8FF.toInt();strokeWidth=2f;style=Paint.Style.STROKE}
                        val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=AColor.WHITE}
                        fun x(p:Offset)=r.left+p.x*w
                        fun y(p:Offset)=r.top+p.y*h
                        if(chosen.tool==EditTool.Ruler){
                            chosen.points.take(1).plus(chosen.points.takeLast(1)).forEach{p->
                                nc.drawCircle(x(p),y(p),9.dp.toPx(),fill);nc.drawCircle(x(p),y(p),9.dp.toPx(),hp)
                            }
                        }else{
                            val p=chosen.points.first();val tp=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=minOf(w,h)*chosen.textSize;typeface=if(chosen.bold)android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT}
                            val half=tp.measureText(chosen.label)/2+8.dp.toPx();val halfH=tp.textSize*.65f+8.dp.toPx()
                            nc.save();nc.rotate(chosen.rotation,x(p),y(p))
                            nc.drawRoundRect(RectF(x(p)-half,y(p)-halfH,x(p)+half,y(p)+halfH),6.dp.toPx(),6.dp.toPx(),hp)
                            nc.restore()
                        }
                    }
                    if(magnifierEnabled)magnifier?.let{p->
                        val radius=minOf(66.dp.toPx(),size.width*.22f,size.height*.22f)
                        if(radius>5f){
                            val px=r.left+p.x*w;val py=r.top+p.y*h
                            val cx=if(px<size.width/2)size.width-radius-10.dp.toPx() else radius+10.dp.toPx()
                            val cy=radius+10.dp.toPx()
                            val clip=android.graphics.Path().apply{addCircle(cx,cy,radius,android.graphics.Path.Direction.CW)}
                            nc.save();nc.clipPath(clip);nc.drawColor(AColor.BLACK)
                            nc.translate(cx-px*3f,cy-py*3f);nc.scale(3f,3f)
                            PhotoEditEngine.render(nc,shown,r,draft);nc.restore()
                            val ring=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=AColor.WHITE;style=Paint.Style.STROKE;strokeWidth=3.dp.toPx()}
                            nc.drawCircle(cx,cy,radius,ring)
                            val cross=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0xFF65D8FF.toInt();strokeWidth=1.5.dp.toPx()}
                            nc.drawLine(cx-12.dp.toPx(),cy,cx+12.dp.toPx(),cy,cross);nc.drawLine(cx,cy-12.dp.toPx(),cx,cy+12.dp.toPx(),cross)
                        }
                    }
                }
                if(!compare&&tool==EditTool.Crop)crop?.let{(a,b)->
                    val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=AColor.WHITE;style=Paint.Style.STROKE;strokeWidth=3f;pathEffect=DashPathEffect(floatArrayOf(10f,6f),0f)}
                    c.nativeCanvas.drawRect(r.left+minOf(a.x,b.x)*w,r.top+minOf(a.y,b.y)*h,r.left+maxOf(a.x,b.x)*w,r.top+maxOf(a.y,b.y)*h,p)
                }
            }
        }
        HorizontalDivider(color=Color(0xFF323232))
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(enabled=undo.isNotEmpty()&&!saving,onClick={redo.add(s);state=undo.removeAt(undo.lastIndex);draft=null;crop=null;selectedIndex=-1}){Icon(Icons.Filled.Undo,"撤销")}
            IconButton(enabled=redo.isNotEmpty()&&!saving,onClick={undo.add(s);state=redo.removeAt(redo.lastIndex);draft=null;crop=null;selectedIndex=-1}){Icon(Icons.Filled.Redo,"重做")}
            Spacer(Modifier.weight(1f))
            TextButton(onClick={compare=!compare}){Text(if(compare)"返回编辑" else "原图对比")}
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf("涂鸦","裁剪","旋转","滤镜","调色","文字","标识","标尺","马赛克","水印").forEach{tab->
                EditorTile(tab,sectionIcon(tab),section==tab){section=tab;compare=false;selectedIndex=-1;tool=when(tab){"裁剪"->EditTool.Crop;"标尺"->EditTool.Ruler;"文字","标识","水印"->EditTool.Text;"马赛克"->EditTool.Mosaic;else->EditTool.Pen}}
            }
        }
        Spacer(Modifier.height(8.dp))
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
                    Text("粗细");Slider(value=width,onValueChange={width=it},onValueChangeFinished={patchSelected{it.copy(width=width)}},valueRange=.002f.. .05f,modifier=Modifier.weight(1f))
                    TextButton(onClick={custom=true}){Text("自定义")}
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    listOf(AColor.BLACK,AColor.WHITE,AColor.RED,0xFFFF9900.toInt(),0xFF70B654.toInt(),0xFF4488EE.toInt(),0xFFBB66DD.toInt()).forEach{c->
                        Box(Modifier.size(30.dp).background(Color(c),CircleShape).border(if(color==c)2.dp else 1.dp,if(color==c)Color(0xFF65D8FF) else Color(0xFF777777),CircleShape).clickable{color=c;patchSelected{it.copy(color=c)}},contentAlignment=Alignment.Center){if(color==c)Text("✓",color=if(c==AColor.WHITE)Color.Black else Color.White)}
                    }
                    TextButton(onClick={tool=EditTool.Sample}){Text("吸管")}
                }
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    val tools=when(section){"标尺"->listOf(EditTool.Ruler,EditTool.Adjust,EditTool.Erase);"文字","标识","水印"->listOf(EditTool.Text,EditTool.Adjust,EditTool.Erase);"马赛克"->listOf(EditTool.Mosaic,EditTool.Erase);else->EditTool.entries.filter{it !in listOf(EditTool.Crop,EditTool.Sample)}}
                    tools.forEach{t->EditorTile(t.label,toolIcon(t),tool==t){tool=t};Spacer(Modifier.width(5.dp))}
                }
                if(section in listOf("标尺","文字","标识","水印")){
                    Row(Modifier.padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){Text("字号");Slider(value=font,onValueChange={font=it},onValueChangeFinished={patchSelected{it.copy(textSize=font)}},valueRange=.012f.. .16f,modifier=Modifier.weight(1f))}
                    if(section=="标尺")Row(Modifier.padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                        Text("定位放大镜",modifier=Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                        Switch(checked=magnifierEnabled,onCheckedChange={magnifierEnabled=it})
                    }
                    val picked=s.marks.getOrNull(selectedIndex)
                    if(picked!=null&&picked.tool in listOf(EditTool.Text,EditTool.Ruler)){
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                            TextButton(onClick={editLabel(picked,selectedIndex)}){Text("修改内容")}
                            if(picked.tool==EditTool.Text){
                                TextButton(onClick={patchSelected{it.copy(rotation=it.rotation-15f)}}){Text("左转")}
                                TextButton(onClick={patchSelected{it.copy(rotation=it.rotation+15f)}}){Text("右转")}
                                TextButton(onClick={patchSelected{it.copy(bold=!it.bold)}}){Text(if(picked.bold)"取消加粗"else"加粗")}
                                TextButton(onClick={patchSelected{it.copy(textBackground=!it.textBackground)}}){Text("文字底色")}
                            }
                            TextButton(onClick={val i=selectedIndex;commit(s.copy(marks=s.marks.filterIndexed{idx,_->idx!=i}));selectedIndex=-1}){Text("删除标注",color=MaterialTheme.colorScheme.error)}
                        }
                    }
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
            if(req.index>=0){commit(s.copy(marks=s.marks.mapIndexed{i,m->if(i==req.index)mark else m}));selectedIndex=req.index}else {add(mark);tool=if(mark.tool==EditTool.Ruler)EditTool.Ruler else EditTool.Text}
            label=null
        }){Text("确定")}},dismissButton={TextButton(onClick={label=null}){Text("取消")}})
    }
    if(custom){
        var r by remember{mutableFloatStateOf(AColor.red(color).toFloat())};var g by remember{mutableFloatStateOf(AColor.green(color).toFloat())};var b by remember{mutableFloatStateOf(AColor.blue(color).toFloat())}
        AlertDialog(onDismissRequest={custom=false},title={Text("自定义颜色")},text={Column{
            Box(Modifier.fillMaxWidth().height(32.dp).background(Color(AColor.rgb(r.toInt(),g.toInt(),b.toInt()))))
            Text("红");Slider(r,{r=it},valueRange=0f..255f);Text("绿");Slider(g,{g=it},valueRange=0f..255f);Text("蓝");Slider(b,{b=it},valueRange=0f..255f)
        }},confirmButton={TextButton(onClick={color=AColor.rgb(r.toInt(),g.toInt(),b.toInt());patchSelected{it.copy(color=color)};custom=false}){Text("确定")}},dismissButton={TextButton(onClick={custom=false}){Text("取消")}})
    }
    if(confirmExit)AlertDialog(onDismissRequest={confirmExit=false},title={Text("放弃未保存的修改？")},text={Text("原图片不会被修改。")},confirmButton={TextButton(onClick=onBack){Text("放弃修改")}},dismissButton={TextButton(onClick={confirmExit=false}){Text("继续编辑")}})
    notice?.let{AlertDialog(onDismissRequest={notice=null},title={Text("提示")},text={Text(it)},confirmButton={TextButton(onClick={notice=null}){Text("确定")}})}
}

@Composable
private fun EditorTile(label:String,icon:ImageVector,selected:Boolean,onClick:()->Unit){
    val accent=Color(0xFF65D8FF)
    val bg by animateColorAsState(if(selected)Color(0xFF233C46)else Color(0xFF252525),label="toolColor")
    val scale by animateFloatAsState(if(selected)1f else .94f,spring(),label="toolScale")
    Column(Modifier.width(64.dp).height(61.dp).graphicsLayer{scaleX=scale;scaleY=scale}.background(bg,RoundedCornerShape(16.dp))
        .border(1.dp,if(selected)accent.copy(alpha=.65f)else Color.Transparent,RoundedCornerShape(12.dp)).clickable(onClick=onClick),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
        Icon(icon,label,tint=if(selected)accent else Color(0xFFE5E5E5),modifier=Modifier.size(23.dp))
        Spacer(Modifier.height(4.dp));Text(label,fontSize=11.sp,color=if(selected)accent else Color(0xFFE5E5E5))
    }
}
private fun sectionIcon(s:String):ImageVector=when(s){
    "涂鸦"->Icons.Filled.Brush;"裁剪"->Icons.Filled.Crop;"旋转"->Icons.Filled.RotateRight;"滤镜"->Icons.Filled.FilterVintage;
    "调色"->Icons.Filled.Tune;"文字"->Icons.Filled.TextFields;"标识"->Icons.Filled.EmojiSymbols;"标尺"->Icons.Filled.Straighten;
    "马赛克"->Icons.Filled.BlurOn;else->Icons.Filled.WaterDrop
}
private fun toolIcon(t:EditTool):ImageVector=when(t){
    EditTool.Pen->Icons.Filled.Edit;EditTool.Highlight->Icons.Filled.BorderColor;EditTool.Glow->Icons.Filled.AutoAwesome;
    EditTool.Chalk->Icons.Filled.Brush;EditTool.Dash->Icons.Filled.MoreHoriz;EditTool.Line->Icons.Filled.Remove;
    EditTool.Arrow->Icons.Filled.NorthEast;EditTool.Rect->Icons.Filled.CropSquare;EditTool.RoundRect->Icons.Filled.CheckBoxOutlineBlank;
    EditTool.Oval->Icons.Filled.Circle;EditTool.Ruler->Icons.Filled.Straighten;EditTool.Text->Icons.Filled.TextFields;
    EditTool.Mosaic->Icons.Filled.BlurOn;EditTool.Erase->Icons.Filled.Backspace;EditTool.Adjust->Icons.Filled.OpenWith;
    EditTool.Sample->Icons.Filled.Colorize;EditTool.Crop->Icons.Filled.Crop
}
