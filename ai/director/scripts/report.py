#!/usr/bin/env python3
"""Make eval/RESULTS.md from eval/results/*.json."""
import glob
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
rows = []
for f in sorted(glob.glob(os.path.join(HERE, "..", "eval", "results", "*.json"))):
    d = json.load(open(f, encoding="utf-8"))
    rows.append((d["name"], d["summary"]))
cols = [("n", "examples"), ("director_score", "Director score /100"), ("compile_ok", "valid Edit Plan"),
        ("asks_obeyed", "explicit asks obeyed"), ("hook_strength", "hook strength"), ("moment_quality", "moment quality"),
        ("length_ok", "length within 25%"), ("intent_f1", "decisions match expert (F1)"), ("style_match", "style match"),
        ("clip_overlap", "same clips as expert"), ("avg_gen_tok_s", "gen tok/s (server CPU, 4 threads)"),
        ("avg_gen_tokens", "output tokens")]
order = {"expert": 0}
rows.sort(key=lambda r: (order.get(r[0], 1), r[0]))
out = ["# Director evaluation results", "",
       "Test set: `data/test.jsonl.gz` (videos and requests never seen in training). Models run through llama.cpp with the "
       "decision grammar and greedy decoding, exactly as on the phone. `expert` is the rule system the model is distilled "
       "from (the upper bound). Untuned base models get the long rule-filled system prompt (`prompts/system_zero_shot.txt`); "
       "the fine-tuned model gets the two-sentence one.", "",
       "| metric | " + " | ".join(r[0] for r in rows) + " |", "|---|" + "---|" * len(rows)]
for k, label in cols:
    vals = []
    for _, s in rows:
        v = s.get(k)
        vals.append("" if v is None else (f"{v:.0%}" if isinstance(v, float) and k not in ("director_score", "avg_gen_tok_s") and v <= 1.5 else str(v)))
    out.append(f"| {label} | " + " | ".join(vals) + " |")
out += ["", "Director score = 25% valid plan + 25% asks obeyed + 15% hook + 10% moment quality + 10% length + 15% expert agreement.",
        "Moment quality is the mean highlight score of the chosen footage relative to the expert's choice (100% = as good as the expert)."]
open(os.path.join(HERE, "..", "eval", "RESULTS.md"), "w").write("\n".join(out) + "\n")
print("\n".join(out))
