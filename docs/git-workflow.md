# Git 工作流与提交规范

本文定义本仓库的分支模型、提交信息格式、代码评审与合并规则。
目标：历史清晰、可回溯、可自动化（生成 CHANGELOG、推导版本号）。

---

## 1. 分支模型

采用 **简化 GitHub Flow**：`main` 常绿，所有改动经短生命周期分支 + PR 合入。

```
main ────●────────●────────●────────●──→  永远可构建、可发布
          \      /  \      /  \      /
           ●────●    ●────●    ●────●       功能分支（1~3 天寿命）
```

| 分支 | 用途 | 生命周期 | 保护 |
|---|---|---|---|
| `main` | 稳定主线，随时可发布 | 永久 | ✅ 受保护，禁止直推 |
| `feat/*` | 新功能 | 合入即删 | ❌ |
| `fix/*` | 缺陷修复 | 合入即删 | ❌ |
| `docs/*` | 纯文档改动 | 合入即删 | ❌ |
| `chore/*` | 构建、依赖、工具链 | 合入即删 | ❌ |
| `refactor/*` | 不改变行为的重构 | 合入即删 | ❌ |
| `release/*` | 发布准备（仅需长周期稳定期时使用） | 发布后删除 | ❌ |

### 分支命名

```
<类型>/<简短英文描述>[-<issue 编号>]
```

示例：
- `feat/framelite-toggle`
- `fix/hyperos-fgs-freeze-42`
- `docs/model-license-notice`

规则：全小写、连字符分词、不超过 40 字符、不含中文。

### 禁止事项

- ❌ 直接向 `main` push（包括管理员）
- ❌ 在 `main` 上 force push
- ❌ 长期存在的 `develop` 分支（本项目不需要）
- ❌ 分支寿命超过 2 周（应拆分或及时合入）

---

## 2. 提交信息规范（Conventional Commits）

### 格式

```
<类型>(<范围>): <简短描述>

[可选正文：说明动机、方案、影响]

[可选脚注：BREAKING CHANGE / Closes #123]
```

### 类型（必填，小写）

| 类型 | 含义 | 触发版本号 |
|---|---|---|
| `feat` | 新功能 | minor |
| `fix` | 缺陷修复 | patch |
| `perf` | 性能优化 | patch |
| `refactor` | 重构（不改行为） | 无 |
| `docs` | 文档 | 无 |
| `test` | 测试 | 无 |
| `build` | 构建系统、依赖 | 无 |
| `ci` | CI 配置 | 无 |
| `chore` | 杂项（版本号、忽略规则） | 无 |
| `style` | 格式（不影响逻辑） | 无 |
| `revert` | 回滚 | 视情况 |

### 范围（可选，建议填）

用应用或模块名：`android`、`macos`、`tools`、`docs`、`deps`、`ci`。

### 描述

- 用中文或英文均可，**全仓库保持一致**（建议中文，与文档统一）。
- 祈使句，不以句号结尾，不超过 72 字符。
- 说明「做了什么」，不写「修改了文件」。

### 示例

```
feat(android): 智能构图开关支持持久化

设置页的构图开关此前仅存在于内存，重启后丢失。
改为写入 Stores 的 SharedPreferences，并补充默认值迁移。

Closes #37
```

```
fix(macos): 修复 int8 权重加载时张量形状不匹配

BREAKING CHANGE: 权重目录需重新按 docs/model-policy.md 转换。
```

### 反面示例

```
❌ update code
❌ 修复bug
❌ 修改了 App.kt 和 SettingsScreen.kt
❌ WIP
```

---

## 3. 提交粒度

- **一个提交一件事**：能独立编译、独立回滚。
- **不要把格式化与逻辑改动混在一起**（会淹没 diff）。
- **不要提交半成品**：确需保存进度时用 `git stash` 或 WIP 分支，不合入 `main`。
- **禁止提交大文件**：提交前用 `git status` 检查，命中 `.gitignore` 之外的大文件
  应加入忽略或改用 Releases 分发。

---

## 4. 代码评审（Pull Request）

### 何时需要 PR

所有改动都通过 PR 合入 `main`，包括文档。个人项目可自我合并，但**仍要开 PR**，
以便留下改动说明与检查记录。

### PR 要求

1. **标题**：与提交信息同格式，如 `feat(android): 支持自定义提示词持久化`。
2. **描述**：说明改了什么、为什么改、如何验证。使用 PR 模板。
3. **范围**：单个 PR 尽量 ≤ 400 行有效 diff；超出请拆分。
4. **自检**：作者先自查 diff，删除调试代码、注释掉的代码、临时日志。
5. **可构建**：PR 合并前必须能在本地构建通过（CI 恢复后由 CI 强制）。
6. **不夹带**：不混入无关格式化、无关文件重命名。

### 合并方式

| 场景 | 方式 | 理由 |
|---|---|---|
| 单提交功能分支 | **Squash merge** | 保持 `main` 线性，一条提交对应一个功能 |
| 多提交且每个都有意义 | **Rebase merge** | 保留原子提交，仍保持线性 |
| 禁止 | Merge commit | 避免菱形历史 |

合并后**删除分支**。

### 评审清单

- [ ] 改动范围与 PR 描述一致，无夹带
- [ ] 无调试代码、无硬编码路径、无注释掉的代码
- [ ] 无密钥、无本地绝对路径、无模型权重
- [ ] 新文件已放到正确目录（见 [repo-layout.md](repo-layout.md)）
- [ ] 文档随代码同步更新
- [ ] CHANGELOG 的 `Unreleased` 段落已更新（功能/修复类改动）

---

## 5. main 分支保护规则

在 GitHub 仓库设置中启用：

- ✅ Require a pull request before merging
- ✅ Require status checks to pass（CI 恢复后勾选构建与检查任务）
- ✅ Require linear history
- ✅ Do not allow bypassing the above settings
- ❌ 不要求审批人数（个人项目，自我合并）

---

## 6. 日常命令速查

```bash
# 从最新 main 开分支
git switch main && git pull --ff-only
git switch -c feat/xxx

# 提交
git add -p                      # 分块暂存，避免夹带
git commit

# 与 main 同步（保持线性）
git fetch origin
git rebase origin/main

# 推送
git push -u origin feat/xxx

# 合并后清理
git switch main && git pull --ff-only
git branch -d feat/xxx
```

### 常用检查

```bash
git status                      # 确认没有意外文件
git diff --stat                 # 确认改动范围
git log --oneline -10           # 确认提交信息规范
git check-ignore -v <file>      # 排查文件为何被忽略
```
