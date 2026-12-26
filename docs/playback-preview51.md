# 小李视频 3.0-preview51（第四阶段：播放能力）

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
