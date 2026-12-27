# 小李视频 3.1.1

- 开启 `android:pageSizeCompat="enabled"`（与 FongMi 一致）：16KB 内存页手机上按兼容模式加载饭太硬等插件内置的 4KB 对齐 `.so`，避免 `UnsatisfiedLinkError` 导致整包 `csp_*Guard` 站源不可用。
- 加固插件初始化统一传入 Application 上下文，并放宽插件运行失败提示长度。
- XBPQ 远程规则加载失败时在提示中带出具体地址；遇到 403/404 或非 JSON 响应会用 FongMi 的 OkHttp UA 再试一次。
- 播放源导入弹窗即使已有部分站点可用，也会列出前 3 个失败站点的具体原因（不再只显示“已按类型分流”）。
