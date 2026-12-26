# 小李视频 3.0.1 兼容修复（XBPQ / TVBoxOSC 插件）

## 问题
- 导入乐哥 `dj.json`、`qist/jsm.json` 后：XBPQ 站点统一报 `NoClassDefFoundError: com.github.catvod.spider.merge.xbpq.h.a`，Python 站点显示“待连接”，无封面、无目录、无播放。

## 根因
1. 这两份配置的 spider jar 是 TVBoxOSC 风格：加载时调用 `Spider.initApi(SpiderApi)`，宿主需提供 `com.github.catvod.crawler.SpiderApi`（getAddress / getPort / log / multiReq / webParse）。FongMi 风格 catvod 里没有这个类，也没有 `Spider.initApi`，且 JarCatalog 从未注入，所以所有 csp_ 站点在初始化阶段即失败。
2. 站源导入上限写死 100 个。jsm.json 有 154 个站点，其中 16 个可直接连的 CMS 站点排在第 123–139 位，全被截断，导致一个可用目录都没有。

## 改动
- 新增 `catvod/.../crawler/SpiderApi.java`（TVBoxOSC 宿主能力最小实现，getAddress 指向本地 /proxy 服务端口）。
- `Spider.java` 新增 `initApi(SpiderApi)`。
- `JarCatalog` 在 `spider.init(context, ext)` 之前调用 `spider.initApi(new SpiderApi())`（try/catch 包裹，不影响 FongMi 插件）。
- `SourceCatalog` 站源导入上限由 100 提到 400。
- 版本升为 3.0.1（versionCode 70）。

## 仍存在的限制
- Python 站源（dj 3 个、jsm 13 个）仍无运行时，显示“待连接”。
- XBPQ 需要宿主执行网页脚本（/webparse）的场景仍不可用，只看普通 HTTP 接口的站点。
- 配置里本身的 404 死链（如 dj.json 的 `json/五点短剧.json`）无法修复。
