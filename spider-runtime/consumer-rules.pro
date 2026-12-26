# QuickJS-Android 1.4.6 uses JNI methods and Java callback symbols.
# Preserve the runtime class names and native method descriptors in minified APKs.
-keep class com.quickjs.** { *; }
