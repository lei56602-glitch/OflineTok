# 小李视频：授权源兼容接口 v1

这是媒体数据接入协议，不是任意 JAR、JavaScript、Python、Lua、DEX 或 APK 加载器。若管理者拥有已审查的运行端及媒体访问权，可由独立服务输出普通的 HTTPS 数据接口，避免在拥有本机文件权限的主应用执行远程代码。

## 单站源

播放源 → 管理 → 站源更多 → 连接可信兼容引擎。输入该站源的 CMS、媒体 JSON 或播放列表 HTTPS 地址。授权头仅由用户填写并限制在同一 HTTPS 源。不要使用从第三方配置抽取的凭据。成功时更新现有站源 ID，保留所属影院。连接失败不替换原站源。

## 批量映射

由可信运行端生成下列数据清单（地址均为示例，不能播放）。在对应的公开或私人影院通过“粘贴或导入播放源”导入。origin 必须与已有站源原始配置地址一致；siteKey 对应原始站点 key；旧版本未保存 key 时，siteName 必须在同一配置和当前影院中精确且唯一匹配。

```json
{
  "schema": "xiaoli.source-bridge.v1",
  "origin": "https://example.invalid/original.json",
  "plugins": [
    {
      "id": "movies",
      "siteKey": "movie",
      "siteName": "授权影视",
      "name": "授权影视",
      "kind": "Film",
      "format": "cms-json",
      "api": "https://provider.example.invalid/catalog/movies"
    }
  ]
}
```

支持 cms-json、cms-xml、media-json、playlist、direct。CMS 接口使用 ac=list、pg、t、wd、ac=detail、ids；服务负责返回目录 class/list、分页、vod_id、vod_name、vod_pic、vod_play_from、vod_play_url 等。播放地址必须是实际授权可访问的 URL，不是待解析的 opaque token。独立服务不应要求小李视频上传旧站源 ext、spider 文件、原站源凭据、文件路径或私密媒体。

仅当映射全部匹配到当前影院的待连接记录且目录返回有效项目时才替换目录记录。已连接的站源不因错误映射被覆盖。旧源的 ID、原始配置地址、私人影院标记保留，未连接的记录不进入海报墙。提供器仍需由站源维护者或用户独立配置和验证；本版不内置 CSP、DRPY、Python 或其他第三方可执行插件运行时。现有 CMS、M3U、XML XPath、媒体库和直接媒体引擎继续使用。
