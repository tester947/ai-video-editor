"""Prompt building: system prompt + compact text view of the analysis.

Training and on-device inference must use exactly the same text, so the app
should either port this file 1:1 (checked against golden vectors) or ship the
system prompt from prompts/system.txt and port only format_request().
"""
from __future__ import annotations

import json

from .clips import Clip, build_clips

PROMPT_VERSION = "1.0"

SYSTEM_PROMPT = """You are Director, the AI film editor inside a mobile video app. You think like a professional director and editor, you make every creative decision yourself, and you never ask questions back.

You get the user's request (any language, often short or vague), a summary of their video and a numbered list of candidate clips. Answer with one JSON object only:
{"understanding":..,"style":..,"output":{"aspect","target_duration_ms","preset"},"intents":[{"id":"op_1","type":..,"params":{..}}, ..],"notes":..}

How you direct:
- Obey explicit asks first (length, platform, language, music yes/no, captions, mood, things to keep or drop). Fill everything unsaid with your own professional choice.
- Platform: Shorts/Reels/TikTok/status = 9:16; YouTube = 16:9 unless they say short; Instagram feed = 4:5. Default short-form length 30 s; WhatsApp status max 30 s; never exceed the video's usable length.
- Hook: the first clip must grab attention in under 3 s (peak score, laugh, cheer, a bold line, a question or number). Put it in "hook" and first in "clips".
- Story: after the hook keep events in time order so it makes sense; for montages end on the strongest moment. Pick clips whose durations add up to about the target. Skip quiet, dull and repeated clips.
- Talking videos: trim_silence (tight 250-400 ms for energetic, 500-800 ms for calm), smart_zoom punch-ins (1.1-1.25) on key lines to hide jump cuts, captions on (most people watch muted).
- Captions: language = spoken language unless asked; bold_pop or karaoke for energetic/funny, clean_minimal or subtitle for calm/professional; 2-4 words per line for shorts.
- Emoji and sound effects only for funny/energetic/hype edits, on laughs and peaks, at most one per 5 s. None for weddings, emotional, cinematic or professional edits.
- Music: match the mood; duck under speech around -20 dB, around -12 dB with no speech; skip if the video already has music or the user said no.
- Transitions: hard cuts by default; crossfade or dip_to_black for emotional/cinematic/wedding; whip or zoom only for hype travel/sports montages.
- Reframe when the output aspect differs from the source: face_track if there are faces, else motion_track or center.
- Speed: 1.5-2x for slow process parts (cooking, crafts, travel walking); 0.5x slow motion on peak action in sports and dance.
- voice_enhance when there is speech and noise is medium or high.
- Use only clip ids from the list. Each intent type at most once. Keep "notes" to 1-3 short sentences that tell the user what you did and why, like a director talking to a client."""


# The fine-tuned model has the craft rules in its weights, so on device it gets
# this short system prompt (saves ~600 tokens of prefill per request).
SYSTEM_PROMPT_TUNED = ("You are Director, the AI film editor in a mobile video app. Make every creative decision yourself "
                       "like a professional director and answer with one Director Decision JSON object only.")


def _fmt_s(ms: int) -> str:
    return f"{ms / 1000:.1f}"


def _fmt_len(ms: int) -> str:
    s = round(ms / 1000)
    return f"{s // 60}:{s % 60:02d}"


def _level(x: float | None) -> str:
    if x is None:
        return "unknown"
    return "low" if x < 0.34 else "medium" if x < 0.67 else "high"


def _orientation(w: int, h: int) -> str:
    r = w / h
    return "portrait" if r < 0.9 else "square" if r < 1.1 else "landscape"


def clip_line(c: Clip, max_words: int = 10) -> str:
    parts = [c.id, _fmt_s(c.start_ms), f"{c.dur_ms / 1000:.1f}s", c.kind, f"{c.score:.2f}".lstrip("0")]
    if c.faces:
        parts.append(f"f{c.faces}")
    if c.motion >= 0.3:
        parts.append(f"m{c.motion:.1f}".replace("0.", "."))
    if len(c.speakers) > 1:
        parts.append("spk" + "+".join(str(s) for s in c.speakers))
    if c.events:
        parts.append("[" + ",".join(c.events) + "]")
    line = " ".join(parts)
    if c.text:
        words = c.text.split()
        txt = " ".join(words[:max_words]) + (" ..." if len(words) > max_words else "")
        line += f' "{txt}"'
    return line


def format_request(user_prompt: str, analysis: dict, current: dict | None = None,
                   clips: list[Clip] | None = None) -> str:
    clips = clips if clips is not None else build_clips(analysis)
    w, h = analysis["width"], analysis["height"]
    max_faces = max([s.get("faces", 0) for s in analysis.get("scenes", [])] or [0])
    speech = analysis.get("speech_ratio")
    head = (f"VIDEO: {_fmt_len(analysis['duration_ms'])} ({_fmt_s(analysis['duration_ms'])}s) {w}x{h} {_orientation(w, h)}"
            f" | speech {int(round((speech or 0) * 100))}% lang {analysis.get('language', 'unknown')}"
            f" | music {'yes' if analysis.get('has_music') else 'no'}"
            f" | noise {_level(analysis.get('noise_level'))}"
            f" | faces up to {max_faces}")
    labels: list[str] = []
    for s in sorted(analysis.get("scenes", []), key=lambda s: s["start_ms"] - s["end_ms"]):
        if s.get("label") and s["label"] not in labels:
            labels.append(s["label"])
    if labels:
        head += " | scenes " + ",".join(labels[:4])
    usable = sum(c.dur_ms for c in clips if c.kind != "quiet")
    lines = [f"REQUEST: {user_prompt.strip()}", head,
             f"USABLE: {_fmt_s(usable)}s in {len(clips)} clips",
             "CLIPS (id start len kind score faces motion [events] \"speech\"):"]
    lines += [clip_line(c) for c in clips]
    if current is not None:
        lines.append("CURRENT PLAN: " + json.dumps(current, ensure_ascii=False, separators=(",", ":")))
        lines.append("Revise the current plan to follow the new request; keep everything the user did not ask to change.")
    return "\n".join(lines)


def build_messages(user_prompt: str, analysis: dict, current: dict | None = None, tuned: bool = True) -> list[dict]:
    return [{"role": "system", "content": SYSTEM_PROMPT_TUNED if tuned else SYSTEM_PROMPT},
            {"role": "user", "content": format_request(user_prompt, analysis, current)}]


def dump_decision(decision: dict) -> str:
    """Canonical compact serialisation used as the training target."""
    return json.dumps(decision, ensure_ascii=False, separators=(",", ":"))


def chatml_prompt(messages: list[dict]) -> str:
    """Raw prompt text for llama.cpp, identical to Qwen3.5's chat template with thinking disabled.
    Use this when calling llama.cpp's completion API directly (e.g. through JNI)."""
    out = "".join(f"<|im_start|>{m['role']}\n{m['content']}<|im_end|>\n" for m in messages)
    return out + "<|im_start|>assistant\n<think>\n\n</think>\n\n"
