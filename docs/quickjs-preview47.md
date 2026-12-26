# 小李视频 preview47 — 原生 QuickJS 设备级验证

## 这次真正新增了什么

preview44～46 已经有 QuickJS Android JNI、ES 模块解析、受限同步网络桥接，但 GitHub 的原流水线只**编译** Android instrumentation 测试。此前不能声称模块在真实 Android 环境里已正常运行。

本阶段把 `:spider-runtime:connectedDebugAndroidTest` 正式放入独立的 Android 15（API35）模拟器 CI 作业，覆盖：

- 独立 QuickJS 原生上下文创建、初始化和释放
- 经典 `globalThis.spider` 目录、分页、详情、播放地址
- `import/export default` 模块、相对依赖、最小 `catvod` 基类
- 通过原生 JNI 回调获取**模拟的授权 JSON 数据**，无真实联网媒体依赖
- 防止脚本经原生桥接访问跨站资源（网络传输层在测试里强制报错）
- 失败时上传 instrumentation XML 与 Android 测试报告供修复

在 GitHub Actions 的 x86_64 API35 Google APIs 模拟器上运行，可能依赖 Android 的 ARM 指令翻译。此测试的结论是**Android 模拟器执行**，不等于 vivo ARM64 真机测试，更不能直接代表第三方播放源能播放。

## 签名与覆盖安装审计

- Release APK 构建后通过 Android SDK `apksigner verify --print-certs` 校验数字签名，将 SHA-256 证书指纹写入 GitHub Actions Summary。
- 检查是否配置持续有效的 GitHub Actions Release Keystore；如果缺失，Workflow 会明确警告 APK 使用临时 debug 签名，**不保证能覆盖安装老版本**。
- 两个 APK 要实现覆盖安装，除了 `applicationId` 相同且 `versionCode` 递增外，**证书指纹必须匹配**。
- 仍保留包名 `com.oflinetok.app` 和原数据路径，版本升级至 `3.0-preview47` / versionCode63；不迁移或删除本地视频、相册和隐私空间数据。

## 还没完成的部分

FongMi 的完整 Promise/async/catvod:host、Guard 原生模块、流媒体代理与不同播放源的真机端到端授权测试仍待开发和验证。基础 QuickJS Android JNI 库并未明确提供“安全中断运行中 JS 脚本”的原生机制，不能把 Java 调用超时当成真正的恶意脚本隔离边界。

如模拟器条件不支持 ARM native ABI，或者 GitHub Actions 的 KVM 不可用，必须将对应检查列为失败或不支持，不能把单元测试通过代替真实 JNI 执行成功。


## 实际签名审计结果与后续配置

- 首轮 preview47 构建 #97 的 Release APK 编译和 ARM 库检查已经通过，但签名审计发现 GitHub Actions **没有配置固定的 Release 密钥**。日志显示使用 `CN=Android Debug` 证书；这种 APK 不能保证覆盖升级其他构建安装的版本。
- #97 的签名检查步骤失败是因为 `apksigner` 新版输出以 `V2 Signer:` 开头，CI 当时错误地匹配 `Signer #1`。现已改为匹配证书 SHA-256 行，既校验 APK 是否已签名，也记录指纹。
- PR 和分支预览构建在缺失 Release Key 时显示明确的警告；但正式的 `v*` GitHub Tag Release **必须**配置稳定密钥，否则 CI 将拒绝发布，而不是交付以后无法可靠覆盖安装的 APK。
- 固定密钥应由仓库拥有者在 GitHub 仓库 Settings → Secrets and variables → Actions 中设置 `SIGNING_KEYSTORE_BASE64`（本地生成的 .jks 文件 Base64 文本）及 `SIGNING_PASSWORD`（该 keystore 与 keyAlias=`oflinetok` 的密码）。**不要把私钥、JKS 或密码提交到公开仓库、Issue 或聊天室。**
- 签名密钥一旦选择必须长期保存，今后安装升级需要一致的证书指纹。新密钥不能覆盖已有不同证书安装的 APK，除非走平台支持的正式签名密钥轮换流程。确认 APK 和重要用户数据备份后再考虑重装；不要贸然卸载，因为隐私空间等应用私有数据可能随卸载丢失。

## 实际 CI 策略

原生 Android 模拟器测试与 APK 构建**并行运行**，降低发现 JNI 问题的延迟；两个作业均应通过后再合并 PR。Linux x86_64 Android API35 的测试结果只能证明模拟器环境，不等于 vivo 的 ARM64 实机结果。
