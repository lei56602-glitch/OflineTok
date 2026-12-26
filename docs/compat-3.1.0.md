# 小李视频 3.1.0：接入 FongMi Node.js 运行时、SpiderApi.webParse 与加固插件说明

## 改了什么
- **Node.js 站源（`node:` 开头）**
  - app 侧 `SourceEngine` 新增 `Node` 引擎；`SourceCatalog` 识别 `node:` 站源（相对脚本地址按配置地址补全），交给 `SourceRuntimeClient.registerNode`。
  - `spider-runtime` 新增 `NodeCatalog`：确认 FongMi Node.js 运行时模块 `com.fongmi.runtime.nodejs` 已安装且签名一致后，经 `RuntimeModule.NODEJS.entry(NodeRuntimeApi.class).create(context, callback)` 创建 Client，用 `client.spider(api)` 取站点并缓存；本地 `/proxy?siteKey=...` 也能转发到 Node 站点。
  - 新增宿主服务 `com.fongmi.android.tv.api.node.NodeService`（`android:process=":nodejs"`，`exported=false`，`stopWithTask=true`）：类名、进程名、启动 Action `com.fongmi.nodejs.START` 与 FongMi TV 一致，Node 模块内部按类名绑定它，并在 :nodejs 进程里调用 `RuntimeModule.NODEJS.entry(...).startProcess(...)`。
  - `RegistrationStore`/`CatalogProvider` 新增站点类型 `node`；`SourceScreen` 管理播放源新增「安装Node.js引擎」按钮（`NodeModuleInstaller`，下载 `runtime-module` release 里重新签名的 `runtime-nodejs-1.0.9-{arm64-v8a,armeabi-v7a}.apk`）。
  - 发布工作流 `publish-runtime.yml` 扩展为同时用本项目密钥重签并发布 Python 1.1.5 与 Node.js 1.0.9 两个模块（两 ABI）。
- **SpiderApi.webParse（XBPQ 等插件把网页交给宿主嗅探）**
  - `TvBoxPlay.decodeWebParse` 解析 `proxy://webparse?flag=...&url=<base64url>`，`runtimeCandidate` 识别后标记 `webParse=true`；`SourcePlayResolver` 收到该标记时直接用 WebView 嗅探页面并返回媒体地址（失败给出“网页解析没有拿到视频地址”）。
  - 插件返回本地 `http://127.0.0.1:<port>/proxy?...` 代理地址时，不再误送进解析器/WebView。
- **加固类 JAR（饭太硬 `fty.json` 的 `csp_*Guard`）**
  - 加载流程已与 FongMi 对齐：`DexClassLoader` → 反射 `com.github.catvod.spider.Init.init(Context)`（传入 :catalog 进程的 Application，满足加固壳的 `check-cast Application`）→ 反射 `com.github.catvod.spider.Proxy.proxy(Map)` → 实例化 `com.github.catvod.spider.<Name>` 并 `initApi(new SpiderApi())`、`init(context, ext)`。
  - 本版没有为加固壳增加额外私有逻辑；它依赖的 `Runtime.context()`、`RuntimeModule.readAsset/writeAtomically`、`Spider.close()` 等宿主类已核对全部存在。
- 版本 3.1.0（versionCode 72）；混淆规则保留 `com.fongmi.android.tv.api.node.**`。

## 已验证
- 本地 `:spider-runtime:testDebugUnitTest` 与 `:app:testDebugUnitTest`（TvBoxPlayTest 10 项、SourceEngineTest 4 项等）通过；新增 `webParse` 解码/本地代理候选测试；本地 `assembleRelease` 通过。

## 未验证 / 限制
- 没有真机/模拟器：Node.js 模块的 :nodejs 进程启动、Node 子进程、站源目录/播放全链路未实跑，需要在手机上安装「Node.js 引擎」后点「重新识别」验证。
- :catalog 进程没有界面/WebView，Node 脚本回调的 `getCookie` 返回空串、`setCookie`/`openWeb`/`danmuPush`/`getPlayInfo` 返回失败；`getUserAgent` 返回固定 UA。
- `webParse` 的 `flag` 仅原样透传给后续解析规则匹配，具体含义以插件为准。
- 饭太硬这类加固 JAR 仍未真机验证；若失败，请把「管理播放源」里该站点的报错文字发来定位。
- Thunder/MPV/OCR/Silero/NewPipe/QuickJS 等其余 FongMi 运行时模块本次未接入（与站源加载无关）。