# 小李视频 preview49 · 第二阶段：完善播放源兼容性

对照 TV 仓库（fongmi 分支）`BaseLoader` 的实际规则修了三类源兼容问题：

## 1. JS / JAR 识别规则对齐 FongMi
- FongMi `BaseLoader.isJs(api)` 只看 api 是否包含 `.js`，不看 `type`；`isCsp(api)` 只看 api 是否以 `csp_` 开头。
- 以前小李视频只在 `type == 3` 时才把 `.js` 站源交给 QuickJS，配置里没写 type 或写 0/1 的 JS 站源会被误当成 CMS 接口，报“接口未返回兼容的媒体目录”。
- 现在只要 api 是 `.js` / `.mjs` / `.cjs`（可带 `?ver=1`、`/v1` 这类后缀）就走内置 QuickJS；`.json` 不会误判。
- `csp_` 开头的站源不再要求 type == 3，有 `spider` jar（站点自带 `jar` 或配置顶层 `spider`）就走 JAR 引擎。

## 2. 导入预览状态修正
- 导入前预览里，JS 站源以前显示“不支持”，现在和 JAR / CMS 一样显示“待验证（支持）”。
- 没有可用运行时或缺少必要文件时给出明确提示：
  - `node:` 开头：提示当前版本没有内置 Node.js 运行时。
  - `csp_` 站源但配置里没有 jar：提示缺少 spider 插件 jar。

## 3. 类型自动识别（直播 / 电影 / 电视剧 / 短剧）
- 除了站名和 key，现在也会看配置里的 `categories` 分类名。
- 短剧：短剧 / 微短剧 / 爽剧 / shortdrama。
- 短视频：短视频 / shortvideo。
- 直播：直播 / iptv / 卫视 / 央视 / 电视台。
- 媒体库：媒体库 / jellyfin / webdav / emby / plex。
- 其余归为影视点播（电影、电视剧默认都在这里）。

## 测试
- `SourceImportRulesTest`、`SourceEngineTest` 增加 JS / `.json` / `node:` 识别和分类识别用例。
- 本地 `:app:testDebugUnitTest --tests "*SourceImportRulesTest" --tests "*SourceEngineTest"` 通过。

## 还没做（后续阶段）
- 直播条目里 `lives[].api` 走插件（csp_/js）的直播站源尚未接入。
- 第四阶段：播放地址解析链（parse/jx/headers）。
