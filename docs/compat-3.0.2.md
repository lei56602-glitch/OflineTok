# 小李视频 3.0.2：接入 FongMi Python 运行时模块

## 改了什么
- `spider-runtime` 新增 `PythonCatalog`：`.py` 站源（配置里的 `./py/xxx.py`）交给 FongMi 的 Python 运行时模块 `com.fongmi.runtime.python` 执行；`RuntimeModule.refresh()/PYTHON.entry(PythonRuntime.class)` 沿用 FongMi 原逻辑，宿主只做加载、Cookie/UA 适配（`FongMiCompatHost` 实现 `Net.Cookies`）与本地 `/proxy?do=py&siteKey=...` 转发。
- `RegistrationStore`/`CatalogProvider` 新增站点类型 `py`（HTTPS .py 地址 + ext）。
- app 侧 `SourceRuntimeClient.registerPy` + `SourceCatalog` 的 `.py` 分支，不再把 Python 站源标成“待连接 · Python”。
- `PythonModuleInstaller` + 「管理播放源 → 安装Python引擎」按钮：下载重新签名的运行时模块 APK 并交给系统安装器。
- 发布工作流 `publish-runtime.yml`：下载 FongMi 官方 `runtime-python-1.1.5`（arm64-v8a / armeabi-v7a），用本项目发布密钥重新签名（证书 SHA-256 a88599f4…c5a5，与宿主一致），发布到 tag `runtime-module`。
- 版本 3.0.2（versionCode 71）。

## 已验证
- 本地编译 + 单测通过；本地用项目密钥重签 arm64 模块成功，APK 内 `runtime.json` 的 29 个文件哈希全部一致、`lib/*.so` 保持未压缩、签名证书与宿主一致。
- `runtime-module` 发布工作流已成功，两个 ABI 的模块 APK 均可匿名下载。

## 未验证 / 限制
- 没有真机/模拟器实跑 Python 站源；`com.fongmi.runtime.python` 模块的 Chaquopy 启动、`assets/chaquopy` 读取、代理回传都依赖真机验证。
- 只做了 Python；Node.js（`node:`）、其他运行时模块未接。
- 用户需在系统安装器里确认安装模块（一次）。
