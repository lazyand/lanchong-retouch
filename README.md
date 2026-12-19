<div align="center">

<img src="docs/images/icon.png" width="112" alt="懒虫调色图标">

# 懒虫调色

**端侧 AI 调色，照片不出手机。**

选一张照片，智能构图、自动调色、分析说明——全程在手机本地完成，不联网、不上传。

</div>

<p align="center">
  <img src="docs/images/home.svg" width="200" alt="首页">
  <img src="docs/images/processing.svg" width="200" alt="正在调色">
  <img src="docs/images/result.svg" width="200" alt="调色前/后对比">
</p>

## 它能做什么

- **智能构图裁剪**：先帮你把画面裁到好看的构图，再调色；不想要可以关。
- **调色三模式**：自动（一键出片）/ 风格（选个味道）/ 参数（38 个滑杆精细控制）。
- **分析说明**：调了什么、为什么调，说清楚。
- **RAW 显影**：尼康 NEF 等相机 RAW 全尺寸显影调色导出，不降分辨率；大图、透明 PNG 导出不缩水。
- **沉浸看图**：点图全屏欣赏，双指缩放、双击放大，分界线刮开对比调色前后。
- **三套主题**：浅色 / 深色 / 跟随系统，HyperOS 风格界面与弹簧动效。
- **纯离线**：调色全程本地推理，照片不出手机。唯一的联网用途是你在设置里主动下载模型权重。

## 工作原理

三个端侧模型接力，轮流加载、用完释放，普通旗舰机就能跑：

```
照片 → FrameLite 0.8B 智能构图 → VeraRetouch 0.5B 调色 → OPUS-MT 分析说明 → 结果
```

- **FrameLite**（Qwen3.5-0.8B 美学裁剪）：判断画面哪里值得留，给出裁剪框。
- **VeraRetouch**（0.5B VLM 大脑 + 可微渲染器）：理解光线色彩，输出调色计划并渲染，LUT 精度可调（17³/33³/65³）。
- **OPUS-MT**：分析文本处理，生成可读的分析说明。

## 模型能力

手机修图长期被困在两个极端之间：传统滤镜是不可解释的黑箱，云端大模型则要求把照片
交出去。本项目采用的三个模型，分别从构图、调色与分析三个环节，把专业修图的决策链
完整搬到端侧。

**构图：从候选筛选到直接决策。** 美学裁剪需要在主体、上下文与画面边界之间取得平衡，
大体积视觉语言模型虽具备语义理解，却难以部署于移动端。FrameLite 以 Qwen3.5-0.8B
为骨干，通过三阶段训练——空间理解与构图学习、在线质量引导监督、贪心参照优化——
将裁剪建模为直接决策问题：模型不生成候选集再逐一打分，而是直接预测完整的裁剪框。
论文实验表明，该模型在三个美学裁剪基准上以同一权重取得领先结果，超越体积更大的
替代方案，而其任务权重仅 224MB。

**调色：让修图从黑箱变为可推理的过程。** VeraRetouch（SIGGRAPH 2026）提出首个
全可微的多任务推理修图框架：0.5B 视觉语言模型作为推理中枢，依据画面语义与指令
生成调色计划；全可微渲染器取代外部修图工具，使像素级调整可以端到端训练。光线、
全局色彩与特定颜色三组控制潜变量彼此解耦，每一步调整都有明确的语义、方向与数值。
其训练数据 AetherRetouch-1M+ 是首个百万级专业修图数据集，由逆退化流程构建——
从专业成品反推修图前的状态与参数。该框架已在 iPhone 上完成全端侧部署验证；
本项目将其移植至 Android，并补齐 RAW 显影与全尺寸导出。

**分析：决策可读。** 调色计划经 OPUS-MT 处理后以可读文本呈现，用户看到的不只是
结果，还有问题诊断与调整理由。

整条流水线约 1.9GB 权重，模型轮流加载、用完释放；单张调色在小米 14 上约几十秒，
切后台或黑屏均可继续。照片从选入到导出，始终不离开手机。

## 工程实现

把论文原型落到真机，难点不在模型本身，而在端侧约束下的系统工程：

- **多运行时集成**：MNN / llama.cpp / ONNX Runtime 三套推理引擎并存，经 C++/JNI
  统一调度；调色渲染器烘焙为 LUT 执行，精度 17³/33³/65³ 预览与导出分别可调。
- **内存调度**：约 1.9GB 权重三模型轮流加载、用完释放，峰值受控；前台服务保活，
  调色切后台或黑屏不中断，并针对 HyperOS 的内存回收策略做适配。
- **RAW 全链路**：LibRaw 显影，预览半尺寸、调色与导出全尺寸；非 RAW 大图与透明
  PNG 导出不降分辨率、不丢透明通道。
- **平台适配**：arm64，8 个 native 库全部 16KB 页对齐；横屏、深色主题、沉浸看图
  与弹簧动效按 HyperOS 设计语言实现。
- **鲁棒性**：主题崩溃自动回退、下载断点续传与 SHA-256 校验、失败保留断点重试——
  任何状态都锁不死用户。
- 代码约 9800 行（Kotlin + C++/JNI），Kotlin 6200 行。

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

## 致谢与引用

本项目站在以下开源研究的基础上，感谢原作者的公开工作：

- **VeraRetouch**（调色核心）— vivo BlueImage Lab × 浙江大学，SIGGRAPH 2026。
  论文：[arXiv:2604.27375](https://arxiv.org/abs/2604.27375) ·
  代码：[OpenVeraTeam/VeraRetouch](https://github.com/OpenVeraTeam/VeraRetouch) ·
  项目页：[apollo-yi.github.io/VeraRetouch](https://apollo-yi.github.io/VeraRetouch/)
- **FrameLite**（智能构图）— 上海交通大学，基于 Qwen3.5-0.8B。
  论文：[arXiv:2610.17639](https://arxiv.org/abs/2610.17639) ·
  代码：[JianzeLi-114/FrameLite](https://github.com/JianzeLi-114/FrameLite)
- **OPUS-MT**（分析文本处理）— Helsinki-NLP，CC BY 4.0。
  模型：[Helsinki-NLP/opus-mt-en-zh](https://huggingface.co/Helsinki-NLP/opus-mt-en-zh)

```bibtex
@article{guo2026veraretouch,
  title  = {VeraRetouch: A Lightweight Fully Differentiable Framework for Multi-Task Reasoning Photo Retouching},
  author = {Yihong Guo and Youwei Lyu and Jiajun Tang and Yizhuo Zhou and Hongliang Wang and Jinwei Chen and Changqing Zou and Qingnan Fan},
  year   = {2026},
  eprint = {2604.27375},
  archivePrefix = {arXiv}
}
@article{li2026framelite,
  title  = {FrameLite: Decision-Oriented Aesthetic Cropping with a Compact Vision--Language Model},
  author = {Li, Jianze and Liu, Kai and Zhang, Ziqing and Zhang, Weihang and Guo, Yong and Kong, Linghe and Zhang, Yulun},
  year   = {2026},
  eprint = {2610.17639},
  archivePrefix = {arXiv}
}
```
