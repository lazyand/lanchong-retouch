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

### debug 签名（团队统一，必做）

不同机器用各自的默认 debug 签名构建时，覆盖安装会报
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`，只能卸载重装——**这会删除 app 内已导入的
1.8 GB 模型权重**。因此本项目统一使用一把 debug keystore。

`app/build.gradle.kts` 会读取 `apps/android/keystore/lanchong-debug.jks`。
该文件**不入库**（`.gitignore` 已忽略 `*.jks`），首次克隆需自行生成：

```bash
cd apps/android
mkdir -p keystore
keytool -genkeypair -v \
  -keystore keystore/lanchong-debug.jks \
  -storetype JKS -keyalg RSA -keysize 2048 -validity 10000 \
  -alias androiddebugkey -storepass android -keypass android \
  -dname "CN=Android Debug,O=Android,C=US"
```

生成后构建即自动使用。**多人协作时请各自生成**，或由项目负责人私下分发
（口令固定为 `android`，仅供本地调试，不要用于任何对外发布）。

> 若文件不存在，Gradle 会回退到 AGP 默认 debug 签名，不报错——但这样又会出现
> 签名不一致的问题。**建议每次换机器先确认该文件存在。**

### release 签名

正式发布请自行生成 release keystore，通过 `keystore.properties`（已忽略）或
环境变量注入，**切勿提交 keystore 或密码**。

### 16KB 页对齐

Android 15+ 设备（部分机型内核为 16KB 页）会校验 native 库的 `LOAD` 段对齐。
所有 `.so` 的 `p_align` 必须 ≥ `2**14`（16384）。

当前 `onnxruntime-android` 已升至 **1.22.0**，其 `libonnxruntime4j_jni.so`
才满足对齐要求（1.20.0 为 `2**12`，会触发系统兼容性警告）。升级 ORT 前请复查：

```bash
unzip -o app-debug.apk "lib/arm64-v8a/*" -d /tmp/vfy
for f in /tmp/vfy/lib/arm64-v8a/*.so; do
  echo "$f: $(objdump -p "$f" | grep -E '^\s+LOAD' | grep -oE '2\*\*[0-9]+' | sort -u)"
done
# 期望全部为 2**14
```

重新编译 native 库（`build-native.sh`）时需确保链接参数含 16KB 对齐
（NDK r28+ 默认支持；r27 需加 `-Wl,-z,max-page-size=16384`）。


## 模型权重

APK 不打包权重。首次运行需在 app 内「设置 → 模型管理」导入三个 zip，
或用 `tools/` 脚本自行转换生成，详见 [model-policy.md](model-policy.md)。

## 常见问题

- **native 编译失败**：确认 `third_party/llama.cpp` 存在且包含 mtmd 模块。
- **找不到 NDK**：检查 `ANDROID_NDK_HOME`，或修改 `build-native.sh` 中默认路径。
- **Gradle 下载慢**：配置国内镜像，或手动放置 wrapper 分发包。
