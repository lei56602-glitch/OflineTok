import pathlib
p=pathlib.Path("app/src/main/java/com/oflinetok/app/sources/NetworkDetailPlayer.kt")
s=p.read_text(encoding="utf-8")
reps=[
("private fun rememberSourceFullscreen():Pair<Boolean,(Boolean)->Unit>{",
 "private fun rememberSourceFullscreen(portrait:Boolean=false):Pair<Boolean,(Boolean)->Unit>{"),
("    var fullscreen by remember{mutableStateOf(false)}\n    DisposableEffect(activity){",
 "    var fullscreen by remember{mutableStateOf(portrait)}\n    DisposableEffect(activity){"),
("activity?.requestedOrientation=if(enabled)ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else prior",
 "activity?.requestedOrientation=if(enabled)if(portrait)ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else prior"),
("    val (fullscreen,setFullscreen)=rememberSourceFullscreen()\n    fun pickEpisode",
 "    // 短剧默认竖屏全屏播放；其余类型保持横屏全屏。\n    val (fullscreen,setFullscreen)=rememberSourceFullscreen(item.kind==SourceKind.Drama)\n    fun pickEpisode"),
]
for a,b in reps:
    assert s.count(a)==1,a
    s=s.replace(a,b)
p.write_text(s,encoding="utf-8")

g=pathlib.Path("app/build.gradle.kts")
t=g.read_text(encoding="utf-8")
for a,b in [("versionCode = 66","versionCode = 67"),('versionName = "3.0-preview50"','versionName = "3.0-preview51"')]:
    assert t.count(a)==1,a
    t=t.replace(a,b)
g.write_text(t,encoding="utf-8")

doc=pathlib.Path("docs/playback-preview51.md")
doc.parent.mkdir(parents=True,exist_ok=True)
doc.write_text("""# 小李视频 3.0-preview51（第四阶段：播放能力）

本阶段补齐短剧竖屏播放；其余播放能力（解析链、多线路、自动连播）在现网代码中已具备，本次未改动。

## 本次改动
- 短剧（源类型「短剧」/Drama）进入播放页默认竖屏全屏：`rememberSourceFullscreen(portrait)` 竖屏时申请 SENSOR_PORTRAIT，退出全屏恢复原方向；其他类型仍为横屏全屏 SENSOR_LANDSCAPE。
- 自动连播下一集时保持竖屏全屏状态。
- versionCode 66 -> 67，versionName 3.0-preview51。

## 现状核对（沿用已有实现，未改）
- 解析链：playerContent 返回 parse/jx/url/header 后按规则执行 JSON 解析接口 -> type 0 网页嗅探 -> WebView 嗅探兜底（SourcePlayResolver/SourceParser/TvBoxPlay）。
- 多线路：同集线路可手动切换，播放失败自动尝试未试过的线路（SourceBrowsePolicy.nextUntriedLineIndex）。
- 自动选集：onEnd 通过 nextPlayableEpisodeIndex 跳下一个有可播放线路的集。

## 未验证/风险
- 短剧竖屏属于界面与方向逻辑改动，只做了本地 :app:compileDebugKotlin 编译和 CI 构建，未真机验证旋转切换与切集表现。
""",encoding="utf-8")
print("stage4 patched")
