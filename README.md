<div align="center">

<img src="docs/images/icon.png" width="112" alt="懒虫调色图标">

# 懒虫调色

**端侧 AI 调色，照片不出手机。**

选一张照片，智能构图、自动调色、中文分析——全程在手机本地完成，不联网、不上传。

</div>

<p align="center">
  <img src="docs/images/home.png" width="200" alt="首页">
  <img src="docs/images/result.png" width="200" alt="调色结果">
  <img src="docs/images/immersive.png" width="200" alt="沉浸看图">
  <img src="docs/images/settings.png" width="200" alt="设置">
</p>

> 演示图为 UI 渲染示意，非真机截图。

## 它能做什么

- **智能构图裁剪**：先帮你把画面裁到好看的构图，再调色；不想要可以关。
- **调色三模式**：自动（一键出片）/ 风格（选个味道）/ 参数（38 个滑杆精细控制）。
- **中文分析**：调了什么、为什么调，用中文说清楚，没有英文残留。
- **RAW 显影**：尼康 NEF 等相机 RAW 全尺寸显影调色导出，不降分辨率；大图、透明 PNG 导出不缩水。
- **沉浸看图**：点图全屏欣赏，双指缩放、双击放大，分界线刮开对比调色前后。
- **三套主题**：浅色 / 深色 / 跟随系统，HyperOS 风格界面与弹簧动效。
- **纯离线**：调色全程本地推理，照片不出手机。唯一的联网用途是你在设置里主动下载模型权重。

## 工作原理

三个端侧模型接力，轮流加载、用完释放，普通旗舰机就能跑：

```
照片 → FrameLite 0.8B 智能构图 → VeraRetouch 0.5B 调色 → OPUS-MT 中文分析 → 结果
```

- **FrameLite**（Qwen3.5-0.8B 美学裁剪）：判断画面哪里值得留，给出裁剪框。
- **VeraRetouch**（0.5B VLM 大脑 + 可微渲染器）：理解光线色彩，输出调色计划并渲染，LUT 精度可调（17³/33³/65³）。
- **OPUS-MT**（en-zh 专用翻译）：把英文分析整段译成中文显示。

## 安装与权重

1. 安装 APK（Android，arm64）。
2. 模型权重不随仓库和 APK 分发，需自行准备后在「设置 → 模型管理」导入；
   App 内置按需下载器（断点续传 + 哈希校验），权重托管地址就绪后即可一键下载。
   三个包：调色包约 770MB、构图包约 991MB、翻译包约 112MB，按需取用。

> **权重许可提醒**：VeraRetouch 权重仅限学术研究、禁止商用，且未授予再分发授权；
> FrameLite / Qwen 为 Apache-2.0，OPUS-MT 为 CC BY 4.0。详见 [NOTICE](NOTICE) 与
> [docs/model-policy.md](docs/model-policy.md)。

## 从源码构建

```bash
cd apps/android
./build-native.sh        # 编 native 库（需 NDK 27.2 + llama.cpp 源码）
./gradlew assembleDebug
```

完整前置条件见 [docs/build-android.md](docs/build-android.md)。

## 技术栈

Kotlin · Jetpack Compose · C++/JNI · MNN · llama.cpp · ONNX Runtime · LibRaw · Haze

## 仓库规范

- [docs/repo-layout.md](docs/repo-layout.md) — 目录结构与文件管理规范
- [docs/git-workflow.md](docs/git-workflow.md) — 分支模型、提交信息、代码评审
- [docs/versioning.md](docs/versioning.md) — 版本号、打标签、发布流程
- [docs/model-policy.md](docs/model-policy.md) — 模型权重管理策略
- [CONTRIBUTING.md](CONTRIBUTING.md) — 贡献流程速查

## 许可

项目代码采用 [Apache License 2.0](LICENSE)。
第三方组件与模型权重许可与代码许可相互独立，详见 [NOTICE](NOTICE)。
个人学习项目，未发布正式版本。
