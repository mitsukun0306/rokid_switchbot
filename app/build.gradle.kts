plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.glassbot.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.glassbot.app"
        minSdk = 28 // Rokid CXR-M SDK の要件
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // Rokid CXR-M SDK（スマホ側SDK）。バージョンとリポジトリは Rokid 開発者サイトで確認して有効化する。
    // implementation("com.rokid.cxr:client-m:<version>")
}
