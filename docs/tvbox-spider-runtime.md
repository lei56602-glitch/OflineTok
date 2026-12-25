# TVBox 爬虫插件（JAR/DEX）运行时 · 第一阶段

预览版34 起，配置顶层 `spider` 指向的 TVBox 爬虫包（常伪装成 jpg/png，实际是含 `classes.dex` 的 zip）可以在应用内运行。

## 工作方式

1. 导入配置时，凡是 `type: 3` 且 `api` 为 `csp_*` 的站点，会连同 `spider` 地址、站点 `api`、站点 `ext` 注册到私有 `:catalog` 进程（UI 进程不加载外部代码）。
2. `:catalog` 进程用 OkHttp 下载 `spider` 文件，按 `;md5;` 校验 MD5，缓存在 `noBackupFilesDir/tvbox_spiders/<md5>.jar`。
3. 用 `DexClassLoader` 加载该包（父类加载器为应用的 `com.github.catvod` 基础库），先反射调用 `com.github.catvod.spider.Init.init(Context)`，再实例化 `com.github.catvod.spider.<api>`（去掉 `csp_` 前缀），传入站点 `ext` 执行 `init(context, ext)`。
4. 目录、分类、详情、搜索、播放地址分别对应 `homeContent` / `categoryContent` / `detailContent` / `searchContent` / `playerContent`，结果走现有运行时 JSON 协议返回 UI。
5. 插件返回的 `http://127.0.0.1:9978/proxy?...` 地址由内置的本地回环代理处理（端口从 9978 起找空闲端口），用于需要 Referer/请求头或解密的流和图片。
6. 播放时沿用 preview32 的解析链（`parse` / `jx` / `url` / `header`、配置里的 `parses`、网页嗅探、请求头传给 ExoPlayer 与 VLC）。

## 本次新增模块

- `:catvod`：从 FongMi/TV 5.9.8（`lei56602-glitch/TV`）移植的 CatVod 公共库（`com.github.catvod.crawler.Spider`、`net`、`bean`、`utils` 等），仅做了兼容当前 OkHttp 4 与 Java 17 的最小改动。
- `:spider-runtime`：`JarCatalog`（下载/校验/DexClassLoader/实例缓存）、`JarCatalogSpider`（每请求包装句柄）、`SpiderProxyServer`（本地 `/proxy`）、`RegistrationStore`（新增 `kind: jar` 注册）、`RuntimeProtocol.playerJar`。

## 已知限制

- 仅支持 JAR/DEX 类型的 `csp_*` 站点；纯 JS（drpy）、Python、XBPQ/XYQ 等仍待后续阶段。
- 饭太硬配置里的插件带原生保护文件（`assets/ftyguard_v7.so`、`ftyguard_v8.so`、`ftyshinidie.guard`），是否需要额外释放/加载步骤尚未真机验证。
- 插件里 `com.github.catvod.parser.*`、`com.github.catvod.js.*` 等宿主扩展类目前只覆盖了 FongMi 的 `catvod` 基础库，个别插件若反射调用其它宿主类可能提示“协议暂不兼容”。
- 单个站点导入时就会执行一次 `homeContent`，站点多时首次导入耗时取决于各站点响应速度；超时为 22 秒/次。
- 尚未在真机验证；请安装后逐类站点确认。
