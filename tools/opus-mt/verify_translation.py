#!/usr/bin/env python3
# OPUS-MT int8 ONNX 翻译质量/速度验证。用法：python verify_translation.py <模型目录>
# 依赖：numpy, onnxruntime, sentencepiece
import json, sys, time
import numpy as np
import onnxruntime as ort
import sentencepiece as spm

TEXTS = [
 "The image shows a mountain landscape at sunset with a lake in the foreground and pine trees on both sides.",
 "The overall exposure is too dark, and the shadow areas have lost most of their detail.",
 "The highlights in the sky are slightly blown out, while the white balance is too cool, giving the whole scene a blue cast.",
 "The colors look flat and desaturated, especially the greens of the trees and the orange tones of the sunset.",
 "Increase the exposure to brighten the scene, lift the shadows moderately to recover detail in the dark areas, and add brightness to enhance the glow of the sun.",
 "Warm up the white balance to remove the blue cast, increase saturation slightly for the greens and oranges, and reduce the highlights to restore texture in the sky.",
 "The skin tones look pale and slightly green under the indoor lighting, and the background is brighter than the subject.",
 "hello how are you",
]

def run(d, enc_name, dec_name, threads=4):
    vocab = json.load(open(f"{d}/vocab.json"))
    inv = {v: k for k, v in vocab.items()}
    src = spm.SentencePieceProcessor(model_file=f"{d}/source.spm")
    tgt = spm.SentencePieceProcessor(model_file=f"{d}/target.spm")
    so = ort.SessionOptions(); so.intra_op_num_threads = threads
    t0 = time.time()
    enc = ort.InferenceSession(f"{d}/{enc_name}", so, providers=["CPUExecutionProvider"])
    dec = ort.InferenceSession(f"{d}/{dec_name}", so, providers=["CPUExecutionProvider"])
    print(f"load {time.time()-t0:.2f}s threads={threads}")
    total = 0.0; total_tok = 0
    for text in TEXTS:
        pieces = src.encode(text, out_type=str)
        ids = [5] + [vocab.get(p, 1) for p in pieces] + [0]
        input_ids = np.array([ids], dtype=np.int64)
        mask = np.ones_like(input_ids)
        t0 = time.time()
        hidden = enc.run(None, {"input_ids": input_ids, "attention_mask": mask})[0]
        past = {}
        for i in range(6):
            for kind in ("decoder", "encoder"):
                for kv in ("key", "value"):
                    past[f"past_key_values.{i}.{kind}.{kv}"] = np.zeros((1, 8, 0, 64), dtype=np.float32)
        cur = np.array([[65000]], dtype=np.int64)
        out_ids = []
        for step in range(200):
            feeds = {"input_ids": cur, "encoder_hidden_states": hidden,
                     "encoder_attention_mask": mask,
                     "use_cache_branch": np.array([step > 0]), **past}
            outs = dec.run(None, feeds)
            names = [o.name for o in dec.get_outputs()]
            logits = outs[names.index("logits")][0, -1].copy()
            logits[65000] = -1e9
            nxt = int(np.argmax(logits))
            if nxt == 0:
                break
            out_ids.append(nxt)
            new_past = {}
            for name, val in zip(names, outs):
                if name.startswith("present."):
                    parts = name.split(".")  # present.i.kind.kv
                    key = f"past_key_values.{parts[1]}.{parts[2]}.{parts[3]}"
                    # encoder kv only from step0; later steps keep original
                    if parts[2] == "encoder" and step > 0:
                        new_past[key] = past[key]
                    else:
                        new_past[key] = val
            past = new_past
            cur = np.array([[nxt]], dtype=np.int64)
        dt = time.time() - t0
        total += dt; total_tok += len(out_ids)
        pieces_out = [inv[i] for i in out_ids if i in inv and not inv[i].startswith(">>")]
        zh = tgt.decode(pieces_out)
        print(f"[{dt:.2f}s {len(out_ids)}tok] {text}\n  -> {zh}")
    print(f"TOTAL {total:.2f}s, {total_tok} out tok, {total_tok/max(total,1e-9):.1f} tok/s")

if __name__ == "__main__":
    which = sys.argv[1]
    threads = int(sys.argv[2]) if len(sys.argv) > 2 else 4
    if which == "parseh":
        run("parseh", "encoder_model.int8.onnx", "decoder_model_merged.int8.onnx", threads)
    else:
        run("torick", "encoder_model.onnx", "decoder_model_merged.onnx", threads)
