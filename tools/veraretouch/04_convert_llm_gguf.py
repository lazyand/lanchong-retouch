#!/usr/bin/env python3
# Qwen2 大脑 safetensors -> GGUF Q8_0（自写映射，含 retouch 特殊 token）。
# 输入：同目录 model.safetensors + config.json/vocab.json/merges.txt/added_tokens.json（均来自 Gyh68/VeraRetouch）
# 输出：veraretouch-qwen2-q8_0.gguf；省略 output.weight 即 tied 版（app 槽位名 veraretouch-qwen2-q8_0-tied.gguf，531MB）
# 依赖：numpy, safetensors, gguf（llama.cpp gguf-py）
"""Convert Qwen2 LLM part of VeraRetouch safetensors -> GGUF Q8_0.

Own converter using gguf-py. Mapping (HF llava_qwen -> llama.cpp qwen2):
  model.embed_tokens.weight            -> token_embd.weight (+ output.weight, tied)
  model.layers.i.input_layernorm       -> blk.i.attn_norm.weight
  model.layers.i.self_attn.{q,k,v}_proj-> blk.i.attn_{q,k,v}.{weight,bias}
  model.layers.i.self_attn.o_proj      -> blk.i.attn_output.weight
  model.layers.i.post_attention_layernorm -> blk.i.ffn_norm.weight
  model.layers.i.mlp.{gate,up,down}_proj  -> blk.i.ffn_{gate,up,down}.weight
  model.norm.weight                    -> output_norm.weight
Qwen2 in llama.cpp uses NEOX RoPE, HF q/k layout is kept unpermuted.
2D weights Q8_0, 1D (norms/biases) F32. Tokenizer from vocab.json/merges.txt
+ added_tokens.json (retouch/task/plan tokens as USER_DEFINED so they encode
as single ids; im_start/im_end/endoftext as CONTROL).
"""
import json
import os

import gguf
import numpy as np
from safetensors import safe_open

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "model.safetensors")
OUT = os.path.join(HERE, "veraretouch-qwen2-q8_0.gguf")


def main():
    cfg = json.load(open(os.path.join(HERE, "config.json")))
    vocab = json.load(open(os.path.join(HERE, "vocab.json")))
    added = json.load(open(os.path.join(HERE, "added_tokens.json")))
    merges = [l for l in open(os.path.join(HERE, "merges.txt"),
                              encoding="utf-8").read().splitlines()
              if l and not l.startswith("#version")]

    n_vocab = cfg["vocab_size"]  # 151664
    tokens = [""] * n_vocab
    types = [gguf.TokenType.NORMAL] * n_vocab
    for tok, idx in vocab.items():
        tokens[idx] = tok
    for tok, idx in added.items():
        tokens[idx] = tok
        types[idx] = (gguf.TokenType.CONTROL if tok.startswith("<|")
                      else gguf.TokenType.USER_DEFINED)
    assert all(tokens), "empty token slot"

    w = gguf.GGUFWriter(OUT, "qwen2")
    w.add_name("VeraRetouch-Qwen2-0.5B")
    w.add_context_length(cfg["max_position_embeddings"])
    w.add_embedding_length(cfg["hidden_size"])
    w.add_block_count(cfg["num_hidden_layers"])
    w.add_feed_forward_length(cfg["intermediate_size"])
    w.add_head_count(cfg["num_attention_heads"])
    w.add_head_count_kv(cfg["num_key_value_heads"])
    w.add_layer_norm_rms_eps(cfg["rms_norm_eps"])
    w.add_rope_freq_base(cfg["rope_theta"])
    w.add_vocab_size(n_vocab)
    w.add_file_type(gguf.LlamaFileType.MOSTLY_Q8_0)
    w.add_tokenizer_model("gpt2")
    w.add_tokenizer_pre("qwen2")
    w.add_token_list(tokens)
    w.add_token_types(types)
    w.add_token_merges(merges)
    w.add_bos_token_id(added["<|endoftext|>"])
    w.add_eos_token_id(cfg["eos_token_id"])
    w.add_pad_token_id(cfg["pad_token_id"])
    w.add_add_bos_token(False)

    def add_tensor(name, arr):
        if arr.ndim == 2:
            q = gguf.quants.quantize(arr, gguf.GGMLQuantizationType.Q8_0)
            w.add_tensor(name, q, raw_dtype=gguf.GGMLQuantizationType.Q8_0)
        else:
            w.add_tensor(name, arr.astype(np.float32))

    with safe_open(SRC, framework="numpy") as f:
        keys = set(f.keys())
        emb = f.get_tensor("model.embed_tokens.weight").astype(np.float32)
        add_tensor("token_embd.weight", emb)
        add_tensor("output.weight", emb)  # tied embeddings
        del emb
        add_tensor("output_norm.weight",
                   f.get_tensor("model.norm.weight").astype(np.float32))
        for i in range(cfg["num_hidden_layers"]):
            p = f"model.layers.{i}."
            mapping = [
                ("input_layernorm.weight", f"blk.{i}.attn_norm.weight"),
                ("self_attn.q_proj.weight", f"blk.{i}.attn_q.weight"),
                ("self_attn.q_proj.bias", f"blk.{i}.attn_q.bias"),
                ("self_attn.k_proj.weight", f"blk.{i}.attn_k.weight"),
                ("self_attn.k_proj.bias", f"blk.{i}.attn_k.bias"),
                ("self_attn.v_proj.weight", f"blk.{i}.attn_v.weight"),
                ("self_attn.v_proj.bias", f"blk.{i}.attn_v.bias"),
                ("self_attn.o_proj.weight", f"blk.{i}.attn_output.weight"),
                ("post_attention_layernorm.weight", f"blk.{i}.ffn_norm.weight"),
                ("mlp.gate_proj.weight", f"blk.{i}.ffn_gate.weight"),
                ("mlp.up_proj.weight", f"blk.{i}.ffn_up.weight"),
                ("mlp.down_proj.weight", f"blk.{i}.ffn_down.weight"),
            ]
            for src, dst in mapping:
                assert p + src in keys, p + src
                add_tensor(dst, f.get_tensor(p + src).astype(np.float32))
            print(f"layer {i} done", flush=True)
    w.write_header_to_file()
    w.write_kv_data_to_file()
    w.write_tensors_to_file()
    w.close()
    print("saved", OUT, os.path.getsize(OUT))


if __name__ == "__main__":
    main()
