#!/bin/bash
# FrameLite 合并后权重 -> GGUF Q8_0 + mmproj F16（app 槽位名）
# 前置：llama.cpp 源码（需含 Qwen3.5/qwen35 + mtmd 支持），已编译 llama-quantize；
#       同目录已有 01_merge_lora.py 产出的 merged/
# 用法：LLAMA_CPP=/path/to/llama.cpp ./02_convert_gguf.sh
set -e
cd "$(dirname "$0")"
LLAMA_CPP=${LLAMA_CPP:?请设置 LLAMA_CPP 为 llama.cpp 源码目录}
# 语言模型（bf16 -> 量化 Q8_0；Q4_K_M 坐标有偏差，效果优先 Q8）
python3 $LLAMA_CPP/convert_hf_to_gguf.py merged --outtype bf16 --outfile framelite-bf16.gguf
$LLAMA_CPP/build/bin/llama-quantize framelite-bf16.gguf framelite-llm.gguf Q8_0
# 视觉投影 mmproj（merger 精度敏感，必须 F16）
python3 $LLAMA_CPP/convert_hf_to_gguf.py merged --mmproj --outtype f16 --outfile framelite-mmproj.gguf
ls -lh framelite-llm.gguf framelite-mmproj.gguf
# 两文件打包 zip，app 设置 -> 智能构图 导入。
