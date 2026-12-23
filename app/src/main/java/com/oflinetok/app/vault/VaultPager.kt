package com.oflinetok.app.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal fun VaultPager(entries:List<VaultEntry>,opened:String,store:VaultStore,secret:ByteArray,cache:VaultThumbCache,onPage:(VaultEntry)->Unit,modifier:Modifier=Modifier,
    controlsVisible:Boolean=true,onToggleControls:()->Unit={},onInteraction:()->Unit={},onHoldControls:(Boolean)->Unit={}){
    val pager=rememberPagerState(initialPage=entries.indexOfFirst{it.id==opened}.coerceAtLeast(0)){entries.size}
    val current=entries.getOrNull(pager.settledPage)
    val callback by rememberUpdatedState(onPage)
    LaunchedEffect(current?.id){current?.let(callback)}
    val page: @Composable (Int) -> Unit = {index->
        entries.getOrNull(index)?.let{entry->
            if(index==pager.settledPage) key(entry.id){VaultPreview(store,secret,entry,Modifier.fillMaxSize(),controlsVisible,onToggleControls,onInteraction,onHoldControls)}
            else VaultCover(VaultTile("vault:"+entry.id,entry.name,entry.photo,entry=entry),store,secret,cache,Modifier.fillMaxSize())
        }
    }
    if(entries.firstOrNull()?.photo==true)
        HorizontalPager(state=pager,key={entries[it].id},beyondViewportPageCount=1,modifier=modifier.background(Color.Black)){page(it)}
    else VerticalPager(state=pager,key={entries[it].id},beyondViewportPageCount=1,modifier=modifier.background(Color.Black)){page(it)}
}
