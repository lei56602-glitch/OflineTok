# 小李视频 3.1.2 兼容说明

## 本次修复与新增

1. **错误日志（闪退/报错瞬间抓取）**
   - 主进程与 `:catalog` 引擎进程都安装未捕获异常处理器，完整堆栈写入应用内部 `files/diagnostics/crash-*.log`。
   - 导入确认、引擎 RPC 请求、插件下载/Init.init/实例化/spider.init、Python 初始化等关键步骤写入 `last-*.log` 与 `diag-*.log`；即使发生原生崩溃，仍能看到最后一步和对应站点 key。
   - 入口：播放源 → 管理 → 「错误日志」；我的 → 关于与更新 → 「错误日志（闪退/报错时查看）」，支持查看、复制、分享。

2. **短剧 XBPQ 插件类缺失**
   - 根因：发布包 R8 混淆/裁剪后，动态加载的 `xyqxbpq.jar` 找不到宿主的 `okhttp3.OkHttpClient$Builder`。
   - 按 FongMi 的混淆规则保留 `okhttp3`、`okio`、`com.google.gson`、`org.json`、`kotlin`、`slf4j`、`nanohttpd`。
   - 短剧配置 `dj.json` 中 37 个 XBPQ 站点（除源仓库本身缺文件的「✨五点短剧✨」）可正常加载规则与封面。

3. **Python 站源**
   - 调整初始化顺序为 FongMi PyLoader 的 `initialize()` → `check()`。
   - 模块校验失败时不再只显示 `Invalid Python module`，会把具体原因（签名不一致/版本或 ABI 不匹配等）显示在弹窗并写入日志。
   - 管理播放源面板新增 Python 引擎校验状态、`安装/重装Python引擎`、`卸载Python引擎`，用于替换 FongMi 官方签名或旧版模块。

4. **饭太硬加固插件导入闪退排查**
   - 扩大堆内存（`android:largeHeap="true"`，与 FongMi 一致）。
   - 导入全流程与引擎内每个插件的下载、`Init.init`、实例化、`spider.init` 都留最后步骤日志；若仍闪退，打开「错误日志」复制/分享完整日志即可定位到具体站点与堆栈。

## 已知源站问题

- `https://raw.githubusercontent.com/lege0001/TVbox/main/TV/dj.json` 第 0 个站点「✨五点短剧✨乐哥甄选✨」的规则文件 `TV/json/五点短剧.json` 在当前源仓库中不存在，服务器返回 HTTP 404，不是客户端解析问题。其余站点规则文件均存在。