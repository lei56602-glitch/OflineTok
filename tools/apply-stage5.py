import pathlib
p=pathlib.Path("app/src/main/java/com/oflinetok/app/sources/SourcePlayResolver.kt")
s=p.read_text(encoding="utf-8")
a="internal object SourcePlayResolver{\n    private val client=OkHttpClient.Builder()"
b="""internal object SourcePlayResolver{
    private const val CACHE_TTL_MS=120_000L
    private data class Cached(val stream:ResolvedStream,val at:Long)
    /** 短期解析结果缓存：短时间内切回刚解析过的线路可直接起播，失败结果不缓存。 */
    private val cache=LinkedHashMap<String,Cached>(16,0.75f,true)
    private fun cached(key:String):ResolvedStream?=synchronized(cache){
        val e=cache[key]?:return null
        if(System.currentTimeMillis()-e.at>CACHE_TTL_MS){cache.remove(key);return null}
        e.stream
    }
    private fun remember(key:String,stream:ResolvedStream){synchronized(cache){
        if(stream.url.isBlank())return
        cache[key]=Cached(stream,System.currentTimeMillis())
        while(cache.size>32){val it=cache.entries.iterator();if(it.hasNext()){it.next();it.remove()}else break}
    }}
    private val client=OkHttpClient.Builder()"""
assert s.count(a)==1
s=s.replace(a,b)
a2="    suspend fun resolve(context:Context?,source:MediaSource?,line:SourceLine,access:SourceAccess):ResolvedStream=withContext(Dispatchers.IO){"
b2="""    suspend fun resolve(context:Context?,source:MediaSource?,line:SourceLine,access:SourceAccess):ResolvedStream{
        val key=line.url+"|"+source?.parseFlags.orEmpty().joinToString(",")
        cached(key)?.let{return it}
        val stream=resolveFresh(context,source,line,access)
        remember(key,stream)
        return stream
    }

    private suspend fun resolveFresh(context:Context?,source:MediaSource?,line:SourceLine,access:SourceAccess):ResolvedStream=withContext(Dispatchers.IO){"""
assert s.count(a2)==1
s=s.replace(a2,b2)
p.write_text(s,encoding="utf-8")

g=pathlib.Path("app/build.gradle.kts")
t=g.read_text(encoding="utf-8")
for x,y in [("versionCode = 67","versionCode = 68"),('versionName = "3.0-preview51"','versionName = "3.0-preview52"')]:
    assert t.count(x)==1,x
    t=t.replace(x,y)
g.write_text(t,encoding="utf-8")

doc=pathlib.Path("docs/playback-preview52.md")
doc.write_text("""# 小李视频 3.0-preview52（第五阶段：性能与界面优化）

## 本次改动
- 解析结果短期缓存（SourcePlayResolver）：同一线路 + 同一 VIP 标记的解析结果在 120 秒内复用，最多缓存 32 条（LRU），失败结果不缓存。作用：反复切换线路/集数回到刚看过的线路时不用重新请求解析接口，缩短等待和首帧时间。
- versionCode 67 -> 68，versionName 3.0-preview52。

## 界面保持
- 不改任何界面布局、配色和按钮位置（保留原界面）。播放器的淡入淡出控制栏、缓冲转圈、首帧 35 秒超时自动报错并切换线路等已有机制保持不变。

## 未验证/风险
- 只做了本地 Kotlin 编译和 CI 构建；缓存命中率、对真实解析源过期 token 的影响（120 秒内）未真机验证。若某解析源 token 有效期短于 120 秒，切回缓存线路可能失败，此时会自动走“切换线路”回退。
""",encoding="utf-8")
print("stage5 patched")
