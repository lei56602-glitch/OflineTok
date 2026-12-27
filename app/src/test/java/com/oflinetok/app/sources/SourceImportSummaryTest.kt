package com.oflinetok.app.sources

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceImportSummaryTest{
    private fun source(id:String,name:String,state:SourceImportState,notice:String="")=
        MediaSource(id,name,"",SourceKind.Film,emptyList(),state=state,notice=notice)

    @Test fun keepsFailureReasonWhenSomeSourcesAreReady(){
        val message=sourceImportMessage(listOf(
            source("a","饭太硬示例",SourceImportState.Failed,"插件运行失败：UnsatisfiedLinkError: dlopen failed: 16 KB"),
            source("b","能用站点",SourceImportState.Ready)
        ))
        assertTrue(message.contains("其中 1 个可用目录"))
        assertTrue(message.contains("1 个接口不可用"))
        assertTrue(message.contains("失败原因"))
        assertTrue(message.contains("饭太硬示例"))
        assertTrue(message.contains("16 KB"))
        assertFalse(message.contains("已按类型分流"))
    }

    @Test fun limitsFailureSamplesAndCountsTheRest(){
        val rows=(1..5).map{source("s$it","站点$it",SourceImportState.Failed,"失败原因$it")}
        val message=sourceImportMessage(rows)
        assertTrue(message.contains("站点1"))
        assertTrue(message.contains("站点3"))
        assertFalse(message.contains("站点4"))
        assertTrue(message.contains("另有 2 个接口不可用"))
    }

    @Test fun lazyRegisteredSitesSayCatalogLoadsWhenOpened(){
        val pending=MediaSource("runtime","待加载站点","",SourceKind.Film,emptyList(),state=SourceImportState.Ready,
            runtimeId="00000000-0000-0000-0000-000000000001",runtimeVersion=2,cms=true)
        val message=sourceImportMessage(listOf(pending))
        assertTrue(message.contains("自动加载"))
        assertFalse(message.contains("失败原因"))
    }

    @Test fun allReadyKeepsOriginalHint(){
        val message=sourceImportMessage(listOf(source("a","正常站点",SourceImportState.Ready)))
        assertTrue(message.contains("其中 1 个可用目录"))
        assertTrue(message.contains("已按类型分流"))
    }
}
