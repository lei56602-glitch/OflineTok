package com.oflinetok.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val MediaBackground=Color(0xFF101216)
internal val MediaSurface=Color(0xFF20242B)
internal val MediaAccent=Color(0xFF65D8FF)
internal val MediaMuted=Color(0xFF929AA5)

@Composable
internal fun MediaHeader(title:String,count:Int,actions:@Composable RowScope.()->Unit={}){
    Row(Modifier.fillMaxWidth().padding(start=20.dp,end=8.dp,top=6.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically){
        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Text(title,color=Color(0xFFF2F5F9),fontSize=28.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.5).sp)
            Surface(color=MediaSurface,shape=CircleShape){Text(count.toString(),Modifier.padding(horizontal=10.dp,vertical=4.dp),color=MediaMuted,style=MaterialTheme.typography.labelMedium)}
        }
        actions()
    }
}

@Composable
internal fun MediaSearch(value:String,onChange:(String)->Unit,modifier:Modifier=Modifier,hint:String="搜索"){
    TextField(value=value,onValueChange=onChange,modifier=modifier,singleLine=true,
        shape=RoundedCornerShape(20.dp),placeholder={Text(hint,color=MediaMuted)},
        leadingIcon={Icon(Icons.Filled.Search,null,tint=MediaMuted,modifier=Modifier.size(22.dp))},
        trailingIcon={if(value.isNotEmpty())IconButton(onClick={onChange("")}){Icon(Icons.Filled.Close,"清除",modifier=Modifier.size(19.dp))}},
        colors=TextFieldDefaults.colors(focusedContainerColor=MediaSurface,unfocusedContainerColor=MediaSurface,
            focusedTextColor=Color.White,unfocusedTextColor=Color.White,cursorColor=MediaAccent,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent))
}

@Composable
internal fun MediaRoundAction(icon:ImageVector,label:String,onClick:()->Unit,enabled:Boolean=true,active:Boolean=false){
    val tint by animateColorAsState(if(active)MediaAccent else Color(0xFFDEE3EA),label="actionTint")
    IconButton(onClick=onClick,enabled=enabled,modifier=Modifier.padding(3.dp).size(42.dp).background(MediaSurface,CircleShape)){
        Icon(icon,label,tint=if(enabled)tint else MediaMuted,modifier=Modifier.size(21.dp))
    }
}

@Composable
internal fun MediaSelectionMark(checked:Boolean,modifier:Modifier=Modifier){
    val scale by animateFloatAsState(if(checked)1f else .82f,spring(dampingRatio=Spring.DampingRatioMediumBouncy,stiffness=Spring.StiffnessMedium),label="checkScale")
    Box(modifier.graphicsLayer{scaleX=scale;scaleY=scale}.size(26.dp)
        .background(if(checked)MediaAccent else Color.Black.copy(alpha=.38f),CircleShape)
        .border(1.5.dp,if(checked)MediaAccent else Color.White.copy(alpha=.9f),CircleShape),contentAlignment=Alignment.Center){
        if(checked)Icon(Icons.Filled.Check,"已选中",tint=Color(0xFF101216),modifier=Modifier.size(18.dp))
    }
}

/** A single shared permission sheet; the Android permission dialog remains authoritative. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaAccessSheet(photo:Boolean,onDismiss:()->Unit,onRequest:()->Unit,onSettings:(()->Unit)?=null){
    val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    ModalBottomSheet(onDismissRequest=onDismiss,sheetState=sheet,containerColor=MediaSurface,
        shape=RoundedCornerShape(topStart=32.dp,topEnd=32.dp),dragHandle={BottomSheetDefaults.DragHandle(color=MediaMuted.copy(alpha=.5f))}){
        Column(Modifier.fillMaxWidth().padding(horizontal=26.dp).navigationBarsPadding().padding(bottom=20.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Box(Modifier.size(88.dp),contentAlignment=Alignment.Center){
                Box(Modifier.size(84.dp).background(Brush.linearGradient(listOf(MediaAccent.copy(alpha=.18f),Color(0xFF303B55))),RoundedCornerShape(28.dp)))
                Icon(if(photo)Icons.Filled.PhotoLibrary else Icons.Filled.VideoLibrary,null,tint=MediaAccent,modifier=Modifier.size(40.dp))
                Box(Modifier.align(Alignment.BottomEnd).size(32.dp).background(MediaAccent,CircleShape).border(3.dp,MediaSurface,CircleShape),contentAlignment=Alignment.Center){
                    Icon(Icons.Filled.LockOpen,null,tint=MediaBackground,modifier=Modifier.size(17.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(if(photo)"访问图片"else"访问视频",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
            Spacer(Modifier.height(20.dp))
            Button(onClick=onRequest,shape=RoundedCornerShape(19.dp),modifier=Modifier.fillMaxWidth().height(54.dp)){
                Icon(Icons.Filled.Check,null,modifier=Modifier.size(20.dp));Spacer(Modifier.width(8.dp));Text("允许访问")
            }
            if(onSettings!=null)TextButton(onClick=onSettings){Icon(Icons.Filled.Settings,"应用设置",modifier=Modifier.size(18.dp))}
        }
    }
}
