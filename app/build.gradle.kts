plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.dung.mousebridge"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.dung.mousebridge"
        minSdk = 31
        targetSdk = 31
        versionCode = 14
        versionName = "1.4"
    }
    signingConfigs { getByName("debug") { storeFile = file("debug.keystore") } }
    buildFeatures { aidl = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
