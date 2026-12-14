# 模型权重管理策略

模型权重是本项目体积的主体（合计约 1.8 GB），也是许可风险最集中的部分。
本文规定权重的获取、存放、转换、分发与许可核查方式。

---

## 1. 核心原则

1. **权重永不进 Git**：体积超 GitHub 限制，且会拖慢克隆、放大历史。
2. **代码与权重许可分离**：仓库 Apache-2.0 不代表权重可商用。
3. **可复现**：任何权重都能由公开来源 + `tools/` 脚本重新生成。
4. **不分发受限权重**：VeraRetouch 权重仅限学术研究，不得随产物分发。

---

## 2. 权重清单

| 名称 | 用途 | 端 | 体积 | 来源 | 许可 |
|---|---|---|---|---|---|
| `lanchong-framelite-q8.zip` | 智能构图 | Android | ~991 MB | HF `zlab-sjtu/FrameLite` + `Qwen/Qwen3.5-0.8B` | Apache-2.0（底座遵循 Qwen 条款） |
| `lanchong-weights-q8.zip` | 调色 | Android | ~770 MB | HF `Gyh68/VeraRetouch` | **仅学术研究，禁商用** |
| `lanchong-translate-opus.zip` | 翻译 | Android | ~112 MB | HF `Helsinki-NLP/opus-mt-en-zh` | CC-BY-4.0 |
| `model/` 目录 | 调色 | macOS | ~2.3 GB（fp16）/ ~1.1 GB（int8） | HF `Gyh68/ml-VeraRetouch` | **仅学术研究，禁商用** |

---

## 3. 本地存放约定

```
lanchong-retouch/
├── models/                                  # 全部权重包（.gitignore）
│   ├── lanchong-framelite-q8.zip
│   ├── lanchong-weights-q8.zip
│   └── lanchong-translate-opus.zip
└── apps/
    ├── android/                             # 无权重目录，app 内导入 zip
    └── macos/
        └── VeraRetouchCore/
            └── model/                       # macOS 权重（.gitignore）
```

规则：
- Android 权重统一放根目录 `models/`，通过 app「设置 → 模型管理」导入。
- macOS 权重必须放 `apps/macos/VeraRetouchCore/model/`，与 `VeraRetouchCore.swift` 同级。
- 中间产物（ONNX、GGUF、safetensors）放 `tools/<模型名>/` 下的临时目录，
  已被 `.gitignore` 覆盖（`*.onnx`、`*.gguf`、`*.safetensors`）。

---

## 4. 获取与转换

### 4.1 直接下载（推荐给使用者）

见各端构建文档与 [tools/README.md](../tools/README.md)。

### 4.2 从原始权重转换（推荐给维护者）

```bash
# 调色：PyTorch safetensors → MNN fp16 + GGUF Q8
cd tools/veraretouch
python3 01_inventory.py
python3 02_export_vision_onnx.py
python3 03_export_small_onnx.py
python3 04_convert_llm_gguf.py
./05_onnx_to_mnn.sh

# 构图：LoRA 合并 + GGUF 量化
cd ../framelite
python3 01_merge_lora.py
LLAMA_CPP=/path/to/llama.cpp ./02_convert_gguf.sh

# 翻译：导出 int8 ONNX
cd ../opus-mt
python3 01_export_quantize.py
```

转换脚本的输入文件放脚本同目录，路径可用环境变量覆盖，**不含本地绝对路径**。
这是硬性要求：任何脚本都不得写入机器相关的绝对路径。

### 4.3 校验

权重包发布前记录校验和，写入 `models/CHECKSUMS.txt`（该文件可入库，
因为它是文本且体积小——但当前选择不入库，改为随 Release 附带）。

```bash
shasum -a 256 models/*.zip
```

---

## 5. 许可核查（发布前必做）

### 5.1 VeraRetouch（高风险）

- 代码 Apache-2.0，但**权重仅限学术研究，禁止商业用途**。
- 因此：**不得公开发布包含该权重的 APK/DMG**，也不得在 Release 中提供权重下载。
- 发布 Android 应用时，用户需自行在本地导入权重。
- 商用前必须：取得权利方书面授权，或更换为可商用模型。

### 5.2 FrameLite / Qwen 底座

- FrameLite 为 Apache-2.0。
- 底座 Qwen3.5-0.8B 遵循 Qwen 官方模型许可，分发量化版本前需核对条款
  （部分 Qwen 版本对商用有额外要求）。

### 5.3 OPUS-MT

- CC-BY-4.0：可分发，但**必须署名**原作者（Helsinki-NLP）。
- 分发时在 NOTICE 或 Release 说明中保留署名。

### 5.4 核查记录

每次发布前在 PR 描述中记录：

```
许可核查（YYYY-MM-DD）
- VeraRetouch：权重未随产物分发 ✅ / 已获授权（附件）
- FrameLite：Apache-2.0，已署名 ✅
- Qwen3.5-0.8B：条款已核对 ✅
- OPUS-MT：CC-BY-4.0，已署名 ✅
```

---

## 6. 为什么不用 Git LFS

| 方案 | 结论 | 理由 |
|---|---|---|
| Git LFS | ❌ 不采用 | GitHub 免费额度 1 GB 存储 / 1 GB 月流量；本项目权重 1.8 GB，需付费；克隆需额外拉取，协作成本高 |
| Releases 附件 | ✅ 可选 | 适合分发**可公开**的权重（FrameLite、OPUS-MT） |
| 本地 + 文档 | ✅ 默认 | 仓库保持轻量，权重由使用者自行获取 |
| 私有对象存储 | 备选 | 若未来需要内部分发受限权重，用私有 OSS/S3 + 访问控制 |

---

## 7. 事故处理

若误将权重提交进 Git：

```bash
# 1. 立即停止推送，评估是否已推送
git log --oneline --all -- '*.gguf' '*.mnn' '*.onnx'

# 2. 未推送：从历史中移除
git reset --soft HEAD~1   # 或交互式 rebase 删除该提交

# 3. 已推送：必须重写历史并强推（需协调所有协作者）
git filter-repo --path models/ --invert-paths
git push --force-with-lease origin main

# 4. 通知协作者重新克隆
```

预防：`.gitignore` 已覆盖所有模型扩展名；提交前用
`git status` 与 `git diff --cached --stat` 核对。
