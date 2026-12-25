plugins { id("com.android.application") }
android {
    namespace = "com.oflinetok.runtime"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.oflinetok.runtime"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    val path = System.getenv("SIGNING_KEYSTORE")
    signingConfigs {
        if (path != null) create("release") {
            storeFile = file(path)
            storePassword = System.getenv("SIGNING_PASSWORD")
            keyAlias = "oflinetok"
            keyPassword = System.getenv("SIGNING_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
