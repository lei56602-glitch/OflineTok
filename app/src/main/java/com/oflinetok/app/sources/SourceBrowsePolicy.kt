package com.oflinetok.app.sources

import org.json.JSONObject
import java.util.Locale

/** Optional catalogue fields are backward compatible; absent values are never fabricated. */
internal data class SourceMetadata(val year:String="",val area:String="",val genre:String="",val director:String="",val actors:String="",val remarks:String="",val score:String=""){
    fun merge(fallback:SourceMetadata)=SourceMetadata(year.ifBlank{fallback.year},area.ifBlank{fallback.area},genre.ifBlank{fallback.genre},director.ifBlank{fallback.director},actors.ifBlank{fallback.actors},remarks.ifBlank{fallback.remarks},score.ifBlank{fallback.score})
    fun json()=JSONObject().put("year",year).put("area",area).put("genre",genre).put("director",director).put("actors",actors).put("remarks",remarks).put("score",score)
    companion object{
        fun parse(o:JSONObject?):SourceMetadata{
            fun field(vararg keys:String)=keys.firstNotNullOfOrNull{k->o?.optString(k)?.takeIf{it.isNotBlank()&&it!="null"}}.orEmpty()
            return SourceMetadata(field("vod_year","year","productionYear"),field("vod_area","area","region"),field("vod_class","genre","genres","type_name"),field("vod_director","director"),field("vod_actor","actors","actor","cast"),field("vod_remarks","remarks","duration"),field("vod_score","score","rating").takeUnless{it.toDoubleOrNull()==0.0}.orEmpty())
        }
    }
}
/** A site registered by import but not yet opened: its plugin/catalog loads on demand. */
internal val MediaSource.lazyCatalogSource:Boolean
    get()=state==SourceImportState.Ready&&items.isEmpty()&&categories.isEmpty()&&
        ((runtimeId.isNotBlank()&&runtimeVersion==2)||(engine==SourceEngine.Playlist&&kind==SourceKind.Live&&url.isNotBlank()))
internal val MediaSource.pendingCatalogLoad:Boolean get()=lazyCatalogSource&&notice.isBlank()
internal object SourceBrowsePolicy{
    const val ALL_STATIONS="__all_stations__"
    fun itemAvailable(item:SourceMedia):Boolean=when(item.kind){
        SourceKind.Plugin->false
        SourceKind.Web->item.externalUrl.isNotBlank()
        else->item.episodes.any{it.lines.isNotEmpty()}||item.remoteId.isNotBlank()||(item.externalUrl.isNotBlank()&&SourceCatalog.allowed(item.externalUrl))
    }
    fun stationAvailable(source:MediaSource,kind:SourceKind)=source.state==SourceImportState.Ready&&kind!=SourceKind.Plugin&&SourceProject.hasKind(source,kind)&&(source.items.any{it.kind==kind&&itemAvailable(it)}||source.cms&&source.categories.isNotEmpty()||source.lazyCatalogSource)
    fun selectedStation(stations:List<MediaSource>,requested:String?):String?=if(requested==ALL_STATIONS)null else requested?.takeIf{id->stations.any{it.id==id}}?:stations.firstOrNull()?.id
    fun sameTitle(a:SourceMedia,b:SourceMedia):Boolean{
        fun normalize(s:String)=s.trim().lowercase(Locale.ROOT).replace(Regex("[\\p{P}\\s]+"),"")
        val first=normalize(a.title);val second=normalize(b.title)
        if(first.isBlank()||first!=second||a.kind!=b.kind)return false
        return a.metadata.year.isBlank()||b.metadata.year.isBlank()||a.metadata.year==b.metadata.year
    }
    fun columns(widthDp:Int,landscape:Boolean)=if(landscape)(widthDp/118).coerceIn(3,7)else 3
    fun nextLineIndex(previousName:String,episode:SourceEpisode):Int=episode.lines.indexOfFirst{it.name==previousName}.coerceAtLeast(0)

    /**
     * FongMi-style bounded line fallback. Never retry a URL already tried in this
     * episode, never cycle endlessly, and never autoplay an external page.
     */
    fun nextUntriedLineIndex(episode:SourceEpisode,current:Int,attempted:Set<String>):Int?{
        val lines=episode.lines
        if(lines.size<2)return null
        val start=current.coerceIn(0,lines.lastIndex)
        return (1 until lines.size).map{(start+it)%lines.size}.firstOrNull{index->
            val line=lines[index]
            !line.external&&line.url.isNotBlank()&&line.url !in attempted
        }
    }

    /** Keep alternative providers for the same episode rather than dropping backup lines. */
    fun mergeEpisodeLines(episodes:List<SourceEpisode>):List<SourceEpisode> =
        episodes.groupBy{it.title}.map{(title,group)->
            SourceEpisode(title,group.flatMap{it.lines}.distinctBy{it.name to it.url})
        }

    /** Autoplay only a later episode playable inside the app; never launch an external page. */
    fun nextPlayableEpisodeIndex(current:Int,episodes:List<SourceEpisode>):Int? =
        ((current+1) until episodes.size).firstOrNull{index->
            episodes[index].lines.any{!it.external&&it.url.isNotBlank()}
        }
}
