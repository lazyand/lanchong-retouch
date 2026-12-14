# 权重转换脚本

把官方权重转成 app 导入的三个 zip 包。脚本均在各自目录内运行，
输入文件放脚本同目录，路径可用环境变量/参数覆盖，无本地绝对路径。

> 本目录从 `apps/android/tools/` 提升到仓库根目录，作为**跨端共享**资产：
> Android 端用这些脚本产出导入包，macOS 端与未来平台也复用同一套转换逻辑。
> 生成的权重包放仓库根目录 `models/`（已忽略），产物与许可策略见
> [docs/model-policy.md](../docs/model-policy.md)。

## veraretouch/（调色，约 770MB zip）

输入：HF `Gyh68/VeraRetouch` 的 `model.safetensors`（2.29GB）+
`config.json` / `vocab.json` / `merges.txt` / `added_tokens.json`。
依赖：Python 3.10+，`numpy onnx safetensors gguf`，`pip install MNN==3.6.2`。

```bash
python3 01_inventory.py          # 可选：清点权重
python3 02_export_vision_onnx.py # -> fastvithd.onnx
python3 03_export_small_onnx.py  # -> mm_projector/retouch_head/retouch_decoder.onnx
python3 04_convert_llm_gguf.py   # -> veraretouch-qwen2-q8_0.gguf（tied 版改名 -tied）
./05_onnx_to_mnn.sh              # -> *-fp16.mnn 四件套
```

五文件（4×MNN fp16 + GGUF）打包 zip，app 设置 → 模型管理导入。
verify_*.py / e2e_prepare.py 为数值交叉验证与冒烟，非必需。

## framelite/（构图，约 991MB zip）

输入：`base/` = HF `Qwen/Qwen3.5-0.8B`，`framelite.safetensors` =
HF `zlab-sjtu/FrameLite`（224MB）。依赖：`torch safetensors`，
llama.cpp（含 qwen35+mtmd，已编译 llama-quantize）。

```bash
python3 01_merge_lora.py                       # -> merged/
LLAMA_CPP=/path/to/llama.cpp ./02_convert_gguf.sh  # -> framelite-llm.gguf + framelite-mmproj.gguf
```

两文件打包 zip，app 设置 → 智能构图导入。mmproj 必须 F16
（merger 精度敏感）；LLM 用 Q8_0（Q4 坐标有偏差）。

## opus-mt/（翻译，约 112MB zip）

输入：HF `Helsinki-NLP/opus-mt-en-zh`。依赖：
`optimum[onnxruntime] onnxruntime transformers sentencepiece`。
也可直接用现成 int8 包（如 HF `parseh/opus-mt-en-zh`）。

```bash
python3 01_export_quantize.py    # -> encoder/decoder int8 ONNX
python3 verify_translation.py .  # 可选：质量/速度验证
```

加官方仓库的 `source.spm` / `target.spm` / `vocab.json` 共五文件
打包 zip，app 设置 → 翻译模型导入。
