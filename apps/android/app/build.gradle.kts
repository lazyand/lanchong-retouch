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
        versionCode = 39
        versionName = "2.3.23"
        ndk { abiFilters += "arm64-v8a" }
    }
    // 签名策略（详见 docs/signing.md）：
    // - debug 使用团队统一签名 keystore/lanchong-debug.jks（随仓库分发），
    //   保证任何机器构建的 APK 都能覆盖安装，无需卸载重装、不丢失已导入的 1.8GB 权重。
    // - 该 keystore 口令为公开惯例值，仅限本地调试与内部测试，禁止对外发布。
    // - release 不使用此签名：对外发布必须另配强口令的 release keystore（不入库），
    //   否则任何人都能签出可覆盖安装的伪官方版本。
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/lanchong-debug.jks")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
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
    buildFeatures { compose = true; buildConfig = true }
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
    // 毛玻璃真背景模糊：Haze 1.1.0 与 Kotlin 2.0.21 / Compose UI 1.7.x 精确匹配
    implementation("dev.chrisbanes.haze:haze:1.1.0")
    // 设置图标：自研手绘矢量图标（ui/SettingsIcons.kt），不导图标库。
    // 单元测试（规格测试）：纯逻辑测试，CI 可跑，不依赖真机
    testImplementation("junit:junit:4.13.2")
}
