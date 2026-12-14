#!/usr/bin/env python3
# Qwen2 原始权重贪心生成参考（特殊 token / latent 捕获 sanity）。依赖：torch, tokenizers, safetensors
"""Own PyTorch Qwen2 forward (from config + standard Qwen2 math) over the
original fp32 weights: greedy-generate from a ChatML prompt and also from a
prompt containing <Auto_Retouch_Task> (text-only, no image embeds) to see
whether retouch special tokens are emitted. Reference for GGUF comparison.
Also records last-layer hidden state at the position before any retouch
token (latent capture sanity: shape/norm)."""
import json
import os

import numpy as np
import torch
import torch.nn.functional as F
from safetensors import safe_open
from tokenizers import Tokenizer
from tokenizers.models import BPE
from tokenizers.pre_tokenizers import ByteLevel
from tokenizers.decoders import ByteLevel as ByteLevelDecoder

HERE = os.path.dirname(os.path.abspath(__file__))
torch.set_num_threads(4)


def build_tokenizer():
    vocab = json.load(open(os.path.join(HERE, "vocab.json")))
    added = json.load(open(os.path.join(HERE, "added_tokens.json")))
    merges = []
    for line in open(os.path.join(HERE, "merges.txt"), encoding="utf-8"):
        line = line.rstrip("\n")
        if line and not line.startswith("#version"):
            a, b = line.split(" ")
            merges.append((a, b))
    tok = Tokenizer(BPE(vocab=vocab, merges=merges, unk_token=None))
    tok.pre_tokenizer = ByteLevel(add_prefix_space=False, use_regex=True)
    tok.decoder = ByteLevelDecoder()
    from tokenizers import AddedToken
    for t, i in sorted(added.items(), key=lambda kv: kv[1]):
        tok.add_special_tokens([AddedToken(t, special=True)])
    return tok


class Qwen2Ref:
    def __init__(self):
        cfg = json.load(open(os.path.join(HERE, "config.json")))
        self.cfg = cfg
        self.w = {}
        with safe_open(os.path.join(HERE, "model.safetensors"),
                       framework="numpy") as f:
            for k in f.keys():
                if k.startswith("model.layers") or k in (
                        "model.embed_tokens.weight", "model.norm.weight"):
                    self.w[k] = torch.from_numpy(
                        f.get_tensor(k).astype(np.float32))
        self.hidden = cfg["hidden_size"]
        self.heads = cfg["num_attention_heads"]
        self.kv_heads = cfg["num_key_value_heads"]
        self.head_dim = self.hidden // self.heads

    def rms(self, x, w):
        return x * torch.rsqrt(x.pow(2).mean(-1, keepdim=True) + 1e-6) * w

    def forward(self, ids):
        # ids [L] -> logits [L,vocab], last hidden [L,896] (pre final norm? no:
        # HF hidden_states[-1] is after final norm? In HF Qwen2, last hidden
        # state returned is post-norm output of model. We return both.)
        L = len(ids)
        x = self.w["model.embed_tokens.weight"][torch.tensor(ids)]
        pos = torch.arange(L)
        inv_freq = 1.0 / (1000000.0 ** (torch.arange(0, self.head_dim, 2).float()
                                         / self.head_dim))
        freqs = torch.outer(pos.float(), inv_freq)
        emb = torch.cat([freqs, freqs], dim=-1)
        cos, sin = emb.cos(), emb.sin()

        def rope(t):  # t [heads,L,hd]
            t1, t2 = t[..., : self.head_dim // 2], t[..., self.head_dim // 2:]
            rot = torch.cat([-t2, t1], dim=-1)
            return t * cos[None] + rot * sin[None]

        for i in range(self.cfg["num_hidden_layers"]):
            p = f"model.layers.{i}."
            h = self.rms(x, self.w[p + "input_layernorm.weight"])
            q = h @ self.w[p + "self_attn.q_proj.weight"].T \
                + self.w[p + "self_attn.q_proj.bias"]
            k = h @ self.w[p + "self_attn.k_proj.weight"].T \
                + self.w[p + "self_attn.k_proj.bias"]
            v = h @ self.w[p + "self_attn.v_proj.weight"].T \
                + self.w[p + "self_attn.v_proj.bias"]
            q = q.view(L, self.heads, self.head_dim).transpose(0, 1)
            k = k.view(L, self.kv_heads, self.head_dim).transpose(0, 1)
            v = v.view(L, self.kv_heads, self.head_dim).transpose(0, 1)
            q, k = rope(q), rope(k)
            rep = self.heads // self.kv_heads
            k = k.repeat_interleave(rep, dim=0)
            v = v.repeat_interleave(rep, dim=0)
            attn = F.scaled_dot_product_attention(q, k, v, is_causal=True)
            o = attn.transpose(0, 1).reshape(L, self.hidden)
            x = x + o @ self.w[p + "self_attn.o_proj.weight"].T
            h = self.rms(x, self.w[p + "post_attention_layernorm.weight"])
            gate = h @ self.w[p + "mlp.gate_proj.weight"].T
            up = h @ self.w[p + "mlp.up_proj.weight"].T
            x = x + (F.silu(gate) * up) @ self.w[p + "mlp.down_proj.weight"].T
        hidden_pre_norm = x
        x = self.rms(x, self.w["model.norm.weight"])
        logits = x @ self.w["model.embed_tokens.weight"].T
        return logits, x, hidden_pre_norm


def greedy(model, tok, prompt, n=60):
    ids = tok.encode(prompt).ids
    prompt_len = len(ids)
    hidden_info = {}
    for step in range(n):
        logits, hidden, _ = model.forward(ids)
        nxt = int(logits[-1].argmax())
        if nxt in (151646, 151647, 151648) and str(nxt) not in hidden_info:
            hv = hidden[-1]
            hidden_info[str(nxt)] = {
                "step": step, "hidden_norm": float(hv.norm()),
                "hidden_mean": float(hv.mean()), "hidden_std": float(hv.std())}
        ids.append(nxt)
        if nxt == 151645:
            break
    gen = ids[prompt_len:]
    return {"prompt_ids": ids[:prompt_len], "gen_ids": gen,
            "gen_text": tok.decode(gen), "retouch_hidden": hidden_info}


def main():
    tok = build_tokenizer()
    model = Qwen2Ref()
    prompts = {
        "capital": ("<|im_start|>system\nYou are a helpful assistant.<|im_end|>\n"
                    "<|im_start|>user\nWhat is the capital of France?<|im_end|>\n"
                    "<|im_start|>assistant\n"),
        "retouch_textonly": (
            "<|im_start|>system\nYou are a helpful assistant.<|im_end|>\n"
            "<|im_start|>user\n<Auto_Retouch_Task>\nPlease retouch this photo."
            "<|im_end|>\n<|im_start|>assistant\n"),
    }
    out = {}
    for name, prompt in prompts.items():
        r = greedy(model, tok, prompt, n=80)
        out[name] = r
        print(name, r["gen_ids"])
        print(name, repr(r["gen_text"]))
        print(name, r["retouch_hidden"])
    json.dump(out, open(os.path.join(HERE, "llm_torch_ref.json"), "w"),
              indent=2, ensure_ascii=False)


if __name__ == "__main__":
    main()
