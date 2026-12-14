#!/usr/bin/env python3
# FastViTHD 独立 PyTorch 复刻，与 ONNX 图交叉验证。依赖：torch, numpy, safetensors
"""Independent PyTorch reimplementation of FastViTHD (from reading the
official mci.py text; official code is NOT imported/executed) used only to
cross-check the hand-built ONNX graph. Module/attribute names mirror the
checkpoint keys so load_state_dict(strict) validates the mapping.
"""
import json
import os
import time

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
from safetensors import safe_open

HERE = os.path.dirname(os.path.abspath(__file__))
LAYERS = [2, 12, 24, 4, 2]
DIMS = [96, 192, 384, 768, 1536]


class SE(nn.Module):
    def __init__(self, c):
        super().__init__()
        self.reduce = nn.Conv2d(c, int(c * 0.0625), 1)
        self.expand = nn.Conv2d(int(c * 0.0625), c, 1)

    def forward(self, x):
        s = F.adaptive_avg_pool2d(x, 1)
        s = torch.sigmoid(self.expand(F.relu(self.reduce(s))))
        return x * s


class MobileOne(nn.Module):
    def __init__(self, cin, cout, k, stride=1, pad=0, groups=1, use_se=False):
        super().__init__()
        self.reparam_conv = nn.Conv2d(cin, cout, k, stride, pad,
                                      groups=groups, bias=True)
        self.se = SE(cout) if use_se else nn.Identity()

    def forward(self, x):
        return F.gelu(self.se(self.reparam_conv(x)))


class ConvFFN(nn.Module):
    def __init__(self, dim):
        super().__init__()
        self.conv = nn.Sequential()
        self.conv.add_module("conv", nn.Conv2d(dim, dim, 7, padding=3,
                                               groups=dim, bias=False))
        self.conv.add_module("bn", nn.BatchNorm2d(dim))
        self.fc1 = nn.Conv2d(dim, dim * 4, 1)
        self.fc2 = nn.Conv2d(dim * 4, dim, 1)

    def forward(self, x):
        return self.fc2(F.gelu(self.fc1(self.conv(x))))


class RepMixer(nn.Module):
    def __init__(self, dim):
        super().__init__()
        self.reparam_conv = nn.Conv2d(dim, dim, 3, padding=1, groups=dim)

    def forward(self, x):
        return self.reparam_conv(x)


class RepMixerBlock(nn.Module):
    def __init__(self, dim):
        super().__init__()
        self.token_mixer = RepMixer(dim)
        self.convffn = ConvFFN(dim)
        self.layer_scale = nn.Parameter(torch.ones(dim, 1, 1) * 1e-5)

    def forward(self, x):
        x = self.token_mixer(x)
        return x + self.layer_scale * self.convffn(x)


class LayerNormChannel(nn.Module):
    def __init__(self, dim, eps=1e-5):
        super().__init__()
        self.weight = nn.Parameter(torch.ones(dim))
        self.bias = nn.Parameter(torch.zeros(dim))
        self.eps = eps

    def forward(self, x):
        u = x.mean(1, keepdim=True)
        s = (x - u).pow(2).mean(1, keepdim=True)
        x = (x - u) / torch.sqrt(s + self.eps)
        return self.weight[None, :, None, None] * x + self.bias[None, :, None, None]


class MHSA(nn.Module):
    def __init__(self, dim, head_dim=32):
        super().__init__()
        self.head_dim = head_dim
        self.num_heads = dim // head_dim
        self.scale = head_dim ** -0.5
        self.qkv = nn.Linear(dim, dim * 3, bias=False)
        self.proj = nn.Linear(dim, dim)

    def forward(self, x):
        B, C, H, W = x.shape
        N = H * W
        x = x.flatten(2).transpose(-2, -1)
        qkv = self.qkv(x).reshape(B, N, 3, self.num_heads, self.head_dim)
        qkv = qkv.permute(2, 0, 3, 1, 4)
        q, k, v = qkv.unbind(0)
        attn = ((q * self.scale) @ k.transpose(-2, -1)).softmax(dim=-1)
        x = (attn @ v).transpose(1, 2).reshape(B, N, C)
        x = self.proj(x)
        return x.transpose(-2, -1).reshape(B, C, H, W)


class AttentionBlock(nn.Module):
    def __init__(self, dim):
        super().__init__()
        self.norm = LayerNormChannel(dim)
        self.token_mixer = MHSA(dim)
        self.convffn = ConvFFN(dim)
        self.layer_scale_1 = nn.Parameter(torch.ones(dim, 1, 1) * 1e-5)
        self.layer_scale_2 = nn.Parameter(torch.ones(dim, 1, 1) * 1e-5)

    def forward(self, x):
        x = x + self.layer_scale_1 * self.token_mixer(self.norm(x))
        x = x + self.layer_scale_2 * self.convffn(x)
        return x


class PatchEmbedDown(nn.Module):
    def __init__(self, cin, cout):
        super().__init__()

        class LKB(nn.Module):
            def __init__(self):
                super().__init__()
                self.lkb_reparam = nn.Conv2d(cin, cout, 7, stride=2, padding=3,
                                             groups=cin, bias=True)

            def forward(self, x):
                return F.gelu(self.lkb_reparam(x))

        self.proj = nn.Sequential(LKB(), MobileOne(cout, cout, 1))

    def forward(self, x):
        return self.proj(x)


class RepCPE(nn.Module):
    def __init__(self, dim):
        super().__init__()
        self.reparam_conv = nn.Conv2d(dim, dim, 7, padding=3, groups=dim)

    def forward(self, x):
        return self.reparam_conv(x)


class FastViTHDRef(nn.Module):
    def __init__(self):
        super().__init__()
        self.patch_embed = nn.Sequential(
            MobileOne(3, 96, 3, stride=2, pad=1),
            MobileOne(96, 96, 3, stride=2, pad=1, groups=96),
            MobileOne(96, 96, 1),
        )
        network = []
        for stage in range(5):
            dim = DIMS[stage]
            if stage >= 3:
                network.append(RepCPE(dim))
            if stage < 3:
                blocks = [RepMixerBlock(dim) for _ in range(LAYERS[stage])]
            else:
                blocks = [AttentionBlock(dim) for _ in range(LAYERS[stage])]
            network.append(nn.Sequential(*blocks))
            if stage < 4:
                network.append(PatchEmbedDown(dim, DIMS[stage + 1]))
        self.network = nn.ModuleList(network)
        self.conv_exp = MobileOne(1536, 3072, 3, pad=1, groups=1536, use_se=True)

    def forward(self, x):
        x = self.patch_embed(x)
        for block in self.network:
            x = block(x)
        x = self.conv_exp(x)  # [B,3072,h,w]
        return x.flatten(2).transpose(1, 2)  # [B,h*w,3072]


def main():
    torch.set_num_threads(4)
    model = FastViTHDRef().eval()
    prefix = "model.vision_tower.vision_tower.model."
    sd = {}
    with safe_open(os.path.join(HERE, "model.safetensors"),
                   framework="numpy") as f:
        for k in f.keys():
            if k.startswith(prefix):
                sd[k[len(prefix):]] = torch.from_numpy(
                    f.get_tensor(k).astype(np.float32))
    missing, unexpected = model.load_state_dict(sd, strict=False)
    print("missing:", missing)
    print("unexpected:", unexpected)

    import onnxruntime as ort
    sess = ort.InferenceSession(os.path.join(HERE, "fastvithd.onnx"),
                                providers=["CPUExecutionProvider"])
    rng = np.random.default_rng(7)
    results = {"missing": missing, "unexpected": unexpected}
    for size in (128, 256):
        x = rng.random((1, 3, size, size), dtype=np.float32)
        t0 = time.time()
        with torch.no_grad():
            ref = model(torch.from_numpy(x)).numpy()
        t_torch = time.time() - t0
        t0 = time.time()
        out = sess.run(None, {"input": x})[0]
        t_onnx = time.time() - t0
        diff = np.abs(out - ref)
        cos = float((out.ravel() @ ref.ravel()) /
                    (np.linalg.norm(out) * np.linalg.norm(ref)))
        r = {"input": size, "out_shape": list(out.shape),
             "max_abs_diff": float(diff.max()),
             "mean_abs_diff": float(diff.mean()), "cosine": cos,
             "out_mean": float(out.mean()), "out_std": float(out.std()),
             "torch_s": round(t_torch, 2), "onnx_s": round(t_onnx, 2)}
        results[f"size_{size}"] = r
        print(r)
    with open(os.path.join(HERE, "vision_verify_results.json"), "w") as f:
        json.dump(results, f, indent=2)


if __name__ == "__main__":
    main()
