import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

// release 签名从 signing.properties 或同名环境变量读取；缺失时 release 包保持未签名（CI 仍可构建）。
val signingProperties =
    Properties().apply {
        rootProject
            .file("signing.properties")
            .takeIf { it.isFile }
            ?.inputStream()
            ?.use { load(it) }
    }

fun signingValue(key: String): String? = signingProperties.getProperty(key) ?: System.getenv(key)

val releaseKeystore = signingValue("MYTV_KEYSTORE")

android {
    namespace = "com.mytv.tv"
    compileSdk = 35

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = signingValue("MYTV_KEYSTORE_PASSWORD")
                keyAlias = signingValue("MYTV_KEY_ALIAS")
                keyPassword = signingValue("MYTV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.findByName("release")
        }
    }

    defaultConfig {
        applicationId = "com.mytv.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:diagnostics"))
    implementation(project(":core:protocol"))
    implementation(project(":core:playlist"))
    implementation(project(":core:epg"))
    implementation(project(":core:plugins"))
    implementation(project(":core:live"))
    implementation(project(":features:live"))
    implementation(project(":platform:player-android"))
    implementation(project(":ui:theme"))
    implementation(project(":node-service"))
    implementation(project(":ijkplayer-java"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.tv.material)

    implementation(libs.quickjs.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
