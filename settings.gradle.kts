pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        // バージョン指定のみ。各モジュールで使われたときに解決される。
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.0.21"
        id("org.jetbrains.kotlin.jvm") version "2.0.21"
        id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // Rokid CXR-M SDK の Maven リポジトリは Rokid 開発者サイトの手順に従って追加してください。
        // maven { url = uri("<Rokid が案内するリポジトリURL>") }
    }
}

rootProject.name = "rokid-switchbot"

include(":core")

// Android SDK がある環境（Android Studio など）でのみ app モジュールを含める。
// SDK がない環境でも core のビルドとテストは行える。
val hasAndroidSdk = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").exists()
if (hasAndroidSdk) include(":app", ":glasses")
