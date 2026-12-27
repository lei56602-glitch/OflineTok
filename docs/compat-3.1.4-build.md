# 小李视频 3.1.4 构建触发

- versionCode 76 / versionName 3.1.4
- 选中站源优先加载，其余非插件站源每 1.5 秒逐个后台预加载
- JAR 插件实例 LRU 上限 6，淘汰时清理 host/proxy 登记并销毁实例
- 本文件用于触发 Build APK 工作流。
