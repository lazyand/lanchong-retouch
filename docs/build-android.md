# Android 端构建说明

- 项目位置：`apps/android/`
- 包名：`com.lanchong.app`，版本 v2.2（versionCode 13）
- ABI：仅 `arm64-v8a`；minSdk 26 / targetSdk 35 / compileSdk 35
- 目标机型调优：小米 14（骁龙 8 Gen 3，Cortex-X4/A720，armv8.6 + dotprod + i8mm + fp16）

## 前置条件

| 依赖 | 版本 | 说明 |
|---|---|---|
| JDK | 17+ | Gradle 与 AGP 8.7.3 要求 |
| Android SDK | 35 | `ANDROID_HOME` 指向 SDK 根目录 |
| Android NDK | 27.2.12479018 | 编 native 库 |
| Gradle | 8.14 | 或使用仓库内 wrapper |
| llama.cpp 源码 | 含 Qwen3.5/qwen35 + mtmd | 放 `apps/android/third_party/llama.cpp` |

> llama.cpp 源码不入库（体积大、需特定分支）。也可通过
> `-DLLAMA_SRC=/path/to/llama.cpp` 覆盖 `CMakeLists.txt` 中的默认路径。

## 构建步骤

```bash
cd apps/android

# 1. 编译 native 库（llama.cpp 静态链入 + MNN 预编译）
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/27.2.12479018
./build-native.sh

# 2. 编译 APK
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

`build-native.sh` 会把 `liblanchong_jni.so` 与 `libc++_shared.so` 复制进
`app/src/main/jniLibs/arm64-v8a/`。这两个文件是构建产物，已被忽略；
预编译的 `libMNN.so` 属于依赖，**需要入库**（约 2.4 MB）。

## 签名

仓库不包含任何签名文件。debug 构建使用 Android 默认 debug 签名即可安装。
正式发布请自行生成 keystore，并通过 `keystore.properties`（已忽略）或
环境变量注入，**切勿提交 keystore 或密码**。

## 模型权重

APK 不打包权重。首次运行需在 app 内「设置 → 模型管理」导入三个 zip，
或用 `tools/` 脚本自行转换生成，详见 [model-policy.md](model-policy.md)。

## 常见问题

- **native 编译失败**：确认 `third_party/llama.cpp` 存在且包含 mtmd 模块。
- **找不到 NDK**：检查 `ANDROID_NDK_HOME`，或修改 `build-native.sh` 中默认路径。
- **Gradle 下载慢**：配置国内镜像，或手动放置 wrapper 分发包。
