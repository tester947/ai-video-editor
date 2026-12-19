"""Per-request output limits for grammar-constrained decoding.

An under-trained model can list far more clips, emoji or sound effects than
the target length needs, which is slow on phones (every token costs). Before
generating, the app tightens the decision schema's maxItems from what the
request implies, then turns it into a grammar (llama.cpp common
json_schema_to_grammar). The compiler still trims the final cut.
"""
from __future__ import annotations

import copy
import json
import math
import os
import re

from .clips import build_clips
from .guards import PLATFORM_ASPECT, explicit_length_ms

HERE = os.path.dirname(os.path.abspath(__file__))
BASE_SCHEMA = json.load(open(os.path.join(HERE, "..", "schemas", "director-decision.schema.json"), encoding="utf-8"))
KEEP_ALL = re.compile(r"keep (?:everything|the whole|all)|don'?t cut anything|kuch mat kaato|pura video|full video|emi cut", re.I)
LONG_FORM = re.compile(r"youtube(?!\s*shorts?)", re.I)


def estimate_target_ms(user_prompt: str, analysis: dict) -> tuple[int, bool]:
    clips = build_clips(analysis)
    usable = sum(c.dur_ms for c in clips if c.kind != "quiet") or analysis["duration_ms"]
    if KEEP_ALL.search(user_prompt):
        return usable, True
    t = explicit_length_ms(user_prompt)
    if t is None:
        t = int(min(max(30000, usable * 0.5), 300000)) if LONG_FORM.search(user_prompt) else 30000
    for rx, _, _, cap in PLATFORM_ASPECT:
        if rx.search(user_prompt):
            t = min(t, cap * 1000)
            break
    return min(t, usable), False


def limits_for_request(user_prompt: str, analysis: dict) -> dict:
    clips = build_clips(analysis)
    target, keep_all = estimate_target_ms(user_prompt, analysis)
    usable_clips = [c for c in clips if c.kind != "quiet"] or clips
    lens = sorted(c.dur_ms for c in usable_clips)
    short_len = lens[int(0.25 * (len(lens) - 1))]          # allow for the model picking short clips
    if keep_all:
        n_clips = len(usable_clips)
    else:
        n_clips = math.ceil(1.5 * target / short_len) + 1
    n_clips = max(3, min(len(clips), n_clips))
    n_fx = max(1, min(12, target // 5000))
    return {"clips": n_clips, "emoji": n_fx, "sfx": max(1, min(12, target // 6000 + 1)), "zoom": max(1, min(20, n_clips))}


def schema_for_request(user_prompt: str, analysis: dict) -> dict:
    lim = limits_for_request(user_prompt, analysis)
    s = copy.deepcopy(BASE_SCHEMA)
    for k in ("x-enums", "$id", "$schema", "title", "description"):
        s.pop(k, None)
    for alt in s["properties"]["intents"]["items"]["anyOf"]:
        t = alt["properties"]["type"]["const"]
        p = alt["properties"]["params"]["properties"]
        if t == "select_highlights":
            p["clips"]["maxItems"] = lim["clips"]
        elif t in ("smart_zoom", "speed"):
            p["clips"]["maxItems"] = min(p["clips"]["maxItems"], lim["zoom"])
        elif t == "add_emoji":
            p["items"]["maxItems"] = lim["emoji"]
        elif t == "add_sound_effect":
            p["items"]["maxItems"] = lim["sfx"]
    return s
