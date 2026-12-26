import pathlib, sys

def patch(path, old, new):
    p = pathlib.Path(path)
    s = p.read_text(encoding="utf-8")
    if old in s:
        p.write_text(s.replace(old, new, 1), encoding="utf-8")
        print("patched", path)
    elif new in s:
        print("already", path)
    else:
        sys.exit("marker not found in " + path)

patch("app/src/main/java/com/oflinetok/app/sources/SourceCatalog.kt",
"""            // Simple QuickJS script sites use the same private catalog protocol as CatVod.
            // Unsupported FongMi ESM modules report a failure; they are never misread as CMS.
            if(context!=null&&site.optInt("type",-1)==3&&SourceFormat.byName(siteApi)==SourceFormat.Type.JS){""",
"""            // FongMi BaseLoader.isJs() 只看 api 是否 .js/.mjs，不看 type：
            // 有些配置省略 type 或写 0/1。这类站源走内置 QuickJS，不能被误当成 CMS 接口。
            if(context!=null&&SourceImportRules.isJsApi(siteApi)){""")

patch("app/src/main/java/com/oflinetok/app/sources/SourceCatalog.kt",
"""                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,notice=it.localizedMessage?:"插件站源未返回有效目录",url=siteJar.substringBefore(";md5;"))}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(engine in setOf(SourceEngine.NativeDouban,SourceEngine.Native360,SourceEngine.NativeHtml,SourceEngine.NativeBili)){""",
"""                result.add(bound.getOrElse{entry.copy(state=SourceImportState.Failed,notice=it.localizedMessage?:"插件站源未返回有效目录",url=siteJar.substringBefore(";md5;"))}
                    .copy(playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(siteApi.startsWith("node:",true)){
                result.add(pending(title,sid,inferred,"该站点使用 Node.js（node:）脚本接口，当前版本没有内置 Node.js 运行时。",origin=url)
                    .copy(stationKey=stationKey,engine=SourceEngine.OtherPlugin,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(engine==SourceEngine.Csp&&siteJar.isBlank()){
                result.add(pending(title,sid,inferred,"该站点是 TVBox 插件站源（$siteApi），但配置里没有提供 spider 插件 jar 文件。",origin=url)
                    .copy(stationKey=stationKey,engine=SourceEngine.Csp,playUrl=sitePlayUrl,parsers=parserConfig.parses,parseFlags=parserConfig.flags))
                continue
            }
            if(engine in setOf(SourceEngine.NativeDouban,SourceEngine.Native360,SourceEngine.NativeHtml,SourceEngine.NativeBili)){""")

patch("app/build.gradle.kts",
'        versionCode = 64\n        versionName = "3.0-preview48"',
'        versionCode = 65\n        versionName = "3.0-preview49"')
