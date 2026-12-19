#!/usr/bin/env python3
"""LoRA fine-tune a Qwen3.5 model into the Director.

GPU (recommended, e.g. a free Colab T4 or any 16 GB+ card):
    python train/train_lora.py --base Qwen/Qwen3.5-2B --out runs/director-2b --epochs 2

CPU proof run (what was used for the first checkpoint):
    python train/train_lora.py --base Qwen/Qwen3.5-0.8B --out runs/director-08b-cpu \
        --max-len 1280 --max-steps 300 --threads 4

Loss is computed on the assistant answer only. The prompt is built with the
model's own chat template with thinking disabled, exactly as llama.cpp will
see it on the phone.
"""
from __future__ import annotations

import argparse
import gzip
import json
import math
import os
import random
import time

import torch
from peft import LoraConfig, get_peft_model
from transformers import AutoModelForCausalLM, AutoTokenizer, get_cosine_schedule_with_warmup


def load_rows(path: str, limit: int | None = None):
    op = gzip.open if path.endswith(".gz") else open
    rows = []
    with op(path, "rt", encoding="utf-8") as f:
        for line in f:
            rows.append(json.loads(line))
            if limit and len(rows) >= limit:
                break
    return rows


def encode(tok, row, max_len: int):
    prompt = tok.apply_chat_template(row["messages"][:2], tokenize=False, add_generation_prompt=True, enable_thinking=False)
    answer = row["messages"][2]["content"] + "<|im_end|>\n"
    p_ids = tok(prompt, add_special_tokens=False)["input_ids"]
    a_ids = tok(answer, add_special_tokens=False)["input_ids"]
    ids = p_ids + a_ids
    if len(ids) > max_len:
        return None
    return {"input_ids": ids, "labels": [-100] * len(p_ids) + a_ids}


def batches(examples, bs: int, rng: random.Random):
    # bucket by length so padding stays small
    order = sorted(range(len(examples)), key=lambda i: len(examples[i]["input_ids"]))
    chunks = [order[i:i + bs] for i in range(0, len(order), bs)]
    rng.shuffle(chunks)
    for ch in chunks:
        L = max(len(examples[i]["input_ids"]) for i in ch)
        ids = torch.full((len(ch), L), 0, dtype=torch.long)
        lab = torch.full((len(ch), L), -100, dtype=torch.long)
        att = torch.zeros((len(ch), L), dtype=torch.long)
        for r, i in enumerate(ch):
            e = examples[i]
            n = len(e["input_ids"])
            ids[r, :n] = torch.tensor(e["input_ids"])
            lab[r, :n] = torch.tensor(e["labels"])
            att[r, :n] = 1
        yield ids, lab, att


@torch.no_grad()
def evaluate(model, examples, device, bs):
    model.eval()
    tot, n = 0.0, 0
    for ids, lab, att in batches(examples, bs, random.Random(0)):
        out = model(input_ids=ids.to(device), attention_mask=att.to(device), labels=lab.to(device))
        k = int((lab != -100).sum())
        tot += float(out.loss) * k
        n += k
    model.train()
    return tot / max(1, n)


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="Qwen/Qwen3.5-2B")
    ap.add_argument("--train", default=os.path.join(here, "..", "data", "train.jsonl.gz"))
    ap.add_argument("--val", default=os.path.join(here, "..", "data", "val.jsonl.gz"))
    ap.add_argument("--out", default="runs/director")
    ap.add_argument("--max-len", type=int, default=3072)
    ap.add_argument("--epochs", type=float, default=2.0)
    ap.add_argument("--max-steps", type=int, default=0, help="stop after this many optimizer steps (0 = use epochs)")
    ap.add_argument("--max-minutes", type=float, default=0, help="stop and save after this many minutes (0 = no limit)")
    ap.add_argument("--bs", type=int, default=1)
    ap.add_argument("--grad-accum", type=int, default=8)
    ap.add_argument("--lr", type=float, default=2e-4)
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--val-limit", type=int, default=40)
    ap.add_argument("--threads", type=int, default=0)
    ap.add_argument("--seed", type=int, default=0)
    args = ap.parse_args()

    if args.threads:
        torch.set_num_threads(args.threads)
    torch.manual_seed(args.seed)
    rng = random.Random(args.seed)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    dtype = torch.bfloat16 if device == "cpu" or torch.cuda.is_bf16_supported() else torch.float16

    tok = AutoTokenizer.from_pretrained(args.base)
    train = [e for e in (encode(tok, r, args.max_len) for r in load_rows(args.train)) if e]
    val = [e for e in (encode(tok, r, args.max_len) for r in load_rows(args.val)) if e][: args.val_limit]
    print(f"train examples {len(train)}  val {len(val)}  (max_len {args.max_len})", flush=True)

    model = AutoModelForCausalLM.from_pretrained(args.base, dtype=dtype).to(device)
    model.gradient_checkpointing_enable()
    model.enable_input_require_grads()
    model.config.use_cache = False
    model = get_peft_model(model, LoraConfig(r=args.rank, lora_alpha=2 * args.rank, lora_dropout=0.0,
                                             target_modules="all-linear", task_type="CAUSAL_LM"))
    model.print_trainable_parameters()

    steps_per_epoch = math.ceil(len(train) / args.bs / args.grad_accum)
    total = args.max_steps or int(steps_per_epoch * args.epochs)
    opt = torch.optim.AdamW([p for p in model.parameters() if p.requires_grad], lr=args.lr, weight_decay=0.0)
    sched = get_cosine_schedule_with_warmup(opt, max(1, total // 20), total)
    os.makedirs(args.out, exist_ok=True)
    log = open(os.path.join(args.out, "train_log.jsonl"), "a")

    v0 = evaluate(model, val, device, args.bs)
    print(f"step 0 val_loss {v0:.4f}", flush=True)
    log.write(json.dumps({"step": 0, "val_loss": v0}) + "\n")

    t0 = time.time()
    step, micro, run_loss = 0, 0, 0.0
    done = False
    while not done:
        for ids, lab, att in batches(train, args.bs, rng):
            out = model(input_ids=ids.to(device), attention_mask=att.to(device), labels=lab.to(device))
            (out.loss / args.grad_accum).backward()
            run_loss += float(out.loss)
            micro += 1
            if micro % args.grad_accum:
                continue
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            opt.step(); sched.step(); opt.zero_grad()
            step += 1
            mins = (time.time() - t0) / 60
            rec = {"step": step, "loss": run_loss / args.grad_accum, "lr": sched.get_last_lr()[0], "minutes": round(mins, 1)}
            run_loss = 0.0
            if step % 25 == 0 or step == total:
                rec["val_loss"] = evaluate(model, val, device, args.bs)
                model.save_pretrained(args.out)
            print(json.dumps(rec), flush=True)
            log.write(json.dumps(rec) + "\n"); log.flush()
            if step >= total or (args.max_minutes and mins >= args.max_minutes):
                done = True
                break
    model.save_pretrained(args.out)
    tok.save_pretrained(args.out)
    vf = evaluate(model, val, device, args.bs)
    print(f"final val_loss {vf:.4f} (start {v0:.4f}) after {step} steps, {(time.time() - t0) / 60:.1f} min", flush=True)
    log.write(json.dumps({"step": step, "final_val_loss": vf}) + "\n")


if __name__ == "__main__":
    main()
