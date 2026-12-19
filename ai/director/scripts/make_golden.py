#!/usr/bin/env python3
"""Write golden vectors the Kotlin port must reproduce byte-for-byte (clips, prompt)
and structurally (Edit Plan). Also exports prompts/system*.txt for the app."""
from __future__ import annotations

import json
import os
import random
import sys
from dataclasses import asdict

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from director.briefs import Brief  # noqa: E402
from director.clips import build_clips  # noqa: E402
from director.compiler import compile_plan  # noqa: E402
from director.expert import direct  # noqa: E402
from director.limits import limits_for_request  # noqa: E402
from director.prompt import SYSTEM_PROMPT, SYSTEM_PROMPT_TUNED, build_messages, chatml_prompt  # noqa: E402
from director.synth import generate_analysis  # noqa: E402

ROOT = os.path.join(os.path.dirname(__file__), "..")
CASES = [
    ("vlog_reel_en", "vlog", 11, "make a 30 sec funny reel, add captions", Brief(platform="reels", length_s=30, mood="funny", captions=True), None),
    ("podcast_short_hi", "podcast", 12, "isko 45 sec ka short bana do, Hindi captions daalo", Brief(platform="shorts", length_s=45, captions=True, caption_lang="hi"), None),
    ("wedding_cinematic", "wedding", 13, "make a cinematic 60 second wedding highlight, smooth transitions", Brief(length_s=60, mood="cinematic", smooth_transitions=True, genre_hint="wedding"), None),
    ("sports_slowmo", "sports", 14, "best action moments with slow motion for tiktok", Brief(platform="tiktok", focus="action", slowmo=True), None),
    ("cooking_keep_all", "cooking", 15, "just clean it up and keep everything, remove the pauses", Brief(keep_all=True, remove_silence=True), None),
    ("travel_revision_no_music", "travel", 16, "remove the music", Brief(platform="reels", length_s=20, music=False), Brief(platform="reels", length_s=20)),
]


def main():
    gdir = os.path.join(ROOT, "golden")
    os.makedirs(gdir, exist_ok=True)
    index = []
    for name, genre, seed, prompt, brief, prev in CASES:
        analysis, _ = generate_analysis(random.Random(seed), genre, media_id=f"vid_{name}")
        current = direct(analysis, prev) if prev else None
        decision = direct(analysis, brief)
        plan, report = compile_plan(decision, analysis, project_id=f"proj_{name}")
        case = {"name": name, "user_prompt": prompt, "analysis": analysis, "current_plan": current,
                "clips": [asdict(c) for c in build_clips(analysis)],
                "prompt_text": chatml_prompt(build_messages(prompt, analysis, current, tuned=True)),
                "limits": limits_for_request(prompt, analysis), "decision": decision, "edit_plan": plan, "compile_report": report}
        json.dump(case, open(os.path.join(gdir, f"{name}.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
        index.append(name)
    json.dump(index, open(os.path.join(gdir, "index.json"), "w"), indent=1)
    pdir = os.path.join(ROOT, "prompts")
    os.makedirs(pdir, exist_ok=True)
    open(os.path.join(pdir, "system_tuned.txt"), "w", encoding="utf-8").write(SYSTEM_PROMPT_TUNED)
    open(os.path.join(pdir, "system_zero_shot.txt"), "w", encoding="utf-8").write(SYSTEM_PROMPT)
    print("wrote", len(index), "golden cases")


if __name__ == "__main__":
    main()
