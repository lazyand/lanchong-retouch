# 贡献指南

感谢关注懒虫调色。本文是贡献流程速查，完整规范见 `docs/`。

---

## 开始之前

1. 阅读 [README.md](README.md) 了解项目能力与结构。
2. 阅读 [docs/repo-layout.md](docs/repo-layout.md) 了解文件放置规则。
3. 阅读 [docs/git-workflow.md](docs/git-workflow.md) 了解分支与提交规范。

> ⚠️ **本项目模型权重仅限学术研究**（VeraRetouch 权重禁商用）。
> 提交前请确认你的改动不涉及重新分发受限权重。

---

## 环境准备

| 端 | 依赖 |
|---|---|
| Android | JDK 17、Android SDK 35、NDK 27.2、Gradle 8.14、llama.cpp 源码 |
| macOS | Xcode 26、macOS 15.2+ |
| 工具 | Python 3.10+（仅权重转换需要） |

详见 [docs/build-android.md](docs/build-android.md)、[docs/build-macos.md](docs/build-macos.md)。

---

## 提交流程

```bash
# 1. Fork 或直接克隆（有写权限时）
git clone git@github.com:<your-account>/lanchong-retouch.git
cd lanchong-retouch

# 2. 从最新 main 开分支
git switch main && git pull --ff-only
git switch -c fix/short-description

# 3. 改动、自测

# 4. 分块暂存，检查有无夹带
git add -p
git status
git diff --cached --stat

# 5. 按规范提交
git commit -m "fix(android): 修复设置页开关重启丢失"

# 6. 推送并发起 PR
git push -u origin fix/short-description
```

---

## 提交信息格式

```
<类型>(<范围>): <描述>
```

类型：`feat` `fix` `perf` `refactor` `docs` `test` `build` `ci` `chore` `style`
范围：`android` `macos` `tools` `docs` `deps` `ci`

完整说明见 [docs/git-workflow.md](docs/git-workflow.md)。

---

## 提交前自检

- [ ] 能本地构建通过（至少改动涉及的端）
- [ ] 无调试代码、`print`/`Log.d` 临时输出、注释掉的代码
- [ ] 无硬编码本地绝对路径（如 `/Users/xxx/...`）
- [ ] 无密钥、token、keystore
- [ ] 无模型权重或大文件（`git status` 确认）
- [ ] 新文件放对目录
- [ ] 文档与代码同步更新
- [ ] 面向用户的改动已更新 [CHANGELOG.md](CHANGELOG.md) 的 `[未发布]`

---

## PR 要求

- 标题与提交信息同格式
- 描述说明：改了什么、为什么、如何验证
- 单个 PR ≤ 400 行有效 diff，超出请拆分
- 合并方式：Squash merge（保持 `main` 线性）

---

## 代码风格

| 语言 | 工具 / 约定 |
|---|---|
| Kotlin | `kotlin.code.style=official`，4 空格缩进 |
| Swift | Xcode 默认格式化，4 空格缩进 |
| C/C++ | 4 空格缩进，`-O3` Release |
| Python | 4 空格，脚本内路径相对脚本目录 |
| Markdown | 一文件一主题，中文正文，英文标识符 |

缩进、换行、字符集由 [.editorconfig](.editorconfig) 统一。

---

## 报告问题

使用 Issue 模板（[.github/ISSUE_TEMPLATE](.github/ISSUE_TEMPLATE/)）：

- **Bug**：附设备型号、系统版本、复现步骤、诊断日志（设置 → 后台运行 → 诊断日志）
- **功能建议**：说明使用场景与预期行为

---

## 许可

提交代码即表示同意以 [Apache License 2.0](LICENSE) 授权你的贡献。
若改动涉及第三方代码，请在 PR 中注明来源与许可。
