# ONNX Runtime's native code calls into its Java classes by name; keep them as they are.
-keep class ai.onnxruntime.** { *; }

# LibVLC JNI binds Java classes by name.
-keep class org.videolan.libvlc.** { *; }

# TVBox spider SDK: runtime-loaded plugin JARs call these classes by name.
-keep class com.github.catvod.** { *; }
-keep class com.fongmi.quickjs.host.** { *; }
# Node.js 运行时模块按类名绑定宿主 NodeService。
-keep class com.fongmi.android.tv.api.node.** { *; }
-keep class com.oflinetok.runtime.** { *; }

# FongMi/TVBox 插件 JAR（如 xyqxbpq.jar 的 csp_XBPQ）按类名直接调用宿主 OkHttp/Gson/JSON 等类。
# 不保留会导致运行时 NoClassDefFoundError: okhttp3/OkHttpClient$Builder。
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class com.google.gson.** { *; }
-keep class org.json.** { *; }
-keep class org.slf4j.** { *; }
-keep class fi.iki.elonen.** { *; }
-keep class kotlin.** { *; }
