# 小李视频 preview46 · QuickJS 同源 HTTP/JSON 桥接

## 功能范围

本阶段提供受限的同步网络能力，不是 FongMi 完整的 catvod:host，也不是异步 Promise 网络实现。

简单 ES 模块可导入 catvod 的 Spider 和 net，调用 net.req('/api/catalogue') 获得 {code,headers,content,error}，或 net.json('/api/catalogue') 获得解析后的 JSON；Spider 构造器默认注入 this.net。原有目录、详情和播放地址解析链继续使用。

## 安全边界

- 仅允许脚本同一域名、协议及端口的公网 HTTPS 请求。禁止同源脚本借此访问 localhost、局域网、CGNAT、HTTP 和不同域名。
- DNS 解析结果若包含私网或保留地址则拒绝；连接 5 秒、读取 10 秒、总请求 12 秒。
- 仅 GET/POST，请求体 64 KiB，响应体 512 KiB；禁止自动重定向。
- 请求头只允许 Accept、Content-Type，不携带 Cookie、Authorization 或浏览器登录状态。
- 不向 JavaScript 暴露 Android Context、文件系统、相册、隐私空间和其他原生 API。
- 对不符合范围的网络请求，Java 层返回结构化错误，避免异常越过 JNI 边界。

## 仍不支持

FongMi 的网络 API 主要使用 Promise/async。当前只支持同步 Spider 和同步数据访问；依赖异步任务、catvod:host、JS 流代理、跨站授权 API、Guard 原生模块的规则仍可能无法使用。QuickJS 无法强制终止死循环，使用时只导入已经审核、用户有权使用的 JS 规则。

## 验证范围

JVM QuickJsHttpBridgeTest 检查 URL 策略、公共 IP 地址、请求大小、头部泄露、非自动跳转和响应体限制。Android QuickJsNativeSmokeTest 扩展了模拟授权 JSON 的真实 JNI 回调测试，但 GitHub CI 仅编译 instrumentation 测试；必须在 ARM 手机/模拟器实际运行后才能确认原生功能。构建流程还检查 ARM64/ARMv7 的 QuickJS .so 是否存在。

保持 applicationId 不变；升级版本至 3.0-preview46/versionCode62；不修改本地视频、相册、隐私空间持久化结构。
