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
    // 签名自备：默认使用 Android debug 签名即可构建安装；
    // 正式发布请在此配置自己的 keystore（切勿把 keystore 提交到仓库）。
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
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    // RAW 显影：AndroidLibRaw 2.0.7（内含 LibRaw 0.21.2，LGPL-2.1，动态链接 .so；
    // 见仓库根目录 NOTICE）。minSdk 24，本工程 minSdk 26 满足。
    implementation("com.github.dburckh:AndroidLibRaw:2.0.7")
}
