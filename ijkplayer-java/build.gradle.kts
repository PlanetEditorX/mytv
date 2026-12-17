plugins {
    alias(libs.plugins.android.library)
}

// ijkplayer（Bilibili/FFmpeg，LGPL/GPL）移植模块，仅提供 Java API 与 jniLibs。
android {
    namespace = "tv.danmaku.ijk.media.player"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    sourceSets["main"].jniLibs.srcDirs("jniLibs")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs.useLegacyPackaging = true
    }
}
