# TVBoxOSC 播放方案移植说明（小李视频 3.0-preview32）

来源参考：开源项目 TVBoxOSC / TVBoxOS（`PlayFragment.initParse/doParse`、`SourceViewModel.getPlay`、`DefaultConfig.snifferMatch`）。

## 已移植的播放链路

1. 解析配置：导入播放源时读取顶层 `parses`（解析接口）、`flags`（平台标识）以及站点 `playUrl`，随播放源持久化保存。
2. 地址判定：站点 `playUrl` 非空或 CMS 返回的地址不是视频格式（m3u8/mp4/flv 等）时，走解析；本身是视频直链则直接播放。
3. 解析规则选择：`json:` 强制走指定 JSON 解析接口；`parse:名称` 按名称找解析接口；其他 `playUrl` 作为网页嗅探前缀；未指定时先用 `flag` 匹配的接口，再依次尝试全部 Type 1（JSON 接口）和 Type 0（网页嗅探）。
4. Type 1 JSON 解析：`接口地址 + URL编码后的播放页地址`（支持 `{url}` 占位），解析返回的 `url`/`data.url`/`video://`/`parse=1`。
5. Type 0 网页嗅探：用 1x1 隐藏 WebView 加载播放页，拦截 m3u8/mp4/flv 等媒体请求，并注入 JS 钩子监听 XHR/fetch、扫描页面内视频地址、自动点击播放按钮。
6. Type 4 运行时：`catalog` ContentProvider 新增 `player` 方法，返回完整的 `parse/jx/url/header/playUrl`，`video://` 和清晰度数组按 TVBox 规则归一化。
7. 请求头：解析出的 Referer、Cookie、User-Agent 等会传给 ExoPlayer 和 VLC；所有解析都失败时会再嗅探一次原页面作为兜底。

## 未移植的部分

可执行插件引擎（spider JAR/DEX、drpy JS、Python、QuickJS 等）未移植：本应用仍然不下载、不执行第三方脚本插件；Type 3 等执行型站点仍显示为不支持。
