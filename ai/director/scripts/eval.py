#!/usr/bin/env python3
"""Evaluate a Director model on the test set.

    # upper bound / sanity: the expert rules themselves
    python scripts/eval.py --backend expert

    # any GGUF through a running llama-server (grammar-constrained, like on the phone)
    llama-server -m director.gguf -c 4096 --port 8080 &
    python scripts/eval.py --backend llama --url http://127.0.0.1:8080 --name director-08b --limit 50

    # untuned base model with the long zero-shot system prompt
    python scripts/eval.py --backend llama --zero-shot --name base-2b

Writes eval/results/<name>.json (per-example) and prints the summary.
"""
from __future__ import annotations

import argparse
import gzip
import json
import os
import sys
import time
import urllib.request

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from director.briefs import Brief  # noqa: E402
from director.expert import direct  # noqa: E402
from director.guards import apply_guards  # noqa: E402
from director.metrics import extract_json, score_example, summarize  # noqa: E402
from director.prompt import SYSTEM_PROMPT, chatml_prompt, dump_decision  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
GRAMMAR = open(os.path.join(HERE, "..", "grammar", "director-decision.gbnf"), encoding="utf-8").read()


def llama_complete(url: str, prompt: str, grammar: bool, n_predict: int) -> tuple[str, dict]:
    body = {"prompt": prompt, "n_predict": n_predict, "temperature": 0.0, "top_k": 1, "cache_prompt": True,
            "stop": ["<|im_end|>"]}
    if grammar:
        body["grammar"] = GRAMMAR
    req = urllib.request.Request(url.rstrip("/") + "/completion", data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=1800) as r:
        res = json.loads(r.read())
    return res.get("content", ""), res.get("timings", {})


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--backend", choices=["expert", "llama"], default="expert")
    ap.add_argument("--data", default=os.path.join(HERE, "..", "data", "test.jsonl.gz"))
    ap.add_argument("--url", default="http://127.0.0.1:8080")
    ap.add_argument("--name", default=None)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--zero-shot", action="store_true", help="use the long rule-filled system prompt (for untuned models)")
    ap.add_argument("--no-grammar", action="store_true")
    ap.add_argument("--n-predict", type=int, default=900)
    ap.add_argument("--guards", action="store_true", help="apply director/guards.py to the output before scoring (as the app does)")
    ap.add_argument("--rescore", default=None, help="re-score the outputs saved in an earlier results file instead of generating")
    args = ap.parse_args()
    name = args.name or args.backend
    rows = [json.loads(l) for l in gzip.open(args.data, "rt", encoding="utf-8")]
    if args.limit:
        rows = rows[: args.limit]
    saved = {}
    if args.rescore:
        saved = {e["id"]: e for e in json.load(open(args.rescore, encoding="utf-8"))["examples"]}
        rows = [r for r in rows if r["id"] in saved]
    results = []
    for i, r in enumerate(rows):
        meta = r["meta"]
        ref = json.loads(r["messages"][2]["content"])
        t0 = time.time()
        timings = {}
        if args.rescore:
            raw = saved[r["id"]]["output"]
            timings = {k2: saved[r["id"]].get(k1) for k1, k2 in (("prompt_tokens", "prompt_n"), ("gen_tokens", "predicted_n"),
                                                                   ("gen_tok_s", "predicted_per_second"), ("prefill_tok_s", "prompt_per_second"))}
        elif args.backend == "expert":
            raw = dump_decision(direct(meta["analysis"], Brief(**meta["brief"])))
        else:
            msgs = r["messages"][:2]
            if args.zero_shot:
                msgs = [{"role": "system", "content": SYSTEM_PROMPT}, msgs[1]]
            raw, timings = llama_complete(args.url, chatml_prompt(msgs), not args.no_grammar, args.n_predict)
        if args.guards:
            dec = extract_json(raw)
            if isinstance(dec, dict):
                raw = dump_decision(apply_guards(dec, meta["prompt"], meta["analysis"])[0])
        m = score_example(raw, meta["analysis"], meta["brief"], ref)
        m.update({"id": r["id"], "seconds": round(time.time() - t0, 2), "prompt": meta["prompt"], "output": raw,
                  "prompt_tokens": timings.get("prompt_n"), "gen_tokens": timings.get("predicted_n"),
                  "gen_tok_s": timings.get("predicted_per_second"), "prefill_tok_s": timings.get("prompt_per_second")})
        results.append(m)
        print(f"[{i + 1}/{len(rows)}] {r['id']} compile_ok={m.get('compile_ok')} asks={m.get('asks_obeyed')}/{m.get('asks')} "
              f"hook={m.get('hook_strength')} f1={m.get('intent_f1')} {m['seconds']}s", flush=True)
    summary = summarize(results)
    tok = [x for x in results if x.get("gen_tok_s")]
    if tok:
        summary["avg_gen_tok_s"] = round(sum(x["gen_tok_s"] for x in tok) / len(tok), 1)
        summary["avg_prefill_tok_s"] = round(sum(x["prefill_tok_s"] for x in tok) / len(tok), 1)
        summary["avg_gen_tokens"] = round(sum(x["gen_tokens"] for x in tok) / len(tok))
    out_dir = os.path.join(HERE, "..", "eval", "results")
    os.makedirs(out_dir, exist_ok=True)
    json.dump({"name": name, "summary": summary, "examples": results}, open(os.path.join(out_dir, f"{name}.json"), "w"),
              ensure_ascii=False, indent=1)
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()
