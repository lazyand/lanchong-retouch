# 目录结构与文件管理规范

本仓库采用 **monorepo** 结构，把 Android、macOS 两端源码与共享的模型转换脚本
放在同一个仓库里。本文定义每个目录的职责边界，以及「什么该进 Git、什么不该进」。

---

## 1. 顶层目录

```
lanchong-retouch/
├── apps/                  # 应用源码（可交付的客户端）
│   ├── android/           # Android 端
│   └── macos/             # macOS 端
├── tools/                 # 模型权重转换脚本（跨端共享）
│   ├── veraretouch/       # 调色模型转换
│   ├── framelite/         # 构图模型转换
│   └── opus-mt/           # 翻译模型转换
├── docs/                  # 文档：构建、规范、决策记录
├── models/                # 模型权重（本地，.gitignore）
├── artifacts/             # 构建产物与原始归档（本地，.gitignore）
├── .github/               # CI 工作流、Issue/PR 模板
├── README.md              # 项目入口
├── CONTRIBUTING.md        # 贡献指南
├── CHANGELOG.md           # 变更日志
├── LICENSE                # Apache-2.0
├── NOTICE                 # 第三方许可与归属声明
├── .gitignore             # 忽略规则（按类别分节）
├── .gitattributes         # 换行符、二进制、语言统计
└── .editorconfig          # 编辑器统一配置
```

### 顶层目录的职责边界

| 目录 | 放什么 | 不放什么 |
|---|---|---|
| `apps/` | 能独立构建出产物的应用工程 | 共享库、脚本、文档 |
| `tools/` | 只跑一次、产出权重包的转换脚本 | 运行时依赖、模型文件 |
| `docs/` | 人读的说明文档、规范、ADR | 代码、生成物 |
| `models/` | 下载或转换得到的权重 | 任何需要入库的内容 |
| `artifacts/` | 本地构建产物、原始源码归档 | 需要版本管理的内容 |

---

## 2. 应用目录内部约定

### 2.1 Android（`apps/android/`）

```
apps/android/
├── app/
│   └── src/main/
│       ├── java/com/lanchong/app/
│       │   ├── ui/          # Compose 界面：App、DetailScreen、ModePanels、SettingsScreen
│       │   ├── engine/      # 推理编排：RetouchPipeline、FrameLiteCrop、NativeEngine、Modes
│       │   ├── translate/   # 翻译：AnalysisTranslator、OpusTranslator
│       │   ├── data/        # 持久化：Stores
│       │   ├── service/     # 前台服务与诊断：ProcessingService、DiagLog
│       │   └── MainActivity.kt
│       ├── cpp/             # native：engine_jni.cpp + CMakeLists + MNN 头文件
│       ├── jniLibs/         # 预编译 .so（仅 libMNN.so 入库）
│       ├── res/             # Android 资源
│       └── AndroidManifest.xml
├── build-native.sh          # native 构建脚本
├── build.gradle.kts         # 根构建脚本
├── settings.gradle.kts
└── gradle.properties
```

**分层规则**：`ui` 不直接调用 native；一切推理编排经 `engine/` 暴露的接口。
新增模块时先判断它属于 ui / engine / translate / data / service 哪一层，
不要新建平行目录。

### 2.2 macOS（`apps/macos/`）

```
apps/macos/
├── VeraRetouch App/         # 应用层：SwiftUI 视图与 ViewModel
├── VeraRetouchCore/         # 核心推理（Swift Package 形式）
│   └── model/               # 权重目录（本地，.gitignore）
├── Video/                   # 相机与视频帧处理
├── Configuration/           # Build.xcconfig
├── VeraRetouch.xcodeproj/   # Xcode 工程
└── get_pretrained_mlx_model.sh
```

> 目录名沿用上游工程命名（`VeraRetouch`），以便与上游 diff、合入补丁。
> 应用对外的中文名在 `Info.plist` 与界面文案中体现。

---

## 3. 入库 / 不入库 判定表

判定顺序：**体积 → 可复现性 → 敏感性**。

| 类别 | 入库？ | 原因 |
|---|---|---|
| 源码（.kt/.swift/.cpp/.py/.sh） | ✅ | 核心资产 |
| 构建配置（gradle、CMake、xcodeproj、xcconfig） | ✅ | 构建可复现的前提 |
| 文档（README、docs、CHANGELOG） | ✅ | 协作与追溯 |
| 预编译依赖（`libMNN.so`，2.4 MB） | ✅ | 上游二进制，无法本地重现 |
| MNN 头文件（`cpp/include/MNN/`） | ✅ | 编译所需，体积小 |
| 图标与资源（PNG、xcassets） | ✅ | 体积可控，界面所需 |
| 模型权重（gguf/mnn/onnx/safetensors/zip） | ❌ | GB 级，GitHub 单文件上限 100 MB |
| 构建产物（APK/AAB/DMG/`.so` 产物） | ❌ | 可重建 |
| 签名文件（keystore/jks/证书） | ❌ | **安全风险** |
| 本地配置（local.properties、keystore.properties） | ❌ | 机器相关 |
| 第三方源码（llama.cpp） | ❌ | 体积大，按需放置 |
| IDE 配置（.idea/.vscode） | ❌ | 个人偏好 |

### 判定原则

1. **能重建的就不入库**：构建产物、编译生成的 `.so` 一律忽略。
2. **能下载的就不入库**：模型权重、llama.cpp 源码通过文档说明获取方式。
3. **密钥永不入库**：任何 keystore、token、证书都不进 Git，包括历史提交。
4. **体积阈值 5 MB**：单个文件超过 5 MB 需在 PR 中说明理由；超过 50 MB 一律拒绝。
5. **例外要写理由**：`libMNN.so` 是唯一入库的二进制，因为它无公开的
   arm64-v8a Android 预编译包，自行编译成本过高。

---

## 4. 新增文件的放置决策树

```
新文件要入库
├── 是源码？
│   ├── Android 专用 → apps/android/
│   ├── macOS 专用   → apps/macos/
│   └── 两端共享     → 目前无共享库；先放 tools/ 或 docs/，出现第二处复用时再抽取
├── 是文档？
│   ├── 构建/运行说明 → docs/build-*.md
│   ├── 规范/流程     → docs/*.md
│   └── 设计决策      → docs/adr/NNNN-*.md
├── 是脚本？→ tools/<模型名>/
└── 是资源？→ 跟随所属应用的资源目录
```

---

## 5. 命名规范

| 对象 | 规则 | 示例 |
|---|---|---|
| 目录 | 小写 + 连字符（文档、脚本目录） | `opus-mt`、`source-archives` |
| 代码目录 | 跟随语言惯例（Kotlin 小写、Swift 首字母大写） | `engine/`、`VeraRetouchCore/` |
| 源文件 | 跟随语言惯例 | `RetouchPipeline.kt`、`ContentView.swift` |
| 文档 | 小写 + 连字符 + `.md` | `build-android.md` |
| 脚本 | 数字前缀表示执行顺序 | `01_merge_lora.py` |
| 权重包 | `<产品>-<用途>-<量化>.zip` | `lanchong-framelite-q8.zip` |

**禁止**：中文文件名（除上游原样保留的说明文档）、空格、特殊字符。
历史遗留的中文文件（如 `编译说明-懒虫调色.md`）已迁移到 `docs/` 并改为英文名。

---

## 6. 文件头与注释规范

- **源文件**：保持原文件头部版权声明，不得删除第三方版权。
- **新增源文件**：不强制加版权头；如需加，格式为
  `Copyright 2026 懒虫调色项目作者`，并注明 Apache-2.0。
- **注释语言**：面向开发者的注释用中文；标识符、日志、模型提示词用英文。
- **TODO**：格式 `TODO(姓名或日期): 说明`，便于检索。
