"""Deterministic compiler: Director Decision + Analysis Index -> Edit Plan.

The model makes the creative choices (which clips, in what order, what look,
what sound). This file turns them into exact, renderable timeline items so the
model never has to do timestamp arithmetic. It also acts as a safety net:
unknown clip ids are dropped and the cut is trimmed to the target length.
The Kotlin port in core/plan/ must match the golden vectors in golden/.
"""
from __future__ import annotations

from .clips import Clip, build_clips, clip_map

MIN_PIECE_MS = 300
LENGTH_TOLERANCE = 1.15


def _intent(decision: dict, t: str) -> dict | None:
    for it in decision.get("intents", []):
        if it.get("type") == t:
            return it
    return None


def _p(it: dict | None) -> dict:
    return (it or {}).get("params", {}) or {}


def resolve_selection(decision: dict, clips: list[Clip]) -> tuple[list[Clip], list[str]]:
    """Return the clips to use (in output order) and a list of warnings."""
    cmap = clip_map(clips)
    warnings: list[str] = []
    sel = _intent(decision, "select_highlights")
    if sel is None:
        chosen = [c for c in clips if c.kind != "quiet"] or clips
    else:
        ids = []
        hook = _p(sel).get("hook")
        if hook in cmap:
            ids.append(hook)
        for cid in _p(sel).get("clips", []):
            if cid not in cmap:
                warnings.append(f"unknown clip {cid} dropped")
            elif cid not in ids:
                ids.append(cid)
        chosen = [cmap[i] for i in ids] or [c for c in clips if c.kind != "quiet"] or clips

    speed = _intent(decision, "speed")
    factors = {cid: _p(speed).get("factor", 1.0) for cid in _p(speed).get("clips", [])}

    def out_len(cs):
        return sum(c.dur_ms / factors.get(c.id, 1.0) for c in cs)

    target = decision.get("output", {}).get("target_duration_ms")
    if target and out_len(chosen) > target * LENGTH_TOLERANCE and len(chosen) > 1:
        # drop the weakest non-hook clips until we fit
        keep = list(chosen)
        while len(keep) > 1 and out_len(keep) > target * LENGTH_TOLERANCE:
            victim = min(keep[1:], key=lambda c: (c.score, -c.start_ms))
            keep.remove(victim)
            warnings.append(f"{victim.id} dropped to fit target length")
        chosen = keep
    return chosen, warnings


def _cut_silences(c: Clip, silences: list[dict], min_ms: int, pad: int) -> list[tuple[int, int]]:
    pieces = [(c.start_ms, c.end_ms)]
    for s in sorted(silences, key=lambda x: x["start_ms"]):
        if s["end_ms"] - s["start_ms"] < min_ms:
            continue
        a, b = s["start_ms"] + pad, s["end_ms"] - pad
        if b <= a:
            continue
        nxt = []
        for p0, p1 in pieces:
            if b <= p0 or a >= p1:
                nxt.append((p0, p1))
                continue
            if a - p0 >= MIN_PIECE_MS:
                nxt.append((p0, a))
            if p1 - b >= MIN_PIECE_MS:
                nxt.append((b, p1))
        pieces = nxt
    return pieces or [(c.start_ms, c.end_ms)]


def _caption_lines(analysis: dict, src0: int, src1: int, out0: int, speed: float, max_words: int):
    """Spread each transcript segment's words evenly over its time, keep the words inside
    [src0, src1) and group them into lines of max_words."""
    lines = []
    for seg in analysis.get("transcript", []):
        if seg["end_ms"] <= src0 or seg["start_ms"] >= src1:
            continue
        words = seg["text"].split()
        if not words:
            continue
        step = (seg["end_ms"] - seg["start_ms"]) / len(words)
        timed = [(w, int(seg["start_ms"] + i * step), int(seg["start_ms"] + (i + 1) * step)) for i, w in enumerate(words)]
        timed = [t for t in timed if src0 <= (t[1] + t[2]) // 2 < src1]
        for i in range(0, len(timed), max_words):
            grp = timed[i:i + max_words]
            a = max(grp[0][1], src0)
            b = min(grp[-1][2], src1)
            if b - a < 150:
                continue
            lines.append((" ".join(g[0] for g in grp), out0 + int((a - src0) / speed), out0 + int((b - src0) / speed)))
    return lines


def compile_plan(decision: dict, analysis: dict, project_id: str = "proj_local") -> tuple[dict, dict]:
    clips = build_clips(analysis)
    chosen, warnings = resolve_selection(decision, clips)

    ts = _intent(decision, "trim_silence")
    zoom = _intent(decision, "smart_zoom")
    speed = _intent(decision, "speed")
    trans = _intent(decision, "transitions")
    caps = _intent(decision, "auto_captions")
    emoji = _intent(decision, "add_emoji")
    sfx = _intent(decision, "add_sound_effect")
    music = _intent(decision, "background_music")
    filt = _intent(decision, "filter")
    refr = _intent(decision, "reframe")
    voice = _intent(decision, "voice_enhance")

    zoom_ids = set(_p(zoom).get("clips", []))
    speed_ids = set(_p(speed).get("clips", []))
    factor = float(_p(speed).get("factor", 1.0))

    video_items, caption_items = [], []
    clip_out_start: dict[str, int] = {}
    piece_map: dict[str, list[tuple[int, int, int, float]]] = {}   # clip -> (src0, src1, out0, speed)
    t = 0
    n = 0
    for c in chosen:
        if ts and c.kind == "talk":
            pieces = _cut_silences(c, analysis.get("silences", []), int(_p(ts).get("min_silence_ms", 400)),
                                   int(_p(ts).get("padding_ms", 120)))
        else:
            pieces = [(c.start_ms, c.end_ms)]
        sp = factor if c.id in speed_ids else 1.0
        clip_out_start[c.id] = t
        for k, (a, b) in enumerate(pieces):
            length = int((b - a) / sp)
            item = {"id": f"v{n}", "from_op": (_intent(decision, "select_highlights") or {}).get("id", "auto"),
                    "src_in_ms": a, "src_out_ms": b, "start_ms": t, "end_ms": t + length,
                    "confidence": round(min(1.0, 0.5 + c.score / 2), 2),
                    "reason": f"{c.id} {c.kind} score {c.score:.2f}" + (" hook" if c is chosen[0] else "")}
            effects = []
            if c.id in zoom_ids and k % 2 == 0:
                sc = float(_p(zoom).get("scale", 1.15))
                effects.append({"type": "zoom", "from": sc, "to": sc, "anchor": _p(zoom).get("anchor", "face"),
                                "from_op": zoom["id"]})
            if sp != 1.0:
                effects.append({"type": "speed", "from": sp, "to": sp, "from_op": speed["id"]})
            if effects:
                item["effects"] = effects
            video_items.append(item)
            piece_map.setdefault(c.id, []).append((a, b, t, sp))
            if caps:
                mw = int(_p(caps).get("max_words", 3))
                for j, (txt, s0, s1) in enumerate(_caption_lines(analysis, a, b, t, sp, mw)):
                    caption_items.append({"id": f"cap{len(caption_items)}", "from_op": caps["id"], "start_ms": s0,
                                          "end_ms": s1, "text": txt,
                                          "style": f"{_p(caps).get('style', 'bold_pop')}|{_p(caps).get('position', 'bottom')}"
                                                   f"|{_p(caps).get('language', 'en')}"
                                                   f"|{'kw' if _p(caps).get('highlight_keywords') else 'plain'}"})
            t += length
            n += 1
    total = t

    def at_clip(cid: str, prefer_event: tuple[str, ...] = ()) -> int | None:
        """Output time for a moment in clip cid: the first matching audio event if it survived the cut."""
        if cid not in piece_map:
            return None
        for ev in analysis.get("audio_events", []):
            if ev["type"] in prefer_event:
                for a, b, o, sp in piece_map[cid]:
                    if a <= ev["start_ms"] < b:
                        return o + int((ev["start_ms"] - a) / sp)
        return piece_map[cid][0][2] + 200

    tracks = [{"id": "video", "kind": "video", "items": video_items}]
    if caption_items:
        tracks.append({"id": "captions", "kind": "caption", "items": caption_items})
    if emoji:
        items = []
        for k, e in enumerate(_p(emoji).get("items", [])):
            s0 = at_clip(e.get("clip"), ("laughter", "cheer", "gasp", "scream", "applause"))
            if s0 is None:
                warnings.append(f"emoji on unused clip {e.get('clip')} dropped")
                continue
            items.append({"id": f"st{k}", "from_op": emoji["id"], "start_ms": s0, "end_ms": min(total, s0 + 1500),
                          "asset_id": f"emoji:{e['emoji']}", "text": e["emoji"], "style": "pop_in"})
        if items:
            tracks.append({"id": "stickers", "kind": "sticker", "items": items})
    if sfx:
        items = []
        for k, e in enumerate(_p(sfx).get("items", [])):
            boundary = e.get("sfx") in ("whoosh", "swoosh_up", "record_scratch", "camera_shutter")
            s0 = clip_out_start.get(e.get("clip")) if boundary else at_clip(e.get("clip"), ("laughter", "cheer", "applause", "explosion"))
            if s0 is None:
                warnings.append(f"sfx on unused clip {e.get('clip')} dropped")
                continue
            s0 = max(0, s0 - (150 if boundary else 0))
            items.append({"id": f"sfx{k}", "from_op": sfx["id"], "start_ms": s0, "end_ms": min(total, s0 + 800),
                          "asset_id": f"sfx:{e['sfx']}"})
        if items:
            tracks.append({"id": "sfx", "kind": "sfx", "items": items})
    if music and total:
        mp = _p(music)
        tracks.append({"id": "music", "kind": "music", "items": [{
            "id": "mus0", "from_op": music["id"], "start_ms": 0, "end_ms": total,
            "asset_id": f"music:{mp.get('mood', 'upbeat')}",
            "style": f"volume_db={mp.get('volume_db', -20)};duck={'1' if mp.get('duck_under_speech', True) else '0'};fade_out_ms=1500"}]})
    if voice and total:
        vp = _p(voice)
        tracks.append({"id": "voice", "kind": "voice", "items": [{
            "id": "vox0", "from_op": voice["id"], "start_ms": 0, "end_ms": total,
            "style": f"denoise={vp.get('denoise', 0.5)};loudness_lufs={vp.get('loudness_lufs', -14)}"}]})
    fx = []
    if filt and total:
        fx.append({"id": "fx_filter", "from_op": filt["id"], "start_ms": 0, "end_ms": total,
                   "style": f"filter:{_p(filt).get('look', 'natural')};intensity={_p(filt).get('intensity', 0.5)}"})
    src_ar = analysis["width"] / analysis["height"]
    out_aspect = decision.get("output", {}).get("aspect", "9:16")
    aw, ah = (int(x) for x in out_aspect.split(":"))
    if refr and total and abs(src_ar - aw / ah) > 0.05:
        fx.append({"id": "fx_reframe", "from_op": refr["id"], "start_ms": 0, "end_ms": total,
                   "style": f"reframe:{_p(refr).get('mode', 'center')};aspect={out_aspect}"})
    if trans and _p(trans).get("style", "cut") != "cut":
        d = int(_p(trans).get("duration_ms", 300))
        for k, it in enumerate(video_items[1:]):
            prev = video_items[k]
            # only between different source clips, never inside a silence-trimmed clip
            if prev["reason"].split()[0] != it["reason"].split()[0]:
                fx.append({"id": f"fx_tr{k}", "from_op": trans["id"], "start_ms": max(0, it["start_ms"] - d // 2),
                           "end_ms": min(total, it["start_ms"] + d // 2), "style": f"transition:{_p(trans)['style']}"})
    if fx:
        tracks.append({"id": "effects", "kind": "effect", "items": fx})

    out = dict(decision.get("output", {}))
    plan = {
        "schema_version": "1.0",
        "project_id": project_id,
        "source": {"media_id": analysis["media_id"], "duration_ms": analysis["duration_ms"],
                   "width": analysis["width"], "height": analysis["height"]},
        "output": {k: out[k] for k in ("aspect", "target_duration_ms", "preset") if k in out},
        "intents": [{"id": it["id"], "type": it["type"], "params": it.get("params", {})} for it in decision.get("intents", [])],
        "tracks": tracks,
        "locks": [],
    }
    report = {"duration_ms": total, "clips_used": [c.id for c in chosen], "warnings": warnings}
    return plan, report
