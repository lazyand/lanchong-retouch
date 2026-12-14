# 懒虫调色 · LanChong Retouch

纯离线 AI 修图应用：**智能构图裁剪 + 调色**。照片不出设备，全程本地推理。

本仓库是 Android 与 macOS 双端源码的单仓库（monorepo），共享模型转换脚本与文档。

> 当前状态：个人学习项目，未发布正式版本。模型权重的商用许可尚未澄清，
> 详见 [NOTICE](NOTICE) 与 [docs/model-policy.md](docs/model-policy.md)。

---

## 项目构成

| 目录 | 内容 | 技术栈 |
|---|---|---|
| [apps/android](apps/android/) | Android 端（v2.2） | Kotlin · Jetpack Compose · C++/JNI · MNN · llama.cpp |
| [apps/macos](apps/macos/) | macOS 端 | Swift · SwiftUI · MLX |
| [tools](tools/) | 模型权重转换脚本 | Python · ONNX · GGUF · MNN |
| [docs](docs/) | 构建、规范、决策记录 | Markdown |
| `models/` | 本地模型权重（**不入库**） | — |
| `artifacts/` | 本地构建产物与原始源码归档（**不入库**） | — |

## 核心能力

- **智能构图**（FrameLite，Qwen3.5-0.8B 美学裁剪）：先裁后调，可在设置中关闭。
- **调色三模式**（VeraRetouch 复刻：0.5B VLM 大脑 + 可微渲染器）：
  自动 / 风格 / 参数（38 个滑杆），界面全中文，模型内部保持英文。
- **中文分析**（OPUS-MT en-zh 专用 NMT）：英文推理结果整段译为中文，零英文残留。
- **结果与详情**：全屏对比、分界线刮开对比、按住看原图。
- **完全离线**：Android 端无 INTERNET 权限，选图走系统 Photo Picker。

架构细节见 [apps/android/README.md](apps/android/README.md)。

## 快速开始

### 克隆仓库

```bash
git clone git@github.com:<your-account>/lanchong-retouch.git
cd lanchong-retouch
```

仓库很轻（约 15 MB），模型权重需另行获取。

### Android

```bash
cd apps/android
./build-native.sh        # 编 native 库（需 NDK 27.2 + llama.cpp 源码）
./gradlew assembleDebug  # 或 gradle assembleDebug
```

完整前置条件见 [docs/build-android.md](docs/build-android.md)。

### macOS

用 Xcode 打开 `apps/macos/VeraRetouch.xcodeproj`，配置签名后运行。
权重放置与依赖说明见 [docs/build-macos.md](docs/build-macos.md)。

### 模型权重

权重不随仓库分发，需按 [docs/model-policy.md](docs/model-policy.md) 下载或
用 [tools/README.md](tools/README.md) 的脚本转换生成。

## 仓库规范

提交代码前请阅读：

- [docs/repo-layout.md](docs/repo-layout.md) — 目录结构与文件管理规范
- [docs/git-workflow.md](docs/git-workflow.md) — 分支模型、提交信息、代码评审
- [docs/versioning.md](docs/versioning.md) — 版本号、打标签、发布流程
- [docs/model-policy.md](docs/model-policy.md) — 模型权重管理策略
- [docs/signing.md](docs/signing.md) — 团队统一签名与验证
- [CONTRIBUTING.md](CONTRIBUTING.md) — 贡献流程速查

## 许可

项目代码采用 [Apache License 2.0](LICENSE)。
macOS 端派生自 Apple VeraRetouch 示例工程，第三方组件与模型许可详见 [NOTICE](NOTICE)。

**模型权重许可与代码许可相互独立**，VeraRetouch 权重仅限学术研究、禁止商用。
发布或商用前必须重新核查，详见 [NOTICE](NOTICE)。
