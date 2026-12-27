package com.oflinetok.app.sources

/** Builds the import-result dialog text; failures stay visible even when some sources are ready. */
internal fun sourceImportMessage(imported:List<MediaSource>):String{
    val summary=imported.groupBy{it.state}
    val ready=summary[SourceImportState.Ready].orEmpty().size
    val pending=summary[SourceImportState.Unsupported].orEmpty().size
    val failedRows=imported.filter{it.state==SourceImportState.Failed}
    val failed=failedRows.size
    val lazy=imported.count{it.pendingCatalogLoad}
    return buildString{
        append(if(lazy>0)"已保存 ${imported.size} 个播放源，其中 ${ready-lazy} 个目录已加载、${lazy} 个点开站源时自动加载"
            else "已保存 ${imported.size} 个播放源，其中 ${ready} 个可用目录")
        if(pending>0)append("，${pending} 个待适配")
        if(failed>0)append("，${failed} 个接口不可用")
        val samples=failedRows.filter{it.notice.isNotBlank()}.take(3)
        when{
            failed>0&&samples.isNotEmpty()->{
                append("。\n失败原因：")
                samples.forEach{source->append("\n· “${source.name.take(18)}”：${source.notice.take(180)}")}
                if(failed>samples.size)append("\n…另有 ${failed-samples.size} 个接口不可用")
            }
            ready==0&&failed>0->append("。\n插件没有返回目录，可进入“管理播放源”查看每个站点的详情。")
            ready==0&&pending>0->append("。\n这些站点依赖 Python/Node.js/JS 等插件运行时，当前内置引擎还不能运行。")
            lazy>0&&failed==0&&pending==0->append("。\n站点已接入，点开某个站源时自动加载目录；导入不再逐个等待站点。")
            else->append("。\n已按类型分流；实际媒体播放以接口返回为准。")
        }
    }
}
