# 图片模块

上游项目：[Gallery - Photos & Videos](https://github.com/googol-apps/Gallery)，Apache-2.0，参考提交 `20603fb7a06e4a5cc9f237c40f0ae689b704e5af`。移植并适配上游媒体模型与图片缩略图单元；使用现有 Compose、Material 3 和 Coil，保留原作者版权及许可证。未引入上游的视频模块、专有主题依赖、完整设置或回收站。

图片模块仅查询 `MediaStore.Images`，并校验 MIME 为 `image/*`；独立图片权限、模型、列表、相册、预览及文件管理。视频模块保留原扫描、列表、播放器及标签逻辑；共用的仅是 Android 文件操作底层。所有新增界面文案均为简体中文。
