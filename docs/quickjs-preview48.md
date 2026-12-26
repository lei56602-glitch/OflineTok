# 小李视频 preview48 · 第一阶段：完善 CatVod 运行引擎

## 这一阶段做了什么

把 TV（FongMi fongmi 分支）里的完整 QuickJS 宿主整体搬进小李视频，替换掉 preview44～47 那个只能跑同步脚本的简易桥。

新增 `:quickjs` 模块（来自 TV 仓库 `quickjs/`，Java 源码 + `assets/js` 脚本 + 原生库）：

- **异步 JS 接口**：支持 `async/await`、`Promise`，站点方法可以是 `async function`，结果通过 QuickJS 作业队列等待完成，单个 VOD 调用超时 30 秒（与 TV `Constant.TIMEOUT_VOD` 一致）。
- **模块加载**：支持 `import ... from 'catvod'`、`import ... from 'catvod:host'`、`import ... from 'assets://js/lib/net.js'`、相对路径模块、远程 HTTPS 模块和字节码缓存；`catvod.js` / `net.js` / `spider.js` / `dialog.js` 以及 `cheerio.min.js`、`crypto-js.js`、`gbk.js` 都随 APK 一起打包。
- **补齐 FongMi 常用运行接口**：`host`（`net.req` / `net.get` / `net.post` / `net.json` / `ws` / `sleep` / `stream` / `proxyUrl` / `openWeb` / `dialog` / cookie / userAgent / 缓存 / `joinUrl` / `md5` / `aes` / `html` 解析等），以及 `globalThis.spider` 写法和 `export default class extends Spider` 写法两种站源。
- **网络请求**：不再限制只能访问同源地址，JS 站源可以像 TV 一样请求任意 HTTP/HTTPS 接口；入口脚本地址仍然只允许 HTTPS `.js` / `.mjs`。

## 保留与变化

- 站源注册、目录/详情/播放调用协议（`CatalogProvider` / `RuntimeProtocol`）不变，JAR 站源、CMS、XML、直播等其它引擎不变。
- 原 `QuickJsHttpBridge`、`QuickJsModuleBundle`、`XiaoLiModuleContext`（同步同源桥）和 `io.github.taoweiji.quickjs:quickjs-android` 依赖已移除。
- QuickJS 原生库和 wrapper 不写入仓库：构建前执行 `tools/fetch-quickjs-libs.sh`，从 TV 仓库固定提交 `230763ca99d8f99d25f7674d6845210d01cbd397` 拉取 `wrapper-java.jar` 和 `libquickjs-wrapper.so`（arm64-v8a / armeabi-v7a）。

## 测试

- JVM 单元测试 `:spider-runtime:testDebugUnitTest` 保持通过。
- Android 设备测试 `QuickJsNativeSmokeTest` 改为测新引擎：异步 `async homeContent` + `Promise` + `joinUrl` 全局函数、从 APK 资产加载 `catvod` 模块、以及经典 `globalThis.spider` 写法。
- 注意：新引擎的原生库只有 ARM 版本；x86_64 模拟器是否能通过转译运行以 CI 实际结果为准，真机 ARM64 验证仍属第六阶段。

## 还没做

- Python 运行时（后续阶段）。
- 播放地址解析链（`parse`/`jx`）目前仍在 `CatalogProvider` 返回错误，留到第四阶段。
- 完整的 FongMi 弹窗/网页登录宿主（`openWeb`、`dialog`）暂用默认实现（提示不支持）。

风险提示：JS 站源现在具备真实网络访问能力，只应导入已审核、授权使用的规则。
