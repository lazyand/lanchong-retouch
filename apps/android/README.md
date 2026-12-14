# 懒虫调色（LanChong）Android

纯离线 AI 构图裁剪 + 调色 Android app（v2.2，versionCode 13，包名
`com.lanchong.app`，arm64-v8a，minSdk 26 / targetSdk 35）。照片不出手机：
无 INTERNET 权限，选图走系统 Photo Picker，保存副本到
`Pictures/懒虫调色`，永不覆盖原图。

## 功能

- **智能构图**（FrameLite，Qwen3.5-0.8B 美学裁剪，Q8 GGUF + mmproj F16）：
  先裁后调，设置可关；裁剪框小于原图面积 20% 时警告，可一键不用裁重跑。
- **调色三模式**（VeraRetouch 复刻：0.5B VLM 大脑 + 可微渲染器）：
  自动 / 风格（中文标签映射英文 prompt）/ 参数（38 个 Lightroom 式滑杆）。
  界面全中文，模型内部保持英文。
- **中文分析**：英文推理完成后整段译中文（OPUS-MT en-zh 专用 NMT，
  int8 ONNX，约 2 秒），零英文残留、编号分段排版；设置可关翻译。
- **结果与详情**：结果页只显示调色图；点图进全屏详情（iOS 相册风），
  分界线拖动刮开对比（左「构图后」未调色 / 右调色后），非分界线状态
  双指缩放拖动；「按住看原图」显示未裁剪未调色真原图。
- **设置**：模型导入与状态、提示词可改（真实生效、持久保存、可恢复
  默认）、翻译开关、保存质量、智能构图开关、后台运行状态与诊断日志。
- **后台运行**：分析全程前台服务（specialUse）+ WakeLock，切后台/黑屏
  继续推进，通知栏显示阶段进度，完成自动停止不常驻；三处推理引擎
  线程自旋已关。**注意**：必须授予通知权限（点开始调色时弹窗），
  HyperOS 上无通知权限前台服务会被降级冻结；建议同时把电池设为
  「无限制」并开启自启动（设置 → 后台运行 有状态检测与一键跳转，
  诊断日志可查看复制）。

## 架构

三套模型轮流加载、用完释放，不共存，峰值内存为单模型量级：

| 阶段 | 模型 | 运行时 | 权重 |
|---|---|---|---|
| 构图 | FrameLite（Qwen3.5-0.8B+LoRA） | llama.cpp mtmd | Q8 GGUF 834MB + mmproj F16 205MB |
| 调色视觉 | FastViTHD + projector + head + decoder | MNN 3.6.2 fp16 | 约 265MB |
| 调色大脑 | Qwen2 0.5B（latent 捕获） | llama.cpp | Q8_0 tied GGUF 531MB |
| 翻译 | OPUS-MT en-zh 77M | ONNX Runtime 1.20 int8 | 约 149MB |

流水线：选图 → FrameLite 裁剪框 → 视觉塔+projector（256 image
embedding）→ LLM 生成英文分析并捕获三个 retouch 特殊 token 前一位置
hidden 拼 2688 latent → head → decoder 渲染 33³ LUT → 三线性套图
（长边 ≤4096）→ OPUS-MT 译中文 → 只显示结果 → 保存副本。

目录：`app/src/main/java/com/lanchong/app/` 下 ui / engine / translate /
data / service；native 在 `app/src/main/cpp/engine_jni.cpp`（llama.cpp
静态链入 + MNN 预编译 `libMNN.so`）；权重转换脚本在仓库根目录 `tools/`（见 docs/model-policy.md）。

## 构建

前置：JDK 17、Android SDK 35、NDK 27.2、Gradle 8.14；llama.cpp 源码
（需含 Qwen3.5/qwen35 + mtmd 支持）放 `third_party/llama.cpp`
（或改 `app/src/main/cpp/CMakeLists.txt` 的 `LLAMA_SRC`）。

```bash
./build-native.sh        # 编 liblanchong_jni.so + libc++_shared.so 进 jniLibs
./gradlew assembleDebug  # 或 gradle assembleDebug；签名自备，默认 debug 签名
```

## 模型权重（不随仓库分发，app 内导入）

转换脚本与步骤见仓库根目录 `tools/README.md`。官方来源：

- VeraRetouch：HF `Gyh68/VeraRetouch`（PyTorch safetensors 2.29GB）→
  `tools/veraretouch/` 转 MNN fp16 四件套 + GGUF Q8 tied，打包 zip 后
  设置 → 模型管理导入（约 770MB）。
- FrameLite：HF `zlab-sjtu/FrameLite`（224MB LoRA）+ 底座
  `Qwen/Qwen3.5-0.8B` → `tools/framelite/` 合并量化（约 991MB zip），
  设置 → 智能构图导入。
- OPUS-MT：HF `Helsinki-NLP/opus-mt-en-zh` → `tools/opus-mt/` 导出
  int8（约 112MB zip），设置 → 翻译模型导入。

卸载 app 会删除已导入权重（存应用外部私有目录）。

## 已知限制

- 参考图调色未实现（官方权重未公开）；风格幅度、参数色温响应、
  译文术语质量以真机为准；单张总耗时数十秒量级（小米 14 实测约 31 秒，
  含构图更久）；RAW 仅处理系统可解码格式。
- 许可见根目录 `NOTICE` 与 `LICENSE`：VeraRetouch 权重仅学术研究禁商用，发布/商用前
  必须重新核查全部模型许可。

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
