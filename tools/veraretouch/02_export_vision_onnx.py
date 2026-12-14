#!/usr/bin/env python3
# FastViTHD 视觉塔手写 ONNX 图导出。
# 输入：同目录 model.safetensors；输出：fastvithd.onnx
# 依赖：numpy, onnx, safetensors
"""Hand-build FastViTHD (MobileCLIP-L image tower) ONNX graph.

Architecture read from official source text (mci.py fastvithd()):
  layers=[2,12,24,4,2], embed_dims=[96,192,384,768,1536], mlp_ratio=4
  token_mixers=[repmixer]*3+[attention]*2, RepCPE(7x7) before stages 3,4
  inference_mode=True is hardcoded -> weights are already reparameterized
  (reparam_conv / lkb_reparam keys, no rbr_* branches), BN only inside ConvFFN.
Forward used by VeraRetouch: patch_embed -> network -> conv_exp,
output image_embeddings [B,3072,H/64,W/64] reshaped to [B,HW/4096,3072]
(1024x1024 -> [B,256,3072]). head.proj (CLIP projection) is unused, dropped.
ConvFFN BN is folded into its depthwise conv. GELU is exact (erf).
Weights fp16 in safetensors -> fp32 initializers here.
"""
import json
import math
import os

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper
from safetensors import safe_open

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "model.safetensors")
PREFIX = "model.vision_tower.vision_tower.model."
LAYERS = [2, 12, 24, 4, 2]
DIMS = [96, 192, 384, 768, 1536]
MIXERS = ["repmixer"] * 3 + ["attention"] * 2


class Builder:
    def __init__(self, weights):
        self.w = weights
        self.used = set()
        self.nodes = []
        self.inits = []
        self.n = 0

    def tmp(self, tag):
        self.n += 1
        return f"{tag}_{self.n}"

    def init(self, name, arr):
        self.inits.append(numpy_helper.from_array(
            np.ascontiguousarray(arr, dtype=np.float32), name))
        return name

    def init_i64(self, name, arr):
        self.inits.append(numpy_helper.from_array(
            np.asarray(arr, dtype=np.int64), name))
        return name

    def W(self, key):
        self.used.add(key)
        return self.w[key]

    def node(self, op, inputs, tag, **attrs):
        out = self.tmp(tag)
        self.nodes.append(helper.make_node(op, inputs, [out], **attrs))
        return out

    def conv(self, x, wkey, bkey, tag, stride=1, pad=0, group=1):
        w = self.init(self.tmp(tag + "_w"), self.W(wkey))
        inputs = [x, w]
        if bkey:
            inputs.append(self.init(self.tmp(tag + "_b"), self.W(bkey)))
        return self.node("Conv", inputs, tag, strides=[stride, stride],
                         pads=[pad, pad, pad, pad], group=group)

    def gelu(self, x, tag):
        c = self.init(self.tmp(tag + "_c"), np.array(1 / math.sqrt(2), np.float32))
        half = self.init(self.tmp(tag + "_h"), np.array(0.5, np.float32))
        one = self.init(self.tmp(tag + "_o"), np.array(1.0, np.float32))
        t = self.node("Mul", [x, c], tag)
        t = self.node("Erf", [t], tag)
        t = self.node("Add", [t, one], tag)
        t = self.node("Mul", [x, t], tag)
        return self.node("Mul", [t, half], tag)

    def mobile_one(self, x, prefix, tag, stride, pad, group, use_se=False):
        x = self.conv(x, prefix + ".reparam_conv.weight",
                      prefix + ".reparam_conv.bias", tag, stride, pad, group)
        if use_se:
            s = self.node("GlobalAveragePool", [x], tag + "_sepool")
            s = self.conv(s, prefix + ".se.reduce.weight",
                          prefix + ".se.reduce.bias", tag + "_sered")
            s = self.node("Relu", [s], tag + "_serelu")
            s = self.conv(s, prefix + ".se.expand.weight",
                          prefix + ".se.expand.bias", tag + "_seexp")
            s = self.node("Sigmoid", [s], tag + "_sesig")
            x = self.node("Mul", [x, s], tag + "_semul")
        return self.gelu(x, tag + "_gelu")

    def convffn(self, x, prefix, dim, tag):
        # depthwise 7x7 conv (no bias) + BN folded in
        w = self.W(prefix + ".conv.conv.weight").copy()  # [dim,1,7,7]
        gamma = self.W(prefix + ".conv.bn.weight")
        beta = self.W(prefix + ".conv.bn.bias")
        mean = self.W(prefix + ".conv.bn.running_mean")
        var = self.W(prefix + ".conv.bn.running_var")
        self.used.add(prefix + ".conv.bn.num_batches_tracked")
        scale = gamma / np.sqrt(var + 1e-5)
        w = w * scale.reshape(-1, 1, 1, 1)
        b = beta - mean * scale
        wn = self.init(self.tmp(tag + "_dw_w"), w)
        bn = self.init(self.tmp(tag + "_dw_b"), b)
        x = self.node("Conv", [x, wn, bn], tag + "_dw",
                      strides=[1, 1], pads=[3, 3, 3, 3], group=dim)
        x = self.conv(x, prefix + ".fc1.weight", prefix + ".fc1.bias", tag + "_fc1")
        x = self.gelu(x, tag + "_gelu")
        x = self.conv(x, prefix + ".fc2.weight", prefix + ".fc2.bias", tag + "_fc2")
        return x

    def repmixer_block(self, x, prefix, dim, tag):
        x = self.conv(x, prefix + ".token_mixer.reparam_conv.weight",
                      prefix + ".token_mixer.reparam_conv.bias",
                      tag + "_mix", stride=1, pad=1, group=dim)
        f = self.convffn(x, prefix + ".convffn", dim, tag + "_ffn")
        ls = self.init(self.tmp(tag + "_ls"), self.W(prefix + ".layer_scale"))
        f = self.node("Mul", [f, ls], tag + "_lsmul")
        return self.node("Add", [x, f], tag + "_res")

    def attention_block(self, x, prefix, dim, tag):
        head_dim = 32
        heads = dim // head_dim
        # LayerNormChannel == LN over C: go NHWC
        h = self.node("Transpose", [x], tag + "_nhwc", perm=[0, 2, 3, 1])
        wn = self.init(self.tmp(tag + "_norm_w"), self.W(prefix + ".norm.weight"))
        bn = self.init(self.tmp(tag + "_norm_b"), self.W(prefix + ".norm.bias"))
        h = self.node("LayerNormalization", [h, wn, bn], tag + "_norm",
                      axis=-1, epsilon=1e-5)
        # qkv: [B,H,W,3C]
        w = self.init(self.tmp(tag + "_qkv_w"),
                      self.W(prefix + ".token_mixer.qkv.weight").T.copy())
        qkv = self.node("MatMul", [h, w], tag + "_qkv")
        shape = self.init_i64(self.tmp(tag + "_s1"), [0, 0, 0, 3, heads, head_dim])
        qkv = self.node("Reshape", [qkv, shape], tag + "_rs1")
        qkv = self.node("Transpose", [qkv], tag + "_tp1", perm=[3, 0, 4, 1, 2, 5])
        shape = self.init_i64(self.tmp(tag + "_s2"), [3, 0, heads, -1, head_dim])
        qkv = self.node("Reshape", [qkv, shape], tag + "_rs2")
        # split q/k/v along axis 0
        outs = [self.tmp(tag + "_q"), self.tmp(tag + "_k"), self.tmp(tag + "_v")]
        split_sizes = self.init_i64(self.tmp(tag + "_split"), [1, 1, 1])
        self.nodes.append(helper.make_node("Split", [qkv, split_sizes], outs,
                                           axis=0))
        axes0 = self.init_i64(self.tmp(tag + "_ax0"), [0])
        q, k, v = [self.node("Squeeze", [o, axes0], tag + "_sq") for o in outs]
        scale = self.init(self.tmp(tag + "_scale"),
                          np.array(head_dim ** -0.5, np.float32))
        q = self.node("Mul", [q, scale], tag + "_qscale")
        kt = self.node("Transpose", [k], tag + "_kt", perm=[0, 1, 3, 2])
        attn = self.node("MatMul", [q, kt], tag + "_attn")
        attn = self.node("Softmax", [attn], tag + "_softmax", axis=-1)
        o = self.node("MatMul", [attn, v], tag + "_av")  # [B,heads,N,hd]
        o = self.node("Transpose", [o], tag + "_tp2", perm=[0, 2, 1, 3])
        shape = self.init_i64(self.tmp(tag + "_s3"), [0, -1, dim])
        o = self.node("Reshape", [o, shape], tag + "_rs3")  # [B,N,C]
        w = self.init(self.tmp(tag + "_proj_w"),
                      self.W(prefix + ".token_mixer.proj.weight").T.copy())
        o = self.node("MatMul", [o, w], tag + "_proj")
        b = self.init(self.tmp(tag + "_proj_b"),
                      self.W(prefix + ".token_mixer.proj.bias"))
        o = self.node("Add", [o, b], tag + "_projb")
        # back to [B,H,W,C] using shape of h
        hs = self.node("Shape", [h], tag + "_shape")
        starts = self.init_i64(self.tmp(tag + "_st"), [0])
        ends = self.init_i64(self.tmp(tag + "_en"), [3])
        bhw = self.node("Slice", [hs, starts, ends], tag + "_bhw")
        cdim = self.init_i64(self.tmp(tag + "_cdim"), [dim])
        target = self.node("Concat", [bhw, cdim], tag + "_target", axis=0)
        o = self.node("Reshape", [o, target], tag + "_rs4")
        o = self.node("Transpose", [o], tag + "_nchw", perm=[0, 3, 1, 2])
        ls1 = self.init(self.tmp(tag + "_ls1"), self.W(prefix + ".layer_scale_1"))
        o = self.node("Mul", [o, ls1], tag + "_ls1mul")
        x = self.node("Add", [x, o], tag + "_res1")
        f = self.convffn(x, prefix + ".convffn", dim, tag + "_ffn")
        ls2 = self.init(self.tmp(tag + "_ls2"), self.W(prefix + ".layer_scale_2"))
        f = self.node("Mul", [f, ls2], tag + "_ls2mul")
        return self.node("Add", [x, f], tag + "_res2")

    def patch_embed_down(self, x, prefix, in_dim, tag):
        # ReparamLargeKernelConv k7 s2 groups=in_dim, GELU; then MobileOne 1x1
        x = self.conv(x, prefix + ".proj.0.lkb_reparam.weight",
                      prefix + ".proj.0.lkb_reparam.bias",
                      tag + "_lkb", stride=2, pad=3, group=in_dim)
        x = self.gelu(x, tag + "_gelu")
        x = self.mobile_one(x, prefix + ".proj.1", tag + "_mo",
                            stride=1, pad=0, group=1)
        return x

    def build(self):
        x = "input"
        # stem: 3->96 k3 s2, dw96 k3 s2, 1x1 96
        x = self.mobile_one(x, "patch_embed.0", "stem0", stride=2, pad=1, group=1)
        x = self.mobile_one(x, "patch_embed.1", "stem1", stride=2, pad=1, group=96)
        x = self.mobile_one(x, "patch_embed.2", "stem2", stride=1, pad=0, group=1)
        net_idx = 0
        for stage in range(5):
            dim = DIMS[stage]
            if stage >= 3:  # RepCPE before attention stages
                x = self.conv(x, f"network.{net_idx}.reparam_conv.weight",
                              f"network.{net_idx}.reparam_conv.bias",
                              f"cpe{stage}", stride=1, pad=3, group=dim)
                net_idx += 1
            for blk in range(LAYERS[stage]):
                prefix = f"network.{net_idx}.{blk}"
                tag = f"s{stage}b{blk}"
                if MIXERS[stage] == "repmixer":
                    x = self.repmixer_block(x, prefix, dim, tag)
                else:
                    x = self.attention_block(x, prefix, dim, tag)
            net_idx += 1
            if stage < 4:
                x = self.patch_embed_down(x, f"network.{net_idx}", dim,
                                          f"down{stage}")
                net_idx += 1
        # conv_exp: dw k3 1536->3072 groups=1536 + SE + GELU
        x = self.mobile_one(x, "conv_exp", "conv_exp", stride=1, pad=1,
                            group=1536, use_se=True)
        # [B,3072,H,W] -> [B,H*W,3072]
        x = self.node("Transpose", [x], "tokens_tp", perm=[0, 2, 3, 1])
        shape = self.init_i64("tokens_shape", [0, -1, 3072])
        self.nodes.append(helper.make_node("Reshape", [x, shape], ["output"]))
        return self


def main():
    weights = {}
    with safe_open(SRC, framework="numpy") as f:
        for k in f.keys():
            if k.startswith(PREFIX):
                weights[k[len(PREFIX):]] = f.get_tensor(k).astype(np.float32)
    print(f"vision tensors loaded: {len(weights)}")
    b = Builder(weights).build()
    unused = sorted(set(weights) - b.used)
    print("unused tensors:", unused)
    inp = helper.make_tensor_value_info(
        "input", TensorProto.FLOAT, ["batch", 3, "height", "width"])
    out = helper.make_tensor_value_info(
        "output", TensorProto.FLOAT, ["batch", "tokens", 3072])
    g = helper.make_graph(b.nodes, "fastvithd", [inp], [out], b.inits)
    m = helper.make_model(g, producer_name="vera-spike",
                          opset_imports=[helper.make_opsetid("", 17)])
    m.ir_version = 8
    onnx.checker.check_model(m)
    path = os.path.join(HERE, "fastvithd.onnx")
    onnx.save(m, path)
    print("saved", path, os.path.getsize(path))
    with open(os.path.join(HERE, "vision_export_info.json"), "w") as f:
        json.dump({"unused_tensors": unused, "nodes": len(b.nodes),
                   "file_size": os.path.getsize(path)}, f, indent=2)


if __name__ == "__main__":
    main()
