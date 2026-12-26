plugins { id("com.android.library") }

android {
    namespace = "com.fongmi.android.tv.quickjs"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly(project(":catvod"))
    implementation("org.jsoup:jsoup:1.24.1")
    api(files("libs/wrapper-java.jar"))
}

val checkBundledQuickJsLibs by tasks.registering {
    doLast {
        val files = listOf(
            file("libs/wrapper-java.jar"),
            file("src/main/jniLibs/arm64-v8a/libquickjs-wrapper.so"),
            file("src/main/jniLibs/armeabi-v7a/libquickjs-wrapper.so")
        )
        files.forEach {
            if (!it.isFile || it.length() == 0L) {
                throw GradleException("缺少 QuickJS 运行库：${it.path}。请先运行 tools/fetch-quickjs-libs.sh（CI 会自动执行）。")
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(checkBundledQuickJsLibs) }
