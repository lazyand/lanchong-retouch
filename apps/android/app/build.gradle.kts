plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lanchong.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "com.lanchong.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "2.2"
        ndk { abiFilters += "arm64-v8a" }
    }
    // 签名策略：
    // - 团队统一 debug 签名（keystore/lanchong-debug.jks），避免不同机器构建签名不一致
    //   导致 INSTALL_FAILED_UPDATE_INCOMPATIBLE，只能卸载重装、丢失已导入的 1.8GB 权重。
    // - keystore 文件本身不入库（见 .gitignore），首次克隆需按 docs/build-android.md 生成。
    // - 正式发布请另行配置 release keystore（同样不入库）。
    signingConfigs {
        getByName("debug") {
            val debugKeystore = rootProject.file("keystore/lanchong-debug.jks")
            if (debugKeystore.exists()) {
                storeFile = debugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // 16KB 页对齐要求 ORT >= 1.22.0（1.20.0 的 libonnxruntime4j_jni.so 为 4KB 对齐）
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // RAW 显影：AndroidLibRaw 2.0.7（内含 LibRaw 0.21.2，LGPL-2.1，动态链接 .so；
    // 见仓库根目录 NOTICE）。minSdk 24，本工程 minSdk 26 满足。
    implementation("com.github.dburckh:AndroidLibRaw:2.0.7")
}
