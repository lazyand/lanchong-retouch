# 版本管理与发布规范

本仓库包含两个独立发布的应用（Android、macOS），版本号分别管理，
但共享同一套版本语义与发布流程。

---

## 1. 版本号语义（Semantic Versioning）

格式：`MAJOR.MINOR.PATCH`

| 位 | 何时递增 | 示例 |
|---|---|---|
| `MAJOR` | 不兼容的用户可见变更（数据结构迁移、模型接口不兼容） | 2.0.0 → 3.0.0 |
| `MINOR` | 向后兼容的新功能 | 2.2.0 → 2.3.0 |
| `PATCH` | 向后兼容的缺陷修复 | 2.2.0 → 2.2.1 |

预发布版本：`2.3.0-beta.1`、`2.3.0-rc.1`。

### 各端版本号位置

| 端 | 版本名 | 版本码 | 文件 |
|---|---|---|---|
| Android | `versionName` | `versionCode`（单调递增整数） | `apps/android/app/build.gradle.kts` |
| macOS | `MARKETING_VERSION` | `CURRENT_PROJECT_VERSION` | `apps/macos/VeraRetouch.xcodeproj/project.pbxproj` |

**规则**：
- Android `versionCode` 每次发布必须 +1，**永不回退**（否则无法覆盖安装）。
- 两端版本号**不要求一致**，各自按自身变更节奏递增。
- 版本号只在 `release/*` 分支或发布 PR 中修改，功能分支不得改。

### Android 版本码换算（可选约定）

`versionCode = MAJOR * 10000 + MINOR * 100 + PATCH`

示例：`2.2.0` → `20200`。当前历史版本码为 13（早期未采用此约定），
从下一个 minor 版本起可切换到该约定，并在 CHANGELOG 中注明。

---

## 2. 变更日志（CHANGELOG）

遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 格式，
文件为 [CHANGELOG.md](../CHANGELOG.md)。

### 分类

`新增 Added` / `变更 Changed` / `弃用 Deprecated` / `移除 Removed` /
`修复 Fixed` / `安全 Security`

### 规则

- 每个面向用户的改动都记入 `[未发布]` 段落。
- 分类下按端标注：`**Android**` / `**macOS**` / `**工具**`。
- 发布时把 `[未发布]` 内容移到新版本号段落，并补日期与对比链接。
- 内部重构、文档修正可不记入。

---

## 3. Git 标签

格式：`<端>-v<版本号>`

```
android-v2.2.0
android-v2.3.0
macos-v1.0.0
macos-v1.1.0
```

- 使用**附注标签**（annotated），不用轻量标签。
- 标签只在 `main` 上打。
- 标签一旦推送**不删除、不移动**；发现打错则发新版本。

```bash
git tag -a android-v2.3.0 -m "Android v2.3.0"
git push origin android-v2.3.0
```

---

## 4. 发布流程

```
1. 准备   从 main 开 release/android-v2.3.0 分支
2. 定版   改版本号 + CHANGELOG 定版
3. 验证   两端构建通过、真机冒烟
4. 合入   PR → main（Squash）
5. 打标   git tag -a android-v2.3.0
6. 发布   GitHub Releases 上传产物 + 发布说明
7. 清理   删除 release 分支
```

### 发布检查清单

- [ ] 版本号已递增（Android `versionCode` 必须 +1）
- [ ] CHANGELOG 已定版并补日期
- [ ] 构建通过（`assembleRelease` / Xcode Archive）
- [ ] 真机冒烟：选图 → 构图 → 调色 → 翻译 → 保存 全链路
- [ ] 产物未包含模型权重（APK/DMG 体积核对）
- [ ] 签名使用发布密钥，非 debug 签名
- [ ] NOTICE 与许可信息随包分发
- [ ] Release 说明列出「已知限制」与「模型权重获取方式」

---

## 5. 产物分发

**产物不进 Git**，通过 GitHub Releases 分发。

| 产物 | 命名 | 内容 |
|---|---|---|
| Android APK | `lanchong-android-v2.3.0-arm64-v8a.apk` | 仅 APK，不含权重 |
| macOS 应用 | `lanchong-macos-v1.0.0.dmg` | 仅应用，不含权重 |
| 权重包（可选） | `lanchong-framelite-q8.zip` | 单独发布，注意许可 |

Release 说明中必须注明：
- 模型权重需另行下载（附链接与放置路径）
- 许可限制（VeraRetouch 权重仅限学术研究）
- 安装方式与最低系统要求

---

## 6. 版本兼容性记录

发布时在 CHANGELOG 中记录以下兼容性信息，便于回溯：

| 项目 | 说明 |
|---|---|
| 权重格式版本 | 权重包格式变更会影响已导入用户，需迁移说明 |
| 配置/数据格式 | 提示词、设置项结构的变更需提供默认值迁移 |
| 最低系统版本 | Android minSdk / macOS deployment target |
| 依赖大版本 | MNN、llama.cpp、MLX 的大版本升级 |
