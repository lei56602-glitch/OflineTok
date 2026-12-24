package com.oflinetok.app.sources

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.oflinetok.app.ui.MediaMuted

/** Prefer the supplied artwork, then the matching EPG logo, then a stable placeholder. */
@Composable
internal fun SourceCover(item:SourceMedia,fallbackCover:String="",modifier:Modifier=Modifier,isPreview:Boolean=false,sourceId:String=""){
    val context=LocalContext.current
    val auth by produceState<SourceAccess?>(if(sourceId.isBlank())SourceAccess()else null,sourceId){value=if(sourceId.isBlank())SourceAccess()else withContext(Dispatchers.IO){SourceAccessStore(context).get(sourceId)}}
    val live=item.kind==SourceKind.Live
    val candidates=remember(item.cover,fallbackCover){
        listOf(item.cover,fallbackCover).map{SourceArtwork.resolve("",it)}.filter{it.isNotBlank()}.distinct()
    }
    var index by remember(candidates){mutableIntStateOf(0)}
    val address=candidates.getOrNull(index)
    var success by remember(address){mutableStateOf(false)}
    Box(modifier,contentAlignment=Alignment.Center){
        if(!success){
            Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)){
                Icon(if(live)Icons.Filled.LiveTv else Icons.Filled.Movie,null,tint=MediaMuted,modifier=Modifier.size(if(isPreview)52.dp else 30.dp))
                if(live)Text(item.title,color=MediaMuted,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        if(address!=null&&auth!=null)key(address,sourceId){
            val scoped=auth?.headers(address).orEmpty().isNotEmpty()
            val request=remember(context,address,scoped,sourceId){CoverPrefetcher.request(context,address,if(scoped)sourceId else "")}
            AsyncImage(model=request,contentDescription=item.title,
                modifier=Modifier.fillMaxSize().then(if(live&&!isPreview)Modifier.padding(horizontal=10.dp,vertical=8.dp) else Modifier),
                contentScale=if(live||isPreview)ContentScale.Fit else ContentScale.Crop,
                onSuccess={if(candidates.getOrNull(index)==address)success=true},
                onError={if(candidates.getOrNull(index)==address){success=false;index++}})
        }
    }
}
