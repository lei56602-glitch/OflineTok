plugins { id("com.android.library") }

android {
    namespace = "com.github.catvod.crawler"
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
    api("androidx.annotation:annotation:1.9.1")
    api("androidx.preference:preference:1.2.1")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    api("com.google.code.gson:gson:2.11.0")
    api("com.google.guava:guava:33.4.0-android")
    api("com.orhanobut:logger:2.2.0")
}