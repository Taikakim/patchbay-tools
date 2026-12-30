#!/usr/bin/env python3
# Owner: GHOST-NOTE (created 2026-12-30)
"""Turns the Orpheus Music Transformer checkpoint into the engine's model file (GGUF).

Only needed to make a model file yourself, for example from your own adapter. Needs torch, numpy and gguf:
  python convert.py CHECKPOINT.pth OUT.gguf [--type q8|f16] [--adapter ADAPTER.pt]
An adapter is a file {"rank": R, "weights": {"<layer>.lora_a", "<layer>.lora_b"}}; it is added into the weights.
"""
import argparse

import gguf
import numpy as np
import torch

DIM, HEADS, DEPTH = 2048, 32, 8


def names():
    """checkpoint name -> name in the model file"""
    out = {"net.token_emb.emb.weight": "embedding", "net.attn_layers.final_norm.gamma": "final_norm",
           "net.to_logits.weight": "logits"}
    for i in range(DEPTH):
        attn, ff, to = f"net.attn_layers.layers.{2 * i}.", f"net.attn_layers.layers.{2 * i + 1}.", f"layer.{i}."
        out |= {attn + "0.0.gamma": to + "attn_norm", ff + "0.0.gamma": to + "ff_norm",
                ff + "1.ff.0.0.weight": to + "up", ff + "1.ff.0.0.bias": to + "up_bias",
                ff + "1.ff.2.weight": to + "down", ff + "1.ff.2.bias": to + "down_bias"}
        out |= {f"{attn}1.to_{part}.weight": to + part for part in ("q", "k", "v", "out")}
    return out


def add_adapter(weights, path):
    adapter = torch.load(path, map_location="cpu", weights_only=True)["weights"]
    bases = {k.removesuffix(".lora_a") for k in adapter if k.endswith(".lora_a")}
    if len(adapter) != 2 * len(bases):
        raise SystemExit("the adapter has weights this program doesn't know")
    for base in sorted(bases):
        name = "net." + base.removesuffix(".base") + ".weight"
        if name not in weights:
            raise SystemExit(f"the adapter does not match this model: {base}")
        weights[name] = weights[name] + adapter[base + ".lora_b"].float() @ adapter[base + ".lora_a"].float()
    print(f"added {len(bases)} adapter layers")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("checkpoint")
    ap.add_argument("out")
    ap.add_argument("--type", choices=("q8", "f16"), default="q8")
    ap.add_argument("--adapter")
    args = ap.parse_args()
    weights = {k: v.float() for k, v in torch.load(args.checkpoint, map_location="cpu", weights_only=True).items()}
    if args.adapter:
        add_adapter(weights, args.adapter)
    freq = weights.pop("net.attn_layers.rotary_pos_emb.inv_freq")
    rotary = 2 * len(freq)
    if not torch.allclose(freq, 10000 ** (-torch.arange(0, rotary, 2) / rotary)):
        raise SystemExit("this checkpoint has other rotary positions than the engine knows")
    table = names()
    if set(table) != set(weights):
        raise SystemExit(f"this checkpoint has other layers: {sorted(set(table) ^ set(weights))[:4]}")

    out = gguf.GGUFWriter(args.out, "melody")
    out.add_name("Orpheus Music Transformer" + (" with an adapter" if args.adapter else ""))
    out.add_license("apache-2.0")
    out.add_url("https://huggingface.co/asigalov61/Orpheus-Music-Transformer")
    for key, value in {"dim": DIM, "heads": HEADS, "head_dim": 64, "rotary_dim": rotary, "layers": DEPTH, "ff_dim": 4 * DIM,
                       "vocab": weights["net.to_logits.weight"].shape[0], "context": 8192}.items():
        out.add_uint32("melody." + key, value)
    out.add_float32("melody.rope_base", 10000.0)
    out.add_float32("melody.norm_eps", 1e-5)
    matrix = gguf.GGMLQuantizationType.Q8_0 if args.type == "q8" else gguf.GGMLQuantizationType.F16
    for old, new in table.items():
        array = weights[old].numpy()
        if old.endswith(".gamma"):                                      # stored as the distance from 1
            array = array + 1
        kind = matrix if array.ndim == 2 else gguf.GGMLQuantizationType.F32
        data = gguf.quants.quantize(np.ascontiguousarray(array), kind)
        out.add_tensor(new, data, raw_dtype=kind)
    out.write_header_to_file()
    out.write_kv_data_to_file()
    out.write_tensors_to_file()
    out.close()
    print("wrote", args.out)


if __name__ == "__main__":
    main()
