# 变更日志

本文件记录本项目的所有重要变更。

格式遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。
版本与发布规范见 [docs/versioning.md](docs/versioning.md)。

分类：`新增` / `变更` / `弃用` / `移除` / `修复` / `安全`

---

## [未发布]

### 新增

- **仓库**：初始化 monorepo 结构，合并 Android 与 macOS 双端源码。
- **仓库**：建立文件管理规范、Git 工作流、版本管理与模型权重策略文档。
- **仓库**：配置 `.gitignore`、`.gitattributes`、`.editorconfig` 统一仓库卫生。
- **仓库**：补充 Apache-2.0 许可与第三方归属声明（NOTICE）。
- **Android**：LUT 精度设置，预览/导出分档可调（17³/33³/65³）。
  保存或分享时按导出档重新烘焙 LUT，不重跑视觉与 LLM，兼顾出图速度与画质。
- **Android**：RAW 显影原型（AndroidLibRaw 2.0.7 / LibRaw 0.21.2），
  支持 NEF/CR3/ARW/DNG/ORF/RW2/RAF 等格式；按文件头魔数分流，非 RAW 路径不受影响。
  显影失败时回退内嵌预览并在首页标注来源。
- **Android**：Gradle Wrapper（Gradle 8.13），`./gradlew` 开箱可用。

### 变更

- **仓库**：模型转换脚本从 `apps/android/tools/` 提升到根目录 `tools/`，
  作为跨端共享资产。
- **仓库**：原始源码归档与构建产物移至 `artifacts/`（不入库）。
- **文档**：macOS 编译说明从源码包内迁移到 `docs/build-macos.md`。
- **Android**：选图器改为系统文件选择器，以便选到 NEF 等 RAW 文件。
- **Android**：统一团队 debug 签名。`keystore/lanchong-debug.jks` 随仓库分发，
  所有机器构建的 APK 可互相覆盖安装，避免签名不一致导致卸载重装、
  丢失已导入的 1.8 GB 权重。该签名仅限调试与内部测试，release 另行配置。

### 修复

- **Android**：16KB 页对齐。`onnxruntime-android` 1.20.0 → 1.22.0，
  修复 `libonnxruntime4j_jni.so` 的 `LOAD` 段仅为 4KB 对齐、
  在 Android 17 上触发系统兼容性警告的问题。
- **Android**：`build-native.sh` 的宿主系统判断改为 `uname -s` 分支，
  修复 macOS 上因硬编码 `linux-x86_64` 导致找不到 NDK 工具链的问题。

### 已知限制

- **Android**：`liblanchong_jni.so` 仍为 4KB 对齐（旧版编译产物）。
  当前 4KB 页设备可正常加载，但在真正的 16KB 页设备上会失败。
  重编 native 库时需加 `-Wl,-z,max-page-size=16384`。
- **Android**：RAW 显影为原型，全尺寸导出未实现；
  预览与调色各显影一次（未缓存），大文件可能有内存峰值。

---

## Android

### [2.2] - 2026-12-13

#### 新增

- 调色+翻译全程前台服务（specialUse）+ WakeLock，切后台/黑屏继续推进。
- 通知栏显示阶段进度，完成自动停止不常驻。
- 设置页新增后台运行状态检测与一键跳转电池优化/自启动设置。
- 诊断日志查看与复制。

#### 变更

- 必须申请通知权限：无通知权限时 FGS 通知被隐藏，HyperOS 会降级冻结进程。
- 三处推理引擎线程自旋已关闭。

#### 修复

- 修复 HyperOS 上切后台卡死问题（v2.1 遗留）。

### [2.1] - 2026-12-12

#### 新增

- 智能构图（FrameLite）：先裁后调，设置可关；裁剪框小于原图 20% 时警告。
- 中文分析翻译（OPUS-MT en-zh int8），零英文残留、编号分段排版。
- 结果页全屏详情：分界线刮开对比、双指缩放、按住看原图。

#### 变更

- 调色三模式（自动/风格/参数）界面全中文，模型内部保持英文。

---

## macOS

### [1.0] - 2026-12-13

#### 新增

- 基于 VeraRetouch 官方源码的 macOS 版本，界面汉化、应用改名。
- 四模式：自动调色 / 风格调色 / 参数调色 / 参考图调色。

#### 变更

- 风格标签保留英文（作为模型提示词，效果最佳）。

#### 已知限制

- 参考图调色依赖未公开权重，功能不可用。
- 权重需手动下载放置（约 2.3 GB 全精度 / 1.1 GB int8）。

---

## 工具

### [1.0] - 2026-12-13

#### 新增

- `tools/veraretouch/`：PyTorch → ONNX → MNN fp16 + GGUF Q8 转换流水线。
- `tools/framelite/`：LoRA 合并 + GGUF 量化。
- `tools/opus-mt/`：OPUS-MT en-zh int8 ONNX 导出。
- 数值交叉验证与端到端冒烟脚本。
