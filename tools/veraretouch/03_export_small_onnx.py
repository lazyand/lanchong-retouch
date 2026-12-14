#!/usr/bin/env python3
# mm_projector / retouch_head / retouch_decoder 手写 ONNX 导出并数值自检。
# 输入：同目录 model.safetensors；输出：mm_projector.onnx / retouch_head.onnx / retouch_decoder.onnx
# 依赖：numpy, onnx, safetensors
"""Export mm_projector / retouch_head / retouch_decoder to ONNX by hand-building
the graph (no torch needed), then verify against a numpy reference that
implements the same math read from the official source:

- projector: Linear(3072->896)+GELU(exact)+Linear(896->896)   (llava mlp2x_gelu)
- head: Linear(2688->1344)+LN+GELU+Linear(1344->1344)+LN+GELU+Linear(1344->2688)
- decoder (ConditionalMLPDecoder, latent_dim=896, hidden=[128,256,512],
  cond_method='add', final_act='sigmoid'):
    per layer: x = LN(ReLU(Linear(x))) + z_proj(ReLU(z))   (z: [B,2688])
    out = sigmoid(Linear(x));  image in [-1,1] NCHW -> [0,1] NCHW
Weights are read via safetensors mmap, one module at a time.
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
OPSET = 17


def load(prefix):
    out = {}
    with safe_open(SRC, framework="numpy") as f:
        for k in f.keys():
            if k.startswith(prefix):
                out[k[len(prefix):]] = f.get_tensor(k).astype(np.float32)
    return out


class Graph:
    def __init__(self, name):
        self.name = name
        self.nodes = []
        self.inits = []
        self.n = 0

    def tmp(self, tag):
        self.n += 1
        return f"{tag}_{self.n}"

    def init(self, name, arr):
        self.inits.append(numpy_helper.from_array(np.ascontiguousarray(arr), name))
        return name

    def node(self, op, inputs, tag, **attrs):
        out = self.tmp(tag)
        self.nodes.append(helper.make_node(op, inputs, [out], **attrs))
        return out

    def linear(self, x, w, b, tag):
        # y = x @ W^T + b ; W stored [out,in]
        wt = self.init(self.tmp(tag + "_wt"), w.T.copy())
        y = self.node("MatMul", [x, wt], tag)
        if b is not None:
            bn = self.init(self.tmp(tag + "_b"), b)
            y = self.node("Add", [y, bn], tag)
        return y

    def gelu_exact(self, x, tag):
        # 0.5*x*(1+erf(x/sqrt(2)))
        c = self.init(self.tmp(tag + "_c"), np.array(1.0 / math.sqrt(2.0), np.float32))
        half = self.init(self.tmp(tag + "_h"), np.array(0.5, np.float32))
        one = self.init(self.tmp(tag + "_o"), np.array(1.0, np.float32))
        t = self.node("Mul", [x, c], tag)
        t = self.node("Erf", [t], tag)
        t = self.node("Add", [t, one], tag)
        t = self.node("Mul", [x, t], tag)
        return self.node("Mul", [t, half], tag)

    def layernorm(self, x, w, b, tag, eps=1e-5):
        wn = self.init(self.tmp(tag + "_w"), w)
        bn = self.init(self.tmp(tag + "_b"), b)
        return self.node("LayerNormalization", [x, wn, bn], tag, axis=-1, epsilon=eps)

    def save(self, path, inputs, outputs):
        g = helper.make_graph(self.nodes, self.name, inputs, outputs, self.inits)
        m = helper.make_model(g, producer_name="vera-spike",
                              opset_imports=[helper.make_opsetid("", OPSET)])
        m.ir_version = 8
        onnx.checker.check_model(m)
        onnx.save(m, path)
        return path


def vi(name, shape):
    return helper.make_tensor_value_info(name, TensorProto.FLOAT, shape)


# ---------- numpy references ----------
def gelu_np(x):
    from math import erf
    return 0.5 * x * (1.0 + np.vectorize(erf)(x / math.sqrt(2.0)))


def ln_np(x, w, b, eps=1e-5):
    mu = x.mean(-1, keepdims=True)
    var = x.var(-1, keepdims=True)
    return (x - mu) / np.sqrt(var + eps) * w + b


def ref_projector(w, x):
    h = gelu_np(x @ w["0.weight"].T + w["0.bias"])
    return h @ w["2.weight"].T + w["2.bias"]


def ref_head(w, x):
    h = gelu_np(ln_np(x @ w["0.weight"].T + w["0.bias"], w["1.weight"], w["1.bias"]))
    h = gelu_np(ln_np(h @ w["3.weight"].T + w["3.bias"], w["4.weight"], w["4.bias"]))
    return h @ w["6.weight"].T + w["6.bias"]


def ref_decoder(w, img, z):
    # img [B,3,H,W] in [-1,1], z [B,2688]
    x = img.transpose(0, 2, 3, 1)  # [B,H,W,3]
    zr = np.maximum(z, 0)
    for i in range(3):
        x = np.maximum(x @ w[f"layers.{i}.weight"].T + w[f"layers.{i}.bias"], 0)
        x = ln_np(x, w[f"layer_norms.{i}.weight"], w[f"layer_norms.{i}.bias"])
        cond = zr @ w[f"z_projs.{i}.weight"].T + w[f"z_projs.{i}.bias"]
        x = x + cond[:, None, None, :]
    x = x @ w["out_layer.weight"].T + w["out_layer.bias"]
    x = 1.0 / (1.0 + np.exp(-x))
    return x.transpose(0, 3, 1, 2)


# ---------- exports ----------
def export_projector():
    w = load("model.mm_projector.")
    g = Graph("mm_projector")
    h = g.linear("input", w["0.weight"], w["0.bias"], "fc1")
    h = g.gelu_exact(h, "gelu")
    y = g.linear(h, w["2.weight"], w["2.bias"], "fc2")
    g.nodes[-1].output[0] = "output"
    path = os.path.join(HERE, "mm_projector.onnx")
    g.save(path, [vi("input", ["batch", "seq", 3072])],
           [vi("output", ["batch", "seq", 896])])
    return path, w


def export_head():
    w = load("retouch_head.")
    g = Graph("retouch_head")
    h = g.linear("input", w["0.weight"], w["0.bias"], "fc1")
    h = g.layernorm(h, w["1.weight"], w["1.bias"], "ln1")
    h = g.gelu_exact(h, "gelu1")
    h = g.linear(h, w["3.weight"], w["3.bias"], "fc2")
    h = g.layernorm(h, w["4.weight"], w["4.bias"], "ln2")
    h = g.gelu_exact(h, "gelu2")
    y = g.linear(h, w["6.weight"], w["6.bias"], "fc3")
    g.nodes[-1].output[0] = "output"
    path = os.path.join(HERE, "retouch_head.onnx")
    g.save(path, [vi("input", ["batch", 2688])], [vi("output", ["batch", 2688])])
    return path, w


def export_decoder():
    w = load("retouch_decoder.")
    g = Graph("retouch_decoder")
    # [B,3,H,W] -> [B,H,W,3]
    x = g.node("Transpose", ["image"], "nhwc", perm=[0, 2, 3, 1])
    zero = g.init("relu_zero", np.array(0.0, np.float32))
    zr = g.node("Relu", ["latent"], "zrelu")
    for i in range(3):
        x = g.linear(x, w[f"layers.{i}.weight"], w[f"layers.{i}.bias"], f"layer{i}")
        x = g.node("Relu", [x], f"relu{i}")
        x = g.layernorm(x, w[f"layer_norms.{i}.weight"], w[f"layer_norms.{i}.bias"], f"ln{i}")
        cond = g.linear(zr, w[f"z_projs.{i}.weight"], w[f"z_projs.{i}.bias"], f"zproj{i}")
        # [B,h] -> [B,1,1,h]
        shape = g.init(f"cond_shape{i}", np.array([0, 1, 1, -1], np.int64))
        cond = g.node("Reshape", [cond, shape], f"cond{i}")
        x = g.node("Add", [x, cond], f"add{i}")
    x = g.linear(x, w["out_layer.weight"], w["out_layer.bias"], "out")
    x = g.node("Sigmoid", [x], "sigmoid")
    g.nodes.append(helper.make_node("Transpose", [x], ["output"], perm=[0, 3, 1, 2]))
    path = os.path.join(HERE, "retouch_decoder.onnx")
    g.save(path,
           [vi("image", ["batch", 3, "height", "width"]),
            vi("latent", ["batch", 2688])],
           [vi("output", ["batch", 3, "height", "width"])])
    return path, w


def verify(path, feeds, ref):
    import onnxruntime as ort
    sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    out = sess.run(None, feeds)[0]
    diff = np.abs(out - ref)
    return {"max_abs_diff": float(diff.max()),
            "mean_abs_diff": float(diff.mean()),
            "out_shape": list(out.shape),
            "out_min": float(out.min()), "out_max": float(out.max()),
            "out_mean": float(out.mean()), "out_std": float(out.std())}


def main():
    rng = np.random.default_rng(42)
    results = {}

    path, w = export_projector()
    x = rng.standard_normal((2, 256, 3072), dtype=np.float32)
    results["mm_projector"] = verify(path, {"input": x}, ref_projector(w, x))
    print("mm_projector", results["mm_projector"])

    path, w = export_head()
    x = rng.standard_normal((3, 2688), dtype=np.float32)
    results["retouch_head"] = verify(path, {"input": x}, ref_head(w, x))
    print("retouch_head", results["retouch_head"])

    path, w = export_decoder()
    img = rng.uniform(-1, 1, (2, 3, 37, 53)).astype(np.float32)
    z = rng.standard_normal((2, 2688), dtype=np.float32)
    results["retouch_decoder"] = verify(
        path, {"image": img, "latent": z}, ref_decoder(w, img, z))
    print("retouch_decoder", results["retouch_decoder"])

    # decoder sanity: zero latent over identity gray ramp -> monotonic? range?
    ramp = np.linspace(-1, 1, 256, dtype=np.float32)
    img = np.stack([ramp, ramp, ramp])[None, :, None, :].repeat(1, axis=2)
    z0 = np.zeros((1, 2688), np.float32)
    out = ref_decoder(w, img, z0)[0, 0, 0]
    results["decoder_zero_latent_gray_ramp"] = {
        "in_-1_out": float(out[0]), "in_0_out": float(out[128]),
        "in_1_out": float(out[-1]),
        "monotonic_nondecreasing": bool(np.all(np.diff(out) >= -1e-6)),
    }
    print("zero-latent ramp", results["decoder_zero_latent_gray_ramp"])

    with open(os.path.join(HERE, "export_small_results.json"), "w") as f:
        json.dump(results, f, indent=2)


if __name__ == "__main__":
    main()
