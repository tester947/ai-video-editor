"""Hard guards: explicit, unambiguous asks are enforced in code after the model answers.

A small model occasionally misses a number or a "no music". These are cheap to
detect with patterns (English, Hinglish, Telugu-English) and must never be
wrong, so the app applies `apply_guards()` between the model and the compiler.
The model still makes every creative decision; guards only correct
contradictions of what the user literally said.
"""
from __future__ import annotations

import copy
import re

from .clips import build_clips

_NUM = r"(\d{1,3})"
LEN_S = re.compile(_NUM + r"\s*-?\s*(?:s|sec|secs|second|seconds)\b", re.I)
LEN_M = re.compile(_NUM + r"\s*-?\s*(?:m|min|mins|minute|minutes)\b", re.I)
NO_MUSIC = re.compile(r"no music|don'?t add music|without music|music nahi|music vaddu|music hatao|music teeseyyi|"
                      r"remove the music|original audio only", re.I)
NO_EMOJI = re.compile(r"no emojis?|emoji nahi|emoji hatao|no stickers|remove the emojis", re.I)
NO_SFX = re.compile(r"no sound effects|no stickers or sound effects", re.I)
NO_CAPS = re.compile(r"no captions|no subtitles|don'?t add text|captions mat|captions vaddu|captions hatao|remove the captions", re.I)
LANGS = {"english": "en", "hindi": "hi", "telugu": "te"}
CAP_LANG = re.compile(r"(english|hindi|telugu)\s*(?:lo\s*)?(?:captions|subtitles|text)|(?:captions|subtitles)\s*(?:in|to)\s*(english|hindi|telugu)", re.I)
PLATFORM_ASPECT = [
    (re.compile(r"whats\s*app|\bstatus\b", re.I), "9:16", "whatsapp_720", 30),
    (re.compile(r"insta(?:gram)?\s*(?:feed\s*)?post|insta feed", re.I), "4:5", "custom", 60),
    (re.compile(r"\breels?\b|tik\s*tok", re.I), "9:16", None, 180),
    (re.compile(r"youtube(?!\s*shorts?)(?:\s*video)?|\byt video", re.I), "16:9", "youtube_1080", 1200),
]


def explicit_length_ms(text: str) -> int | None:
    m = LEN_M.search(text)
    if m and int(m.group(1)) <= 20:
        return int(m.group(1)) * 60000
    s = LEN_S.search(text)
    if s and 3 <= int(s.group(1)) <= 600:
        return int(s.group(1)) * 1000
    return None


def apply_guards(decision: dict, user_prompt: str, analysis: dict) -> tuple[dict, list[str]]:
    d = copy.deepcopy(decision)
    fixes: list[str] = []
    out = d.setdefault("output", {})
    intents = [i for i in d.get("intents", []) if isinstance(i, dict)]

    cap_s = None
    for rx, aspect, preset, cap in PLATFORM_ASPECT:
        if rx.search(user_prompt):
            if out.get("aspect") != aspect:
                fixes.append(f"aspect {out.get('aspect')} -> {aspect}")
                out["aspect"] = aspect
            if preset and out.get("preset") != preset:
                out["preset"] = preset
            cap_s = cap
            break

    want = explicit_length_ms(user_prompt)
    usable = sum(c.dur_ms for c in build_clips(analysis) if c.kind != "quiet")
    tgt = out.get("target_duration_ms", 30000)
    if want and want <= usable:
        tgt = want
    else:
        want = None   # longer than the footage: the model's own estimate of usable length wins
    if cap_s:
        tgt = min(tgt, cap_s * 1000)
    tgt = max(1000, min(tgt, usable) // 1000 * 1000)
    if want and abs(tgt - out.get("target_duration_ms", 0)) > 0.1 * tgt:
        fixes.append(f"target {out.get('target_duration_ms')} -> {tgt}")
        out["target_duration_ms"] = tgt
    elif cap_s and out.get("target_duration_ms", 0) > cap_s * 1000:
        fixes.append(f"target capped to {cap_s} s")
        out["target_duration_ms"] = tgt

    def drop(t: str, why: str):
        nonlocal intents
        if any(i.get("type") == t for i in intents):
            intents = [i for i in intents if i.get("type") != t]
            fixes.append(why)

    if NO_MUSIC.search(user_prompt):
        drop("background_music", "removed music (user said no music)")
    if NO_EMOJI.search(user_prompt):
        drop("add_emoji", "removed emoji (user said no emoji)")
    if NO_SFX.search(user_prompt):
        drop("add_sound_effect", "removed sound effects")
    if NO_CAPS.search(user_prompt):
        drop("auto_captions", "removed captions (user said no captions)")
    else:
        m = CAP_LANG.search(user_prompt)
        if m:
            lang = LANGS[(m.group(1) or m.group(2)).lower()]
            cap = next((i for i in intents if i.get("type") == "auto_captions"), None)
            if cap is None:
                vertical = out.get("aspect") in ("9:16", "4:5")
                intents.append({"id": "op_x", "type": "auto_captions", "params": {
                    "style": "clean_minimal", "position": "lower_third" if vertical else "bottom", "language": lang,
                    "max_words": 4 if vertical else 7, "highlight_keywords": False}})
                fixes.append(f"added {lang} captions")
            elif cap.get("params", {}).get("language") != lang:
                cap.setdefault("params", {})["language"] = lang
                fixes.append(f"caption language -> {lang}")
    for k, it in enumerate(intents):
        it["id"] = f"op_{k + 1}"
    d["intents"] = intents
    return d, fixes
