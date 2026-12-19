"""Evaluation metrics for Director outputs.

Each test example has the analysis, the structured brief (what the user
really asked for) and the expert decision. A model answer is scored on:

* validity   - JSON parses, matches the decision schema, compiles to a valid Edit Plan
* obedience  - every explicit ask in the brief is honoured (format, captions, language, music, emoji, look, slow-mo)
* craft      - hook strength, quality of chosen moments, length accuracy, agreement with the expert
"""
from __future__ import annotations

import json
import os

import jsonschema

from .briefs import Brief, PLATFORMS
from .clips import build_clips, clip_map
from .compiler import compile_plan
from .expert import PLATFORM, hookiness

HERE = os.path.dirname(os.path.abspath(__file__))
DECISION_SCHEMA = json.load(open(os.path.join(HERE, "..", "schemas", "director-decision.schema.json"), encoding="utf-8"))
EDIT_PLAN_SCHEMA = json.load(open(os.path.join(HERE, "..", "..", "..", "docs", "edit-plan.schema.json"), encoding="utf-8"))
_dv = jsonschema.Draft202012Validator(DECISION_SCHEMA)
_pv = jsonschema.Draft202012Validator(EDIT_PLAN_SCHEMA)


def extract_json(text: str):
    text = text.strip()
    if text.startswith("```"):
        text = text.strip("`")
        text = text[text.find("{"):]
    s = text.find("{")
    if s < 0:
        return None
    depth, ins, esc = 0, False, False
    for i in range(s, len(text)):
        ch = text[i]
        if ins:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                ins = False
        elif ch == '"':
            ins = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                try:
                    return json.loads(text[s:i + 1])
                except json.JSONDecodeError:
                    return None
    return None


def _types(d: dict) -> set[str]:
    return {i.get("type") for i in d.get("intents", []) if isinstance(i, dict)}


def _intent(d: dict, t: str):
    return next((i for i in d.get("intents", []) if isinstance(i, dict) and i.get("type") == t), None)


def score_example(raw: str, analysis: dict, brief_d: dict, ref: dict) -> dict:
    m: dict = {"json_ok": 0, "schema_ok": 0, "compile_ok": 0}
    d = extract_json(raw)
    if not isinstance(d, dict):
        return m
    m["json_ok"] = 1
    m["schema_ok"] = int(_dv.is_valid(d))
    try:
        plan, report = compile_plan(d, analysis)
        m["compile_ok"] = int(_pv.is_valid(plan))
    except Exception:  # noqa: BLE001
        return m
    clips = build_clips(analysis)
    cmap = clip_map(clips)
    brief = Brief(**{k: v for k, v in brief_d.items() if k in Brief.__dataclass_fields__})

    # --- clip ids
    refs = []
    for it in d.get("intents", []):
        p = it.get("params", {}) if isinstance(it, dict) else {}
        if not isinstance(p, dict):
            continue
        refs += [c for c in p.get("clips", []) if isinstance(c, str)]
        if isinstance(p.get("hook"), str):
            refs.append(p["hook"])
        refs += [x.get("clip") for x in p.get("items", []) if isinstance(x, dict)]
    m["clip_ids_valid"] = sum(r in cmap for r in refs) / len(refs) if refs else 1.0

    # --- obedience: one check per explicit ask
    checks = []
    out = d.get("output", {}) if isinstance(d.get("output"), dict) else {}
    if brief.platform in PLATFORMS:
        checks.append(out.get("aspect") == PLATFORM[brief.platform][0])
    cap = _intent(d, "auto_captions")
    if brief.captions is True:
        checks.append(cap is not None)
        if brief.caption_lang:
            checks.append(cap is not None and cap.get("params", {}).get("language") == brief.caption_lang)
    if brief.captions is False:
        checks.append(cap is None)
    mus = _intent(d, "background_music")
    if brief.music is True:
        checks.append(mus is not None)
        if brief.music_mood:
            checks.append(mus is not None and mus.get("params", {}).get("mood") == brief.music_mood)
    if brief.music is False:
        checks.append(mus is None)
    if brief.emoji is True:
        checks.append(_intent(d, "add_emoji") is not None)
    if brief.emoji is False:
        checks.append(_intent(d, "add_emoji") is None)
    if brief.look:
        f = _intent(d, "filter")
        checks.append(f is not None and f.get("params", {}).get("look") == brief.look)
    if brief.length_s:
        checks.append(abs(out.get("target_duration_ms", 0) - ref["output"]["target_duration_ms"]) <= 0.1 * ref["output"]["target_duration_ms"])
    m["asks"] = len(checks)
    m["asks_obeyed"] = sum(bool(c) for c in checks)

    # --- craft
    rt = ref["output"]["target_duration_ms"]
    m["length_ok"] = int(abs(report["duration_ms"] - rt) <= 0.25 * rt)
    m["aspect_match"] = int(out.get("aspect") == ref["output"]["aspect"])
    used = [cmap[c] for c in report["clips_used"] if c in cmap]
    ref_sel = _intent(ref, "select_highlights")["params"]
    ref_used = [cmap[c] for c in ref_sel["clips"] if c in cmap]
    best_hook = max(hookiness(c) for c in clips if c.kind != "quiet") if clips else 1
    sel = _intent(d, "select_highlights")
    hook = cmap.get((sel or {}).get("params", {}).get("hook")) if sel else None
    m["hook_strength"] = round(max(0.0, hookiness(hook)) / best_hook, 3) if hook and best_hook > 0 else 0.0
    mean = lambda cs: sum(c.score * c.dur_ms for c in cs) / max(1, sum(c.dur_ms for c in cs))
    m["moment_quality"] = round(min(1.5, mean(used) / max(1e-6, mean(ref_used))), 3) if used and ref_used else 0.0
    a, b = set(c.id for c in used), set(c.id for c in ref_used)
    m["clip_overlap"] = round(len(a & b) / len(a | b), 3) if a | b else 1.0
    ta, tb = _types(d), _types(ref)
    p = len(ta & tb) / len(ta) if ta else 0
    r = len(ta & tb) / len(tb) if tb else 0
    m["intent_f1"] = round(2 * p * r / (p + r), 3) if p + r else 0.0
    m["style_match"] = int(d.get("style") == ref.get("style"))
    return m


def summarize(rows: list[dict]) -> dict:
    n = len(rows)
    if not n:
        return {}
    s = {"n": n}
    for k in ("json_ok", "schema_ok", "compile_ok"):
        s[k] = round(sum(r.get(k, 0) for r in rows) / n, 3)
    ok = [r for r in rows if r.get("compile_ok") or r.get("json_ok")]
    asks = sum(r.get("asks", 0) for r in ok)
    s["asks_obeyed"] = round(sum(r.get("asks_obeyed", 0) for r in ok) / asks, 3) if asks else None
    for k in ("clip_ids_valid", "length_ok", "aspect_match", "hook_strength", "moment_quality", "clip_overlap", "intent_f1", "style_match"):
        vals = [r[k] for r in rows if k in r]
        s[k] = round(sum(vals) / n, 3) if vals else 0.0   # failures count as 0
    s["director_score"] = round(100 * (0.25 * s["compile_ok"] + 0.25 * (s["asks_obeyed"] or 0) * s["compile_ok"] +
                                       0.15 * s["hook_strength"] + 0.1 * min(1, s["moment_quality"]) + 0.1 * s["length_ok"] +
                                       0.15 * s["intent_f1"]), 1)
    return s
