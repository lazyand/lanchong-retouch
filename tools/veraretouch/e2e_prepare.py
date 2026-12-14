#!/usr/bin/env python3
# 合成图端到端冒烟准备：视觉+projector ONNX -> image_embd.bin。依赖：numpy, onnxruntime
"""Synthetic-image end-to-end prepare: image -> FastViTHD ONNX -> projector
ONNX -> image_embd.bin [256,896] for the llama.cpp harness.
Preprocess per Python inference path: pad to square with black (mean=0),
resize 1024x1024, /255, no mean/std normalization."""
import os

import numpy as np
import onnxruntime as ort

HERE = os.path.dirname(os.path.abspath(__file__))


def synthetic(h=600, w=800):
    y, x = np.mgrid[0:h, 0:w].astype(np.float32)
    img = np.zeros((h, w, 3), np.float32)
    sky = y / h
    img[..., 0] = 0.35 + 0.45 * sky
    img[..., 1] = 0.55 + 0.30 * sky
    img[..., 2] = 0.95 - 0.25 * sky
    sun = (x - 620) ** 2 + (y - 110) ** 2 < 55 ** 2
    img[sun] = [1.0, 0.9, 0.55]
    ridge = 330 + 60 * np.sin(x / 90.0) + 30 * np.sin(x / 37.0)
    mtn = y > ridge
    img[mtn] = [0.22, 0.32, 0.30]
    ground = y > 470
    img[ground] = [0.30, 0.45, 0.22]
    img = np.clip(img * 0.82, 0, 1)  # slightly underexposed
    return img


def resize_bilinear(img, oh, ow):
    h, w = img.shape[:2]
    ys = (np.arange(oh) + 0.5) * h / oh - 0.5
    xs = (np.arange(ow) + 0.5) * w / ow - 0.5
    y0 = np.clip(np.floor(ys).astype(int), 0, h - 1)
    x0 = np.clip(np.floor(xs).astype(int), 0, w - 1)
    y1 = np.clip(y0 + 1, 0, h - 1)
    x1 = np.clip(x0 + 1, 0, w - 1)
    wy = np.clip(ys - np.floor(ys), 0, 1)[:, None, None]
    wx = np.clip(xs - np.floor(xs), 0, 1)[None, :, None]
    top = img[y0][:, x0] * (1 - wx) + img[y0][:, x1] * wx
    bot = img[y1][:, x0] * (1 - wx) + img[y1][:, x1] * wx
    return (top * (1 - wy) + bot * wy).astype(np.float32)


def save_ppm(path, img01):
    h, w = img01.shape[:2]
    with open(path, "wb") as f:
        f.write(f"P6\n{w} {h}\n255\n".encode())
        f.write((np.clip(img01, 0, 1) * 255).round().astype(np.uint8).tobytes())


def main():
    img = synthetic()
    save_ppm(os.path.join(HERE, "e2e_input.ppm"), img)
    np.save(os.path.join(HERE, "e2e_input.npy"), img)
    side = max(img.shape[:2])
    canvas = np.zeros((side, side, 3), np.float32)
    y0 = (side - img.shape[0]) // 2
    x0 = (side - img.shape[1]) // 2
    canvas[y0:y0 + img.shape[0], x0:x0 + img.shape[1]] = img
    inp = resize_bilinear(canvas, 1024, 1024).transpose(2, 0, 1)[None]
    vision = ort.InferenceSession(os.path.join(HERE, "fastvithd.onnx"),
                                  providers=["CPUExecutionProvider"])
    feats = vision.run(None, {"input": inp})[0]
    print("vision feats", feats.shape, float(feats.mean()), float(feats.std()))
    proj = ort.InferenceSession(os.path.join(HERE, "mm_projector.onnx"),
                                providers=["CPUExecutionProvider"])
    embd = proj.run(None, {"input": feats})[0][0]
    print("image embd", embd.shape, float(embd.mean()), float(embd.std()),
          "norm per token", float(np.linalg.norm(embd, axis=1).mean()))
    embd.astype(np.float32).tofile(os.path.join(HERE, "image_embd.bin"))


if __name__ == "__main__":
    main()
