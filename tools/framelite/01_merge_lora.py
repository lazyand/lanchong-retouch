#!/usr/bin/env python3
# FrameLite LoRA(r64/alpha128)+vision merger 合并进 Qwen3.5-0.8B 底座。
# 输入：base/（HF Qwen/Qwen3.5-0.8B）+ framelite.safetensors（HF zlab-sjtu/FrameLite，224MB）
# 输出：merged/（bf16 safetensors+配置），再跑 02_convert_gguf.sh
# 依赖：torch, safetensors
"""Merge FrameLite LoRA (r64 alpha128, scaling=2) + vision merger into Qwen3.5-0.8B base.
Writes merged/ dir with safetensors (bf16) + copied configs, for llama.cpp convert_hf_to_gguf.py.
Streaming per-tensor to keep RAM low."""
import json, os, shutil
import torch
from safetensors import safe_open
from safetensors.torch import save_file

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = os.path.join(HERE, "base", "model.safetensors-00001-of-00001.safetensors")
ADAPTER = os.path.join(HERE, "framelite.safetensors")
OUT = os.path.join(HERE, "merged")
SCALING = 128 / 64

os.makedirs(OUT, exist_ok=True)

# index adapter: target weight name -> (A key, B key) ; merger direct replace
lora = {}
merger = {}
with safe_open(ADAPTER, framework="pt") as f:
    for k in f.keys():
        if ".lora_A." in k:
            target = k.split(".lora_A.")[0].replace("base_model.model.", "", 1) + ".weight"
            lora.setdefault(target, {})["A"] = k
        elif ".lora_B." in k:
            target = k.split(".lora_B.")[0].replace("base_model.model.", "", 1) + ".weight"
            lora.setdefault(target, {})["B"] = k
        elif "visual.merger" in k:
            merger[k.replace("base_model.model.", "", 1)] = k
print(f"lora targets={len(lora)} merger={len(merger)}")

out_tensors = {}
with safe_open(BASE, framework="pt") as bf, safe_open(ADAPTER, framework="pt") as af:
    base_keys = list(bf.keys())
    print("base tensors", len(base_keys), "sample", base_keys[:3])
    for k in base_keys:
        t = bf.get_tensor(k)
        if k in merger:
            t = af.get_tensor(merger[k]).to(t.dtype)
            print("merger replaced", k)
        elif k in lora:
            a = af.get_tensor(lora[k]["A"]).float()
            b = af.get_tensor(lora[k]["B"]).float()
            delta = (b @ a) * SCALING
            assert delta.shape == t.shape, (k, delta.shape, t.shape)
            t = (t.float() + delta).to(t.dtype)
        out_tensors[k] = t.contiguous()
    missing = set(lora) - set(base_keys)
    print("lora targets not in base:", missing)
    missing_m = set(merger) - set(base_keys)
    print("merger not in base:", missing_m)

save_file(out_tensors, os.path.join(OUT, "model.safetensors"), metadata={"format": "pt"})
for fn in os.listdir(os.path.join(HERE, "base")):
    if fn.endswith((".json", ".txt", ".jinja")) and "index" not in fn:
        shutil.copy(os.path.join(HERE, "base", fn), os.path.join(OUT, fn))
print("done", os.path.getsize(os.path.join(OUT, "model.safetensors")))
