package com.oflinetok.app.sources

/** Independent playback projects. Source identity and the public/private boundary remain unchanged. */
internal enum class SourceProject(val kinds:List<SourceKind>){
    OnDemand(listOf(SourceKind.Film,SourceKind.Drama,SourceKind.Video)),
    Live(listOf(SourceKind.Live)),
    Other(listOf(SourceKind.Web,SourceKind.Plugin));

    companion object{
        fun of(kind:SourceKind):SourceProject=entries.first{kind in it.kinds}
        fun hasKind(source:MediaSource,kind:SourceKind):Boolean=source.kind==kind||source.items.any{it.kind==kind}
    }
}
