"""Run: python -m unittest discover -s ai/director/tests"""
import json
import os
import random
import sys
import unittest
from dataclasses import asdict

ROOT = os.path.join(os.path.dirname(__file__), "..")
sys.path.insert(0, ROOT)

import jsonschema  # noqa: E402

from director.briefs import Brief, render, sample_brief  # noqa: E402
from director.clips import MAX_CLIPS, build_clips  # noqa: E402
from director.compiler import compile_plan  # noqa: E402
from director.expert import direct  # noqa: E402
from director.metrics import DECISION_SCHEMA, EDIT_PLAN_SCHEMA, extract_json, score_example  # noqa: E402
from director.prompt import build_messages, chatml_prompt, dump_decision  # noqa: E402
from director.synth import GENRES, generate_analysis  # noqa: E402

ANALYSIS_SCHEMA = json.load(open(os.path.join(ROOT, "schemas", "analysis-index.schema.json")))


class DirectorTests(unittest.TestCase):
    def test_every_genre_end_to_end(self):
        rng = random.Random(5)
        for genre in GENRES:
            for _ in range(6):
                a, _ = generate_analysis(rng, genre)
                jsonschema.validate(a, ANALYSIS_SCHEMA)
                clips = build_clips(a)
                self.assertLessEqual(len(clips), MAX_CLIPS)
                self.assertEqual(clips[0].start_ms, 0)
                self.assertEqual(clips[-1].end_ms, a["duration_ms"])
                for x, y in zip(clips, clips[1:]):
                    self.assertEqual(x.end_ms, y.start_ms)
                b = sample_brief(rng, genre, a["language"])
                render(rng, b, a["language"])
                d = direct(a, b)
                jsonschema.validate(d, DECISION_SCHEMA)
                plan, rep = compile_plan(d, a)
                jsonschema.validate(plan, EDIT_PLAN_SCHEMA)
                self.assertGreater(rep["duration_ms"], 0)

    def test_explicit_asks_are_obeyed(self):
        a, _ = generate_analysis(random.Random(9), "vlog")
        d = direct(a, Brief(platform="whatsapp", length_s=90, music=False, captions=True, caption_lang="te"))
        types = {i["type"] for i in d["intents"]}
        self.assertNotIn("background_music", types)
        cap = next(i for i in d["intents"] if i["type"] == "auto_captions")
        self.assertEqual(cap["params"]["language"], "te")
        self.assertLessEqual(d["output"]["target_duration_ms"], 30000)   # WhatsApp status cap
        self.assertEqual(d["output"]["aspect"], "9:16")

    def test_compiler_survives_bad_model_output(self):
        a, _ = generate_analysis(random.Random(3), "travel")
        bad = {"output": {"aspect": "9:16", "target_duration_ms": 10000, "preset": "shorts_1080"},
               "intents": [{"id": "op_1", "type": "select_highlights", "params": {"hook": "c99", "clips": ["c99", "c01", "c02", "c03", "c04", "c05"]}},
                           {"id": "op_2", "type": "add_emoji", "params": {"items": [{"clip": "c77", "emoji": "🔥"}]}}]}
        plan, rep = compile_plan(bad, a)
        jsonschema.validate(plan, EDIT_PLAN_SCHEMA)
        self.assertTrue(any("c99" in w for w in rep["warnings"]))

    def test_metrics_on_expert_are_perfect_validity(self):
        a, _ = generate_analysis(random.Random(4), "comedy")
        b = Brief(platform="reels", length_s=30, emoji=True)
        d = direct(a, b)
        m = score_example("noise before " + dump_decision(d) + " after", a, b.to_dict(), d)
        self.assertEqual((m["json_ok"], m["schema_ok"], m["compile_ok"]), (1, 1, 1))
        self.assertEqual(m["asks_obeyed"], m["asks"])
        self.assertIsNone(extract_json("not json"))

    def test_guards_enforce_literal_asks(self):
        from director.guards import apply_guards
        a, _ = generate_analysis(random.Random(21), "vlog")
        d = direct(a, Brief(platform="reels", length_s=30, music=True))
        g, fixes = apply_guards(d, "make it a whatsapp status, no music, captions in telugu", a)
        types = {i["type"] for i in g["intents"]}
        self.assertNotIn("background_music", types)
        self.assertLessEqual(g["output"]["target_duration_ms"], 30000)
        self.assertEqual(next(i for i in g["intents"] if i["type"] == "auto_captions")["params"]["language"], "te")
        self.assertEqual([i["id"] for i in g["intents"]], [f"op_{k + 1}" for k in range(len(g["intents"]))])
        jsonschema.validate(g, DECISION_SCHEMA)

    def test_request_limits_tighten_grammar(self):
        from director.limits import limits_for_request, schema_for_request
        a, _ = generate_analysis(random.Random(11), "vlog")
        short = limits_for_request("make a 15 sec reel", a)
        everything = limits_for_request("keep everything, just clean it up", a)
        self.assertLess(short["clips"], everything["clips"])
        s = schema_for_request("make a 15 sec reel", a)
        sel = next(x for x in s["properties"]["intents"]["items"]["anyOf"] if x["properties"]["type"]["const"] == "select_highlights")
        self.assertEqual(sel["properties"]["params"]["properties"]["clips"]["maxItems"], short["clips"])

    def test_golden_vectors_are_current(self):
        gdir = os.path.join(ROOT, "golden")
        for name in json.load(open(os.path.join(gdir, "index.json"))):
            g = json.load(open(os.path.join(gdir, f"{name}.json"), encoding="utf-8"))
            self.assertEqual([asdict(c) for c in build_clips(g["analysis"])], g["clips"], name)
            self.assertEqual(chatml_prompt(build_messages(g["user_prompt"], g["analysis"], g["current_plan"])), g["prompt_text"], name)
            plan, _ = compile_plan(g["decision"], g["analysis"], project_id=f"proj_{name}")
            self.assertEqual(plan, g["edit_plan"], name)


if __name__ == "__main__":
    unittest.main()
