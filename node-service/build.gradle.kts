plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

/**
 * 内嵌 Node.js 运行时（nodejs-mobile 18.20.4，MIT）+ akiralereal/iptv 聚合服务（GPL-3.0）。
 *
 * 依赖目录由 scripts/fetch-deps.sh 准备：
 *   third_party/nodejs-mobile/bin/<abi>/libnode.so      预编译 Node 运行时
 *   third_party/nodejs-mobile/include/node/…            Node 头文件
 *   third_party/iptv-project/                           akiralereal/iptv 源码
 */
val nodeRuntimeDir = rootProject.layout.projectDirectory.dir("third_party/nodejs-mobile")
val iptvProjectDir = rootProject.layout.projectDirectory.dir("third_party/iptv-project")
val nodeAssetsDir = layout.buildDirectory.dir("generated/nodeAssets")

/** 把聚合服务源码打包成 assets/nodejs-project.zip，首启时解包到 filesDir。 */
val packNodeProject by tasks.registering(Zip::class) {
    description = "打包 akiralereal/iptv 源码到 assets/nodejs-project.zip"
    val src = iptvProjectDir.asFile
    onlyIf { src.isDirectory }
    from(src) {
        exclude(
            "**/.git/**",
            "**/node_modules/.cache/**",
            "**/*.map",
            "resources/**",
            "Dockerfile",
            "docker-compose.yml",
            ".dockerignore",
        )
    }
    archiveFileName.set("nodejs-project.zip")
    destinationDirectory.set(nodeAssetsDir)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

android {
    namespace = "com.mytvnode.node"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 26

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DNODE_LIB_DIR=${nodeRuntimeDir.dir("bin").asFile.absolutePath}",
                    "-DNODE_INCLUDE_DIR=${nodeRuntimeDir.dir("include").asFile.absolutePath}",
                )
                cppFlags += "-std=c++17"
            }
        }

        ndk {
            // nodejs-mobile 只提供这两个 ABI 的预编译库；x86_64 供模拟器调试用可按需打开
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets["main"].jniLibs.srcDir(nodeRuntimeDir.dir("bin"))
    sourceSets["main"].assets.srcDir(nodeAssetsDir)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // libnode.so 有 60MB+，压缩进 APK 更省下载体积，安装时由系统解压
        jniLibs.useLegacyPackaging = true
    }
}

kotlin {
    jvmToolchain(17)
}

tasks.named("preBuild") {
    dependsOn(packNodeProject)
}

dependencies {
    implementation(libs.androidx.core.ktx)
}

// 该模块是 nodejs-mobile / akiralereal-iptv 的移植代码，不参与本仓库 detekt/ktlint 规则。
tasks.configureEach {
    if (name.contains("detekt", ignoreCase = true) || name.contains("ktlint", ignoreCase = true)) {
        enabled = false
    }
}
