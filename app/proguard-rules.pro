# ONNX Runtime's native code calls into its Java classes by name; keep them as they are.
-keep class ai.onnxruntime.** { *; }

# LibVLC JNI binds Java classes by name.
-keep class org.videolan.libvlc.** { *; }
