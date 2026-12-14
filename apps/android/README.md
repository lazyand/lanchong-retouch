# 懒虫调色 Android（v1.1，引擎已接入）

与「简卡」代码完全分开的独立工程。双运行时引擎（云端全链路已验证，
见 `../hidden_files/engine-spike/REPORT.md`）：

- **MNN 3.6.2**（官方 Android 预编译 `libMNN.so`，CPU）：FastViTHD 视觉塔
  + mm_projector + retouch_head + retouch_decoder（fp16 权重）
- **llama.cpp**（存量源码 `~/workspace/.tmp/llama.cpp` 静态链入
  `liblanchong_jni.so`，armv8.6+dotprod+i8mm+fp16）：Qwen2 GGUF Q8_0 tied，
  256 image embedding 注入、贪心生成、捕获三个 retouch 特殊 token
  (151646/151647/151648) 前一位置 hidden 拼 2688 latent
- 流水线：选图 → 预处理（黑边 pad 正方形、长边 1024、/255、无归一化）
  → 视觉+projector → LLM 生成（英文流式显示，完成后离线词典译中文）
  → head → decoder 渲染 33³ LUT → 三线性套图（长边 ≤4096）
  → 只显示结果图 → 保存副本到 Pictures/懒虫调色
- 包名 `com.lanchong.app`，versionCode 2 / versionName 1.1
- 纯离线：无 INTERNET 权限；选图走系统 Photo Picker
- 权重不进 APK：模型管理页一键导入 `lanchong-weights-q8.zip`
  （5 个文件共 807,124,176 字节）解压到
  `Android/data/com.lanchong.app/files/models/`，也可逐个导入/手动复制；
  缺文件在首页与模型页逐个标注。GGUF 槽位兼容 Q4_K_M tied 文件。
- 分析可取消（LLM 生成中逐 token 检查；视觉/渲染阶段在阶段间检查），
  失败有出口页（重新选图/模型管理/回首页）
- 风格/参数/参考模式仍为「即将推出」

## v2.1 后台空转修复

- 调色+翻译全程前台服务（specialUse，本地 AI 图片处理）：前台点击开始时
  启动，切后台继续跑，低重要性通知显示当前阶段、点击回 app；服务期间持
  partial WakeLock 保黑屏推进，完成发一条完成通知、失败/取消直接停，
  进度通知不常驻，WakeLock 随停服务立即释放（30 分钟超时兜底）。
  不申请 POST_NOTIFICATIONS：无通知权限时通知不显示但服务照跑，可在
  系统设置里可选开启通知（设置页已注明）。分析页计时标注实际运行耗时。
- ggml 线程池关自旋：三处 llama context 自建 `poll=0` threadpool 并
  `llama_attach_threadpool`，context 释放后 `ggml_threadpool_free`
  （数值路径不变，仅等待方式；mtmd 视觉池上游已是 poll=0）。
- 分析页计时改 `SystemClock.elapsedRealtime` 时间戳差，冻结恢复后显示
  真实耗时。
- versionCode 12 / versionName 2.1，固定签名覆盖升级。

## 构建（云端同简卡环境）

先编 native（产物进 `app/src/main/jniLibs/arm64-v8a/`，已随工程保存，
不改 native 时可跳过）：

```bash
./build-native.sh   # cmake + NDK 27.2, -j2; llama.cpp 只读引用存量源码
```

再启动本地 Maven 镜像 `~/workspace/toolchain/mavenmirror.py`（[::1]:18081），然后：

```bash
export JAVA_HOME=~/workspace/toolchain/jdk17
export ANDROID_HOME=~/workspace/toolchain/android-sdk
export GRADLE_USER_HOME=~/workspace/toolchain/guh
export LANG=C.UTF-8
export LD_PRELOAD=~/workspace/toolchain/loop6.so
export TMPDIR=~/workspace/toolchain/tmp
~/workspace/toolchain/gradle814/bin/gradle --no-daemon assembleDebug
```

固定签名 `~/workspace/toolchain/fixed-debug.keystore`（与简卡同一把，
但包名不同可共存安装，可覆盖升级 v1.0）。

## 未验证（待真机）

云端无真机/模拟器，以下均未实测：MNN 在小米 14 上的推理正确性与速度、
llama.cpp 生成速度与发热、总耗时、LUT 套图效果与 iOS 版一致性、
zip 导入 807MB 的耗时与稳定性。真机验证：装 APK → 模型管理导入
权重包 → 首页选图 → 看阶段文案与英文流式分析 → 结果图与中文译文 →
保存。预期量级（粗估，未实测）：视觉数秒、LLM 生成数百 token
约十几到几十秒、渲染+套图数秒。

## RAW 显影原型（未真机验证）

- 选图改系统文件选择器 `image/*`（Photo Picker 多半不露 NEF），
  持久化读权限；JPEG/PNG/HEIC 等非 RAW 路径不变。
- `ImageStore.loadPreview` 先按文件头魔数判定 RAW（TIFF 头
  II*\0/MM\0* 覆盖 NEF/CR2/ARW/DNG 等，另含 CR3 ftyp+crx、RAF、
  ORF、RW2、CRW、X3F、MRW 特征），命中走 LibRaw 显影
  （`data/RawDeveloper.kt`）：相机白平衡、高光混合重建
  （highlight=2）、默认标准色调曲线、sRGB、8bit、半尺寸后按
  maxDim 缩小，软件 Bitmap 喂现有流水线；方向由 LibRaw 按 EXIF
  校正，不再叠加旋转。
- 显影失败回退 BitmapFactory 内嵌预览，首页预览下方与诊断日志
  标注「RAW 显影失败，基于内嵌预览图」；成功标注
  「RAW 显影（LibRaw 半尺寸）」并记耗时。
- 依赖 AndroidLibRaw 2.0.7（JitPack，内含 LibRaw 0.21.2，
  LGPL-2.1 动态链接，见根目录 `NOTICE`）。
- 未验证：真机 NEF 显影效果/耗时/内存峰值（openFd 内含 unpack
  全尺寸原始数据，半尺寸只减输出）、竖拍方向、与内嵌预览的
  亮度/色彩差异；预览与调色各显影一次，未做缓存。
