#!/usr/bin/env python3
# OPUS-MT en-zh 导出 ONNX 并 int8 动态量化（app 翻译包的制作方法）
# 输入：HF Helsinki-NLP/opus-mt-en-zh（CC-BY-4.0，Marian NMT）
# 输出：encoder_model.int8.onnx / decoder_model_merged.int8.onnx
#       + source.spm / target.spm / vocab.json（自官方仓库下载）
# 依赖：optimum[onnxruntime], onnxruntime, transformers, sentencepiece
# 注：现成 int8 包亦可直接用（如 HF parseh/opus-mt-en-zh），本脚本为可复现路径。
import subprocess, sys
subprocess.check_call([sys.executable, "-m", "optimum.commands.optimum_cli",
    "export", "onnx", "--model", "Helsinki-NLP/opus-mt-en-zh",
    "--task", "text2text-generation-with-past", "opus-onnx"])
from onnxruntime.quantization import quantize_dynamic, QuantType
for name in ["encoder_model", "decoder_model_merged"]:
    quantize_dynamic(f"opus-onnx/{name}.onnx", f"{name}.int8.onnx",
                     weight_type=QuantType.QUInt8, per_channel=True)
print("done: encoder_model.int8.onnx / decoder_model_merged.int8.onnx")
print("另从官方仓库取 source.spm / target.spm / vocab.json，五文件打包 zip，")
print("app 设置 -> 翻译模型 导入。")
