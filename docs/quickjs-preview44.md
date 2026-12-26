# 小李视频 preview44：QuickJS 原生引擎第一阶段

这次改动并非完整 FongMi QuickJS 兼容移植，不能宣称所有 drpy / CatVod JavaScript 站源均已支持。

## 实际实现

- 在 `:spider-runtime` 引入 Maven Central **io.github.taoweiji.quickjs:quickjs-android:1.4.6**（Apache-2.0，<https://github.com/taoweiji/quickjs-android>），版本固定，不复制 FongMi/TV 的 GPL 代码。
- 仅接受配置 `sites[]` 内 `type:3` 且 `api` 指向 HTTPS `.js` / `.mjs` 的站点；与当前 CMS、CSP JAR、直播、本地视频、相册及隐私空间路径完全分离。
- 私有 `:catalog` 进程请求脚本：禁止重定向、无 HTTP 及 URL 凭证、20 秒请求上限、256 KiB 下载上限。
- 每站点使用有独立归属的 HandlerThread、QuickJS 原生运行时和 JS 上下文，并保留至多 12 个近期上下文；移除站源或 LRU 淘汰时关闭运行时并退出线程。普通 JS 调用等待上限为 20 秒（初始化 30 秒、清理 4 秒）。
- 当前允许简化的**同步** `globalThis.spider` 接口：`init(extend)`、`homeContent(filter)`、`homeVideoContent()`、`categoryContent(tid,page,filter,ext)`、`detailContent(ids)`、`searchContent(keyword,quick,page)`、`playerContent(flag,id,vipFlags)`。
- 各方法返回 JS 对象或 JSON 字符串，经桥接进入既有 `RuntimeProtocol` / `SourceRuntimeCodec`，因此媒体列表、详情、选集和播放候选使用原有解析链。
- 不向 JS 提供 Android Context、文件、系统存储、原生网络请求等绑定。没有这些宿主接口的 JS 只适用于公开、用户授权且自行提供静态数据的测试脚本。

## 可复核的最简格式

```javascript
globalThis.spider = {
  init(extend) { this.title = extend || "样片"; },
  homeContent() {
    return { class: [{ type_id: "short", type_name: "短剧" }],
             list: [{ vod_id: "sample", vod_name: this.title }] };
  },
  categoryContent(typeId, page) {
    return { page: Number(page), pagecount: 1,
             list: [{ vod_id: "sample", vod_name: this.title }] };
  },
  detailContent(ids) {
    return { list: [{ vod_id: ids[0], vod_play_from: "授权线路",
                      vod_play_url: "第1集$https://media.example.invalid/demo.mp4" }] };
  },
  playerContent(flag, id, vipFlags) {
    return { parse: 0, url: id };
  }
};
```

`example.invalid` 是专用于文档的占位地址，不能用于真实播放验收。

## 仍待实现

FongMi 真实 ES 模块使用 `import { Spider } from 'catvod'`、`export default class ...` 及 `catvod:host`、`net.js`，常含异步 `Promise`、跨站网络请求、代理与部分 native SDK。当前**全部不支持**，而且会在识别时说明需要完整宿主；不尝试未经授权的远程模块或原生 Guard 插件。这些工作留作第七批剩余阶段，不能简单认为 JNI 库落地即完成兼容。

风险：QuickJS 对恶意死循环没有可靠的脚本级抢占终止能力。当前 90 秒外层运行时调用超时并不等于能终止失控的 JS 工作线程。只应导入已经审核、授权的脚本；完整资源控制和隔离机制到位前不要把本版本用于不可信脚本。

## 测试边界

- JVM 测试：HTTPS 脚本来源校验、恶意 URL / 源码尺寸 / 不支持模块的拒绝、JS 分类与海报来源解析。
- Android instrumentation：`QuickJsNativeSmokeTest` 在实际 Android/ARM 环境调用 JNI，引擎完成目录 → 分类分页 → 详情 → 播放地址。CI 目前**只编译**此测试，不使用连接设备执行；须明确标记真机未验证。
- APK 需要使用同一发布签名、升级 `versionCode=60` 才可覆盖安装，已保持 `applicationId` 不变。
