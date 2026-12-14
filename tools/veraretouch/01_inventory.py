#!/usr/bin/env python3
# VeraRetouch 权重清点：只读 safetensors 头，列各模块张量。
# 输入：同目录 model.safetensors（HF Gyh68/VeraRetouch，2.29GB）
# 依赖：Python 3.10+ 标准库
"""Inventory model.safetensors header (no tensor data loaded)."""
import collections
import json
import os
import struct

HERE = os.path.dirname(os.path.abspath(__file__))
p = os.path.join(HERE, "model.safetensors")
size = os.path.getsize(p)
with open(p, "rb") as f:
    n = struct.unpack("<Q", f.read(8))[0]
    hdr = json.loads(f.read(n))
base = 8 + n
expected = max(base + v["data_offsets"][1] for k, v in hdr.items()
               if k != "__metadata__")


def cnt(v):
    c = 1
    for d in v["shape"]:
        c *= d
    return c


def module_of(k):
    if k.startswith("model.vision_tower"):
        return "vision_tower (FastViTHD)"
    if k.startswith("model.mm_projector"):
        return "mm_projector"
    if k.startswith("model.embed_tokens"):
        return "llm.embed_tokens (tied lm_head)"
    if k.startswith("model.layers"):
        return "llm.layers x24"
    if k.startswith("model.norm"):
        return "llm.final_norm"
    if k.startswith("retouch_head"):
        return "retouch_head"
    if k.startswith("retouch_decoder"):
        return "retouch_decoder"
    return "other:" + k


mods = collections.defaultdict(lambda: {"tensors": 0, "params": 0, "bytes": 0,
                                        "dtypes": collections.Counter()})
for k, v in hdr.items():
    if k == "__metadata__":
        continue
    m = mods[module_of(k)]
    m["tensors"] += 1
    m["params"] += cnt(v)
    m["bytes"] += v["data_offsets"][1] - v["data_offsets"][0]
    m["dtypes"][v["dtype"]] += cnt(v)

out = {"file_size": size, "expected_size_from_header": expected,
       "complete": size == expected,
       "total_tensors": sum(m["tensors"] for m in mods.values()),
       "total_params": sum(m["params"] for m in mods.values()),
       "modules": {k: {"tensors": v["tensors"], "params": v["params"],
                       "bytes": v["bytes"], "dtypes": dict(v["dtypes"])}
                   for k, v in sorted(mods.items())}}
print(json.dumps(out, indent=2))
with open(os.path.join(HERE, "inventory.json"), "w") as f:
    json.dump(out, f, indent=2)
