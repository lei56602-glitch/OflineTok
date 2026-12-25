# ONNX Runtime's native code calls into its Java classes by name; keep them as they are.
-keep class ai.onnxruntime.** { *; }

# LibVLC JNI binds Java classes by name.
-keep class org.videolan.libvlc.** { *; }

# TVBox spider SDK: runtime-loaded plugin JARs call these classes by name.
-keep class com.github.catvod.** { *; }
-keep class com.fongmi.quickjs.host.** { *; }
-keep class com.oflinetok.runtime.** { *; }
