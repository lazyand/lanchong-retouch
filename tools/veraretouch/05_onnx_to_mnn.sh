#!/bin/bash
# VeraRetouch 四件套 ONNX -> MNN fp16（app 实际加载的文件名）
# 前置：pip install MNN==3.6.2（自带 mnnconvert）；同目录已有 02/03 步产出的 .onnx
set -e
cd "$(dirname "$0")"
for m in fastvithd mm_projector retouch_head retouch_decoder; do
  mnnconvert -f ONNX --modelFile $m.onnx --MNNModel $m-fp16.mnn --fp16
done
ls -lh *-fp16.mnn
# 预期：fastvithd-fp16.mnn 235MB / mm_projector-fp16.mnn 6.8MB /
#       retouch_head-fp16.mnn 18MB / retouch_decoder-fp16.mnn 5.0MB
# 与 04 步的 veraretouch-qwen2-q8_0-tied.gguf 一起打包为调色权重 zip，
# 在 app 设置 -> 模型管理导入。
