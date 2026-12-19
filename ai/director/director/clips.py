"""Candidate clips: the units the director chooses from.

A small on-device model is bad at inventing exact timestamps, so the
deterministic side cuts the video into candidate clips first (snapped to
sentence and scene boundaries) and the model picks clips by id. This file is
the reference implementation; the Kotlin port must produce the same clips for
the golden vectors in ai/director/golden/.
"""
from __future__ import annotations

from dataclasses import dataclass, field

MAX_CLIPS = 30          # hard cap on candidate clips shown to the model
MIN_CLIP_MS = 1500      # shorter pieces are merged into a neighbour
MAX_SPEECH_CLIP_MS = 9000
MAX_VISUAL_CLIP_MS = 4000


@dataclass
class Clip:
    id: str
    start_ms: int
    end_ms: int
    kind: str                      # talk | action | broll | quiet
    score: float = 0.0             # mean highlight score
    motion: float = 0.0
    faces: int = 0
    events: list[str] = field(default_factory=list)
    text: str = ""
    speakers: list[int] = field(default_factory=list)

    @property
    def dur_ms(self) -> int:
        return self.end_ms - self.start_ms


def _overlap(a0: int, a1: int, b0: int, b1: int) -> int:
    return max(0, min(a1, b1) - max(a0, b0))


def _mean_score(highlights: list[dict], s: int, e: int) -> float:
    tot = 0.0
    w = 0
    for h in highlights:
        o = _overlap(s, e, h["start_ms"], h["end_ms"])
        if o:
            tot += h["score"] * o
            w += o
    return round(tot / w, 2) if w else 0.0


class _Scorer:
    """Mean highlight score over any range in O(log n) using prefix sums."""

    def __init__(self, highlights: list[dict]):
        hs = sorted(highlights, key=lambda h: h["start_ms"])
        self.starts = [h["start_ms"] for h in hs]
        self.hs = hs
        self.pre_w = [0]
        self.pre_s = [0.0]
        for h in hs:
            L = h["end_ms"] - h["start_ms"]
            self.pre_w.append(self.pre_w[-1] + L)
            self.pre_s.append(self.pre_s[-1] + h["score"] * L)

    def mean(self, s: int, e: int) -> float:
        import bisect
        hs = self.hs
        if not hs:
            return 0.0
        i = max(0, bisect.bisect_right(self.starts, s) - 1)
        j = bisect.bisect_left(self.starts, e)
        tot = 0.0
        w = 0
        if j - i <= 2:
            for h in hs[i:j]:
                o = _overlap(s, e, h["start_ms"], h["end_ms"])
                tot += h["score"] * o
                w += o
        else:
            for h in (hs[i], hs[j - 1]):
                o = _overlap(s, e, h["start_ms"], h["end_ms"])
                tot += h["score"] * o
                w += o
            tot += self.pre_s[j - 1] - self.pre_s[i + 1]
            w += self.pre_w[j - 1] - self.pre_w[i + 1]
        return round(tot / w, 2) if w else 0.0


def _split_visual(s: int, e: int, cuts: list[int]) -> list[tuple[int, int]]:
    """Split a non-speech range at scene cuts, then into <= MAX_VISUAL_CLIP_MS pieces."""
    points = [s] + [c for c in cuts if s < c < e] + [e]
    out: list[tuple[int, int]] = []
    for a, b in zip(points, points[1:]):
        n = max(1, -(-(b - a) // MAX_VISUAL_CLIP_MS))
        step = (b - a) / n
        for i in range(n):
            out.append((int(a + i * step), int(a + (i + 1) * step) if i < n - 1 else b))
    return out


def build_clips(analysis: dict) -> list[Clip]:
    dur = analysis["duration_ms"]
    transcript = sorted(analysis.get("transcript", []), key=lambda t: t["start_ms"])
    scenes = sorted(analysis.get("scenes", []), key=lambda t: t["start_ms"])
    cuts = [sc["start_ms"] for sc in scenes if sc["start_ms"] > 0]

    # 1. speech units: consecutive transcript segments merged up to MAX_SPEECH_CLIP_MS
    ranges: list[tuple[int, int, str]] = []
    cur: list[dict] = []
    for seg in transcript:
        if cur and (seg["end_ms"] - cur[0]["start_ms"] > MAX_SPEECH_CLIP_MS
                    or seg["start_ms"] - cur[-1]["end_ms"] > 1200):
            ranges.append((cur[0]["start_ms"], cur[-1]["end_ms"], "talk"))
            cur = []
        cur.append(seg)
    if cur:
        ranges.append((cur[0]["start_ms"], cur[-1]["end_ms"], "talk"))

    # 2. gaps between speech become visual units
    full: list[tuple[int, int, str]] = []
    t = 0
    for s, e, k in ranges:
        s = max(s, t)
        if s - t >= 1:
            full += [(a, b, "visual") for a, b in _split_visual(t, s, cuts)]
        if e > s:
            full.append((s, e, k))
            t = e
    if dur - t >= 1:
        full += [(a, b, "visual") for a, b in _split_visual(t, dur, cuts)]

    # 3. merge tiny pieces into the previous one (or next if first)
    merged: list[list] = []
    for s, e, k in full:
        if merged and (e - s < MIN_CLIP_MS or merged[-1][1] - merged[-1][0] < MIN_CLIP_MS):
            merged[-1][1] = e
            if k == "talk":
                merged[-1][2] = "talk"
        else:
            merged.append([s, e, k])

    # 4. enforce the cap by merging the adjacent pair with the lowest combined score
    scorer = _Scorer(analysis["highlights"])

    def score(r):
        return scorer.mean(r[0], r[1])

    while len(merged) > MAX_CLIPS:
        best_i, best_v = 0, 9e9
        for i in range(len(merged) - 1):
            v = score(merged[i]) + score(merged[i + 1]) + (merged[i + 1][1] - merged[i][0]) / 60000.0
            if v < best_v:
                best_i, best_v = i, v
        a, b = merged[best_i], merged[best_i + 1]
        merged[best_i: best_i + 2] = [[a[0], b[1], "talk" if "talk" in (a[2], b[2]) else a[2]]]

    # 5. describe each clip
    events = analysis.get("audio_events", [])
    silences = analysis.get("silences", [])
    clips: list[Clip] = []
    for i, (s, e, k) in enumerate(merged):
        sc_over = [sc for sc in scenes if _overlap(s, e, sc["start_ms"], sc["end_ms"])]
        wsum = sum(_overlap(s, e, sc["start_ms"], sc["end_ms"]) for sc in sc_over) or 1
        motion = round(sum(sc.get("motion", 0) * _overlap(s, e, sc["start_ms"], sc["end_ms"]) for sc in sc_over) / wsum, 1)
        faces = max([sc.get("faces", 0) for sc in sc_over] or [0])
        evs = []
        for ev in events:
            if _overlap(s, e, ev["start_ms"], ev["end_ms"]) and ev["type"] not in evs and ev["type"] != "music":
                evs.append(ev["type"])
        segs = [t for t in transcript if _overlap(s, e, t["start_ms"], t["end_ms"]) > (t["end_ms"] - t["start_ms"]) // 2]
        text = " ".join(t["text"].strip() for t in segs)
        speakers = sorted({t.get("speaker", 0) for t in segs if "speaker" in t})
        if k == "visual":
            silent = sum(_overlap(s, e, x["start_ms"], x["end_ms"]) for x in silences)
            if motion >= 0.6 or any(x in evs for x in ("cheer", "scream", "explosion", "applause", "crowd")):
                k = "action"
            elif silent > (e - s) * 0.6 and motion < 0.3:
                k = "quiet"
            else:
                k = "broll"
        clips.append(Clip(id=f"c{i:02d}", start_ms=s, end_ms=e, kind=k,
                          score=scorer.mean(s, e), motion=motion,
                          faces=faces, events=evs, text=text, speakers=speakers))
    return clips


def clip_map(clips: list[Clip]) -> dict[str, Clip]:
    return {c.id: c for c in clips}
