package com.oflinetok.app.gallery

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.oflinetok.app.ui.OflineTokTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class ExternalPhotoActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val uri=intent?.data
        val mime=intent?.type
        setContent{OflineTokTheme{ExternalPhotoScreen(uri,mime){finish()}}}
    }
}
@Composable
private fun ExternalPhotoScreen(uri:Uri?,mime:String?,close:()->Unit){
    val context=LocalContext.current
    var photo by remember(uri){mutableStateOf<GalleryPhoto?>(null)}
    var loaded by remember(uri){mutableStateOf(false)}
    var edit by remember{mutableStateOf(false)}
    LaunchedEffect(uri){
        photo=withContext(Dispatchers.IO){
            runCatching{
                require(uri!=null&&(uri.scheme=="content"||uri.scheme=="file"))
                val type=context.contentResolver.getType(uri)?:mime.orEmpty()
                require(type.startsWith("image/"))
                var name=uri.lastPathSegment?.substringAfterLast('/')?:"外部图片"
                var length=0L
                if(uri.scheme=="file"){
                    val file=File(requireNotNull(uri.path));require(file.isFile&&file.canRead());name=file.name;length=file.length()
                }else{
                    context.contentResolver.openFileDescriptor(uri,"r")?.use{}?:error("无权读取")
                    context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{
                        if(it.moveToFirst()){name=it.getString(0)?:name;length=it.getLong(1)}
                    }
                }
                GalleryPhoto(uri.toString().hashCode().toLong(),uri,name,type,"external","外部图片",0,0,length,0,0,if(uri.scheme=="file")uri.path else null)
            }.getOrNull()
        };loaded=true
    }
    val item=photo
    if(item!=null){
        if(edit)PhotoEditor(item,onBack={edit=false},onSaved={edit=false})
        else PhotoViewer(listOf(item),item.uri,onPage={},onBack=close,onManage={},onEdit={edit=true},manageAllowed=false)
    }else Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center){
        if(loaded)Column(horizontalAlignment=Alignment.CenterHorizontally){Text("无法打开图片");TextButton(onClick=close){Text("返回")}}else CircularProgressIndicator()
    }
}
