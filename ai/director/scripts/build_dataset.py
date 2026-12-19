#!/usr/bin/env python3
"""Build the Director training / validation / test sets.

    python scripts/build_dataset.py --train 4000 --val 200 --test 200

Each line: {"id", "messages": [system, user, assistant], "meta": {...}}.
Different seeds per split so test videos never appear in training.
"""
from __future__ import annotations

import argparse
import gzip
import json
import os
import random
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from director.briefs import render, render_revision, sample_brief, sample_revision  # noqa: E402
from director.expert import direct  # noqa: E402
from director.prompt import SYSTEM_PROMPT_TUNED, dump_decision, format_request  # noqa: E402
from director.synth import generate_analysis  # noqa: E402


def make_example(rng: random.Random, idx: str, revision_rate: float = 0.2) -> dict:
    analysis, meta = generate_analysis(rng, media_id=f"vid_{idx}")
    brief = sample_brief(rng, meta["genre"], analysis["language"])
    current = None
    rev_kind = None
    if rng.random() < revision_rate:
        current = direct(analysis, brief)
        brief, rev_kind = sample_revision(rng, brief)
        text = render_revision(rng, rev_kind, brief)
    else:
        text = render(rng, brief, analysis["language"])
    decision = direct(analysis, brief)
    return {
        "id": idx,
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT_TUNED},
            {"role": "user", "content": format_request(text, analysis, current)},
            {"role": "assistant", "content": dump_decision(decision)},
        ],
        "meta": {"genre": meta["genre"], "language": analysis["language"], "brief": brief.to_dict(), "revision": rev_kind,
                 "analysis": analysis, "current": current, "prompt": text},
    }


def write(path: str, rows: list[dict]):
    op = gzip.open if path.endswith(".gz") else open
    with op(path, "wt", encoding="utf-8") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=os.path.join(os.path.dirname(__file__), "..", "data"))
    ap.add_argument("--train", type=int, default=4000)
    ap.add_argument("--val", type=int, default=200)
    ap.add_argument("--test", type=int, default=200)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)
    for name, n, seed in (("train", args.train, 1000), ("val", args.val, 2000), ("test", args.test, 3000)):
        rng = random.Random(seed)
        rows = [make_example(rng, f"{name}{i:05d}") for i in range(n)]
        write(os.path.join(args.out, f"{name}.jsonl.gz"), rows)
        print(name, len(rows))
    # small readable sample
    write(os.path.join(args.out, "sample.jsonl"), [make_example(random.Random(42 + i), f"sample{i}") for i in range(5)])


if __name__ == "__main__":
    main()
