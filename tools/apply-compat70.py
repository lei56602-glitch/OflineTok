#!/usr/bin/env python3
"""3.0.1 兼容补丁：TVBoxOSC 插件的 SpiderApi/initApi + 放宽站源导入上限。可重复执行。"""
import pathlib

def sub(path, old, new):
    p = pathlib.Path(path)
    s = p.read_text(encoding="utf-8")
    if new in s:
        print("skip", path)
        return
    assert s.count(old) == 1, path
    p.write_text(s.replace(old, new), encoding="utf-8")
    print("patched", path)

sub("catvod/src/main/java/com/github/catvod/crawler/Spider.java",
    "    public void init(Context context) throws Exception {\n    }\n",
    "    /** TVBoxOSC 风格插件要求宿主在 init 之前注入能力对象（部分插件会重写并调用 super）。 */\n    public void initApi(SpiderApi api) {\n    }\n\n    public void init(Context context) throws Exception {\n    }\n")

sub("spider-runtime/src/main/java/com/oflinetok/runtime/JarCatalog.java",
    '            spider.init(context, ext == null ? "" : ext);',
    '            try {\n                // TVBoxOSC 风格插件（XBPQ 等）在 init 之前通过 initApi 拿宿主端口/批量请求能力。\n                spider.initApi(new com.github.catvod.crawler.SpiderApi());\n            } catch (Throwable ignored) {\n                // FongMi 风格插件不关心宿主能力对象\n            }\n            spider.init(context, ext == null ? "" : ext);')

sub("app/src/main/java/com/oflinetok/app/sources/SourceCatalog.kt",
    "        for(i in 0 until minOf(sites.length(),100)){",
    "        // 154 个站点的配置不罕见（jsm.json 的直连 CMS 就在第 123-139 位），不能截断到 100。\n        for(i in 0 until minOf(sites.length(),400)){")

sub("app/build.gradle.kts", "versionCode = 69", "versionCode = 70")
sub("app/build.gradle.kts", 'versionName = "3.0"', 'versionName = "3.0.1"')
