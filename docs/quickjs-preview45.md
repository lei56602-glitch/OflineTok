# 小李视频 preview45：QuickJS ES 模块第二阶段

## 已接入的实际运行路径

这一版在 preview44 的原生 QuickJS JNI、私有 `:catalog` 进程、目录/详情/播放地址接口基础上，增加一个**可验证、范围受限的 ES module** 路径。它不是完整 FongMi/TV 的 JavaScript 宿主移植。

- 通过 `com.quickjs.XiaoLiModuleContext` 接入原生 QuickJS Android 库的 ES module loader，避免使用字符串替换伪装 `import/export`。
- 当 JS 源包含顶层 `import` 或 `export` 时，先下载静态依赖图（最多 12 个脚本、总文本最多 1 MiB、最大深度 6；每模块仍限制 256 KiB），**下载完成后**再进入原生解释器，JNI module callback 不访问网络。
- 模块必须是同源 HTTPS 的 `.js/.mjs`，不接受带账号、跨域、HTTP 降级、任意裸包名或本地文件。脚本只有 `catvod` 这个本地白名单模块。
- 这个 `catvod` 只提供**独立实现的最小 `Spider` 基础类**，足以让同步的 `import { Spider } from 'catvod'; export default class MySpider extends Spider {...}` 这种小型规则注册。其余 FongMi 宿主能力保持明确拒绝。
- ES 模块使用 `export default class ...` 作为入口，应用创建实例后复用之前的 `homeContent / categoryContent / detailContent / searchContent / playerContent` 桥接。
- 修复 preview44 的实际问题：JS `init()` 通常返回 `undefined`，不应按影视目录 JSON 要求解析，否则常规脚本无法初始化。现在允许无返回值初始化。

## 不支持且不会伪装成功

FongMi 常见的 `catvod:host`、`assets://js/lib/net.js`、网络请求、WebSocket、跨域资源、Promise/async 结果、脚本代理、加密 Guard、自定义宿主接口均未提供；动态 `import()`、CommonJS `require()` 会被拒绝。遇到这些规则会显示不能兼容，而不是回退到静态影片或执行不明外部代码。

## 示例（需由用户有权使用的 HTTPS 服务器提供）

入口 `https://scripts.example.invalid/demo/main.js`：

```js
import { Spider } from "catvod";
import { label } from "./label.js";
export default class Demo extends Spider {
  init(ext) { this.name = ext || label; }
  homeContent() {
    return {class:[{type_id:"short",type_name:"短剧"}],
            list:[{vod_id:"sample",vod_name:this.name}]};
  }
  detailContent(ids) {
    return {list:[{vod_id:ids[0],vod_play_from:"官方",
                   vod_play_url:"第1集$https://media.example.invalid/demo.mp4"}]};
  }
  playerContent(flag,id,flags) { return {parse:0,url:id}; }
}
```

相邻 `label.js`：

```js
export const label = "测试短剧";
```

`.invalid` 是文档保留域名，不代表可在线播放的实际站源。

## 验证及风险

- JVM：`QuickJsModuleBundleTest` 验证同源解析、白名单 `catvod`、循环依赖、跨源/不安全协议拒绝、模块数量与层级限制。
- Android：扩展 `QuickJsNativeSmokeTest`，涵盖 ES default class、相对模块导入、同步目录/详情/播放器；CI 将**编译** instrumentation 测试。只有安装并在实体 ARM/Android 设备上运行后，才称得上 JNI 运行通过。
- JS 无限循环不能被该 native 引擎安全强杀。Java 侧任务等待超时与 `HandlerThread.quitSafely()` 不是安全边界。仍只建议加载已授权、经审核的脚本。
- APK 继续保留原 `applicationId`、本地媒体/相册/隐私空间的数据模型，版本 `3.0-preview45`、`versionCode 61`。最终覆盖安装是否成功仍需校验 APK 签名及真机验证。
