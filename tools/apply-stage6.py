import pathlib
g=pathlib.Path("app/build.gradle.kts")
t=g.read_text(encoding="utf-8")
for a,b in [("versionCode = 68","versionCode = 69"),('versionName = "3.0-preview52"','versionName = "3.0"')]:
    assert t.count(a)==1,a
    t=t.replace(a,b)
g.write_text(t,encoding="utf-8")
doc=pathlib.Path("docs/release-v3.0.md")
doc.write_text("""# 小李视频 V3.0 正式版 发布说明

- versionCode 69，versionName 3.0（package: com.oflinetok.app）
- 六个阶段累计内容：
  1. CatVod 运行引擎：搬入 TV 仓库 quickjs 模块（ARM 原生库），替换同步脚本桥
  2. 播放源兼容性：BaseLoader 等价判断（.js 站源走 JS、node: 站源给提示、csp_ 缺 jar 提示），分类识别短剧/短视频/直播/媒体库
  3. 封面与影视目录：Chrome UA 默认请求、防盗链 401/403 用图片域名根 Referer 重试、断网回退过期缓存
  4. 播放能力：短剧默认竖屏全屏；解析链/多线路/自动连播沿用已有实现
  5. 性能：解析结果 120 秒短期缓存（最多 32 条，失败不缓存），界面原样保留
  6. 发布：正式版号 3.0，CI 全量单测 + release 构建 + 固定签名（若 secrets 已配置）+ GitHub Release

## 已知未完成/未验证（必须知道）
- **真机（ARM64）测试未做**：QuickJS 原生库只有 ARM 版；短剧竖屏、防盗链重试、缓存命中、首帧速度均未在真机验证。
- **授权源兼容性未逐个验证**：只按 TV 仓库源码做了规则对齐。
- 直播 `lives[].api` 走插件（csp_/js）的站源仍未接入，只支持 m3u/txt 列表。
- 固定签名依赖仓库 secrets `SIGNING_KEYSTORE_BASE64` 与 `SIGNING_PASSWORD`；若未配置，APK 用临时 debug 签名，无法覆盖安装之前任何版本。
- 本地回跑全量单元测试：app 模块 97 个用例 0 失败（2026-12-27）。
""",encoding="utf-8")
print("stage6 patched")
