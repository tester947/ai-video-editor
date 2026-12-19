"""The expert director: a rule system that writes professional Director Decisions.

This is the teacher the small model is distilled from. Every rule here is a
craft rule a working short-form / YouTube editor follows (hook in the first
3 s, story order, pacing by mood, captions for muted viewing, restraint with
effects, music ducking, reframing to faces, ...). The model learns to apply
them from free-form requests in any language; the rules themselves can be
improved here and the dataset regenerated.
"""
from __future__ import annotations

import re
import zlib

from .briefs import Brief
from .clips import Clip, build_clips
from .compiler import compile_plan

PLATFORM = {
    "shorts": ("9:16", "shorts_1080", 30, 180, "YouTube Short"),
    "reels": ("9:16", "reels_1080", 30, 180, "Reel"),
    "tiktok": ("9:16", "shorts_1080", 30, 180, "TikTok"),
    "youtube": ("16:9", "youtube_1080", None, 1200, "YouTube video"),
    "whatsapp": ("9:16", "whatsapp_720", 30, 30, "WhatsApp status"),
    "instagram_feed": ("4:5", "custom", 30, 60, "Instagram post"),
}
MONTAGE = {"travel", "sports", "dance", "concert", "family", "wedding"}
TALKY = {"vlog", "podcast", "tutorial", "review", "speech", "comedy", "cooking", "gaming"}
NO_FUN = {"wedding", "speech"}
DEFAULT_STYLE = {"vlog": "energetic", "podcast": "informative", "tutorial": "informative", "cooking": "aesthetic",
                 "gaming": "hype", "travel": "cinematic", "wedding": "emotional", "sports": "hype", "dance": "energetic",
                 "comedy": "funny", "review": "informative", "speech": "emotional", "family": "emotional", "concert": "hype"}
MOOD_TO_STYLE = {"funny": "funny", "emotional": "emotional", "cinematic": "cinematic", "energetic": "energetic", "calm": "calm",
                 "hype": "hype", "aesthetic": "aesthetic", "professional": "professional"}
HOOK_WORDS = re.compile(r"[?!]|\d|never|secret|best|worst|crazy|believe|mistake|no way|clutch|won|million|crore|surprise|"
                        r"first|unbelievable|stop|why|how|यकीन|प्रतिशत|नमस्ते|నమ్మరు|శాతం", re.I)
EMO_WORDS = re.compile(r"love|promise|heart|happiest|hero|family|cry|cried|smil|thank|प्यार|धन्यवाद|ధన్యవాదాలు", re.I)
CONTENT_WORD = {"vlog": "vlog", "podcast": "podcast", "tutorial": "tutorial", "cooking": "cooking video", "gaming": "gameplay video",
                "travel": "travel video", "wedding": "wedding video", "sports": "sports video", "dance": "dance video",
                "comedy": "comedy skit", "review": "review", "speech": "talk", "family": "family video", "concert": "concert video"}
LANG_NAME = {"en": "English", "hi": "Hindi", "te": "Telugu"}


def _h(s: str) -> int:
    return zlib.crc32(s.encode())


def _fmt_t(ms: int) -> str:
    s = ms // 1000
    return f"{s // 60}:{s % 60:02d}"


# ---------------------------------------------------------------- understanding the footage
def infer_content(analysis: dict, brief: Brief) -> str:
    if brief.genre_hint:
        return brief.genre_hint
    speech = analysis.get("speech_ratio", 0) or 0
    music = analysis.get("has_music", False)
    scenes = analysis.get("scenes", [])
    faces = max([s.get("faces", 0) for s in scenes] or [0])
    motion = sum(s.get("motion", 0) * (s["end_ms"] - s["start_ms"]) for s in scenes) / max(1, analysis["duration_ms"])
    evs = {e["type"] for e in analysis.get("audio_events", [])}
    lab_w: dict[str, int] = {}
    for s in scenes:
        if s.get("label"):
            lab_w[s["label"]] = lab_w.get(s["label"], 0) + s["end_ms"] - s["start_ms"]
    lab = max(lab_w, key=lab_w.get) if lab_w else ""
    if lab in ("food", "kitchen"):
        return "cooking"
    if lab == "screen":
        return "gaming" if motion >= 0.4 or evs & {"explosion", "scream"} else "tutorial"
    if lab in ("field", "court"):
        return "sports"
    if lab in ("beach", "mountain"):
        return "travel"
    if lab == "hall":
        return "wedding"
    if lab == "crowd":
        return "concert"
    if lab == "stage":
        if music and speech < 0.2:
            return "concert" if motion >= 0.4 or "cheer" in evs else "dance"
        return "speech" if speech >= 0.6 else "wedding"
    if lab == "studio":
        if speech >= 0.6:
            return "podcast"
        return "dance"
    if lab in ("desk", "hands"):
        return "review" if speech >= 0.65 else "tutorial"
    if lab == "home":
        return "family"
    if lab in ("room", "indoor"):
        return "comedy" if faces >= 2 and "laughter" in evs else "vlog"
    if lab in ("street", "cafe", "car"):
        return "vlog" if speech >= 0.3 else "travel"
    # outdoor / unknown
    if music and speech < 0.1 and motion >= 0.55:
        return "dance"
    if motion >= 0.6 and evs & {"cheer", "crowd"}:
        return "sports"
    if faces >= 2 and "applause" in evs and music:
        return "wedding"
    if speech >= 0.5:
        return "vlog"
    return "travel"


def hookiness(c: Clip) -> float:
    v = c.score
    if c.text and HOOK_WORDS.search(c.text):
        v += 0.2
    if set(c.events) & {"laughter", "cheer", "scream", "explosion", "applause", "gasp"}:
        v += 0.2
    if c.kind == "quiet":
        v -= 1
    if c.dur_ms < 1500:
        v -= 0.1
    return v


def _est_len(c: Clip, analysis: dict, trim: bool, factor: float = 1.0) -> float:
    d = c.dur_ms
    if trim and c.kind == "talk":
        sil = 0
        for s in analysis.get("silences", []):
            o = max(0, min(c.end_ms, s["end_ms"]) - max(c.start_ms, s["start_ms"]))
            if s["end_ms"] - s["start_ms"] >= 400:
                sil += max(0, o - 240)
        d -= sil
    return d / factor


# ---------------------------------------------------------------- the director
def direct(analysis: dict, brief: Brief, clips: list[Clip] | None = None) -> dict:
    clips = clips if clips is not None else build_clips(analysis)
    content = infer_content(analysis, brief)
    lang = analysis.get("language", "none")
    speech = analysis.get("speech_ratio", 0) or 0
    src_w, src_h = analysis["width"], analysis["height"]
    src_ar = src_w / src_h
    usable_clips = [c for c in clips if c.kind != "quiet"] or clips
    notes: list[str] = []
    asks: list[str] = []

    # --- style
    style = MOOD_TO_STYLE.get(brief.mood or "", None)
    if style is None:
        style = DEFAULT_STYLE[content]
        if content == "family" and any("laughter" in c.events for c in clips):
            style = "funny"
        if brief.vague == "viral" and style in ("informative", "calm", "aesthetic"):
            style = "energetic"
        if brief.vague == "professional" and style in ("funny", "hype", "energetic"):
            style = "professional" if content in ("review", "tutorial", "podcast", "speech") else style

    funny_ok = content not in NO_FUN and style in ("funny", "hype", "energetic")
    trim = (brief.remove_silence is True) or (speech >= 0.3 and content in TALKY and brief.remove_silence is not False)

    # --- output format and length
    if brief.platform:
        aspect, preset, default_len, cap_len, plat_name = PLATFORM[brief.platform]
    else:
        plat_name = ""
        long_form = brief.keep_all or (brief.length_s or 0) >= 120 or \
            (brief.vague in ("professional", "nice", "edit") and src_ar > 1.1 and analysis["duration_ms"] > 120000)
        if long_form:
            aspect = "16:9" if src_ar > 1.1 else "9:16" if src_ar < 0.9 else "1:1"
            preset = "youtube_1080" if aspect == "16:9" else "custom" if aspect == "1:1" else "shorts_1080"
            default_len, cap_len = None, 1200
        else:
            aspect, preset, default_len, cap_len = "9:16", "shorts_1080", 30, 180
    usable_ms = int(sum(_est_len(c, analysis, trim) for c in usable_clips))
    if brief.keep_all:
        target = usable_ms
    elif brief.length_s:
        target = brief.length_s * 1000
    elif default_len:
        target = default_len * 1000
    else:
        target = int(min(max(30000, usable_ms * 0.5), 300000))
    if target > cap_len * 1000:
        notes.append(f"{plat_name or 'This format'} allows up to {cap_len} s, so I kept it to that.")
        target = cap_len * 1000
    if target > usable_ms:
        if brief.length_s and not brief.keep_all:
            notes.append(f"Your video only has about {round(usable_ms / 1000)} s of usable footage, so the cut is that long.")
        target = max(1000, usable_ms)
    target = max(1000, int(round(target / 1000.0)) * 1000)

    # --- speed decisions that affect selection length
    slowmo = brief.slowmo or (content in ("sports", "dance") and style in ("hype", "energetic", "cinematic")
                               and brief.speedup is False and target >= 15000)
    # --- clip scoring
    def value(c: Clip) -> float:
        v = c.score
        if brief.focus == "funny" and ("laughter" in c.events):
            v += 0.4
        if brief.focus == "action":
            v += 0.3 * c.motion + (0.25 if set(c.events) & {"cheer", "scream", "explosion", "crowd"} else 0) - (0.2 if c.kind == "talk" else 0)
        if brief.focus == "key_points":
            v += (0.15 if c.kind == "talk" else -0.2) + (0.15 if c.text and HOOK_WORDS.search(c.text) else 0)
        if brief.focus == "emotional" or style == "emotional":
            v += (0.2 if c.text and EMO_WORDS.search(c.text) else 0) + (0.1 if "applause" in c.events else 0)
        if c.kind == "quiet":
            v -= 1
        if c.dur_ms < 1500:
            v -= 0.05
        return v

    # funny focus: also keep the setup right before a laugh
    setup_bonus: set[str] = set()
    if brief.focus == "funny" or style == "funny":
        for i, c in enumerate(clips):
            if "laughter" in c.events and i > 0 and clips[i - 1].kind == "talk":
                setup_bonus.add(clips[i - 1].id)

    if brief.keep_all:
        chosen = list(usable_clips)
        hook = chosen[0]
    else:
        cands = sorted(usable_clips, key=lambda c: (-(value(c) + (0.15 if c.id in setup_bonus else 0)), c.start_ms))
        if brief.focus == "intro":
            hook = usable_clips[0]
            asks.append("kept your intro")
        else:
            hook = max(usable_clips, key=lambda c: (hookiness(c) + (0.3 if brief.focus == "funny" and "laughter" in c.events else 0)
                                                    + (0.3 * c.motion if brief.focus == "action" else 0), -c.start_ms))
        chosen = [hook]
        total = _est_len(hook, analysis, trim)
        must_end = None
        if brief.focus == "ending":
            must_end = usable_clips[-1]
            if must_end is not hook:
                chosen.append(must_end)
                total += _est_len(must_end, analysis, trim)
            asks.append("kept your ending")
        for c in cands:
            if total >= target * 0.95:
                break
            if c in chosen:
                continue
            L = _est_len(c, analysis, trim)
            if total + L > target * 1.1 and total >= target * 0.6:
                continue
            chosen.append(c)
            total += L
        rest = sorted([c for c in chosen if c is not hook and c is not must_end], key=lambda c: c.start_ms)
        if content in MONTAGE and style in ("hype", "energetic", "cinematic", "emotional") and len(rest) >= 3:
            finale = max(rest, key=value)
            rest.remove(finale)
            rest.append(finale)
        chosen = [hook] + rest + ([must_end] if must_end is not None and must_end is not hook else [])

    chosen_ids = [c.id for c in chosen]
    talk_share = sum(c.dur_ms for c in chosen if c.kind == "talk") / max(1, sum(c.dur_ms for c in chosen))
    sel_faces = max([c.faces for c in chosen] or [0])

    intents: list[dict] = []

    def add(t, params):
        intents.append({"id": f"op_{len(intents) + 1}", "type": t, "params": params})

    add("select_highlights", {"hook": hook.id, "clips": chosen_ids[:40]})

    if trim and talk_share >= 0.3:
        tight = style in ("energetic", "funny", "hype") or brief.vague == "viral" or brief.remove_silence
        mn = 300 if tight else 450 if style in ("informative", "professional") else 650
        add("trim_silence", {"min_silence_ms": mn, "padding_ms": 100 if mn == 300 else 140 if mn == 450 else 180})

    aw, ah = (int(x) for x in aspect.split(":"))
    if abs(src_ar - aw / ah) > 0.05:
        mean_motion = sum(c.motion for c in chosen) / max(1, len(chosen))
        add("reframe", {"mode": "face_track" if sel_faces >= 1 else "motion_track" if mean_motion >= 0.5 else "center"})

    # speed
    speed_note = ""
    if slowmo:
        action = [c for c in chosen if c.kind != "talk"]
        if action:
            peak = max(action, key=lambda c: (c.motion + (0.3 if set(c.events) & {"cheer", "crowd", "scream", "explosion"} else 0) + c.score, -c.start_ms))
            add("speed", {"clips": [peak.id], "factor": 0.5})
            speed_note = f"slow motion on the peak moment at {_fmt_t(peak.start_ms)}"
        elif brief.slowmo:
            notes.append("I skipped slow motion because the best moments are people talking.")
    elif brief.speedup:
        slow = [c for c in chosen if c.kind in ("broll", "action") and c is not hook and c.dur_ms >= 2500]
        slow = sorted(slow, key=lambda c: (c.score, c.start_ms))[:3]
        if slow:
            add("speed", {"clips": sorted([c.id for c in slow]), "factor": 2.0})
            speed_note = "the slow process parts sped up 2x"
        else:
            notes.append("There were no slow non-talking parts worth speeding up, so I left the speed alone.")

    # zoom
    if brief.zoom is not False:
        talk_clips = [c for c in chosen if c.kind == "talk"]
        want = brief.zoom is True or (talk_clips and style not in ("calm", "cinematic", "aesthetic") and (trim or len(talk_clips) >= 2))
        if want:
            pool = talk_clips or [c for c in chosen if c.kind == "action"] or chosen
            n = max(1, min(len(pool), round(target / 8000), 20))
            picks = sorted(pool, key=lambda c: (-hookiness(c), c.start_ms))[:n]
            scale = 1.2 if style in ("energetic", "funny", "hype") else 1.12 if style in ("informative", "professional") else 1.1
            anchor = "face" if any(c.faces for c in picks) else "object" if not talk_clips else "center"
            add("smart_zoom", {"clips": sorted(c.id for c in picks), "scale": scale, "anchor": anchor})

    # transitions
    tr = None
    if brief.smooth_transitions is True:
        tr = ("dip_to_black", 600) if style == "emotional" else ("crossfade", 400)
    elif brief.smooth_transitions is False:
        tr = ("cut", 0)
    elif style in ("emotional", "cinematic", "aesthetic", "calm") and content in MONTAGE | {"cooking"}:
        tr = ("dip_to_black", 600) if content == "wedding" and style == "emotional" else ("crossfade", 500)
    elif style in ("hype", "energetic") and content in ("travel", "sports", "dance", "concert"):
        tr = ("whip", 250) if content in ("travel", "dance") else ("zoom", 250)
    if tr:
        add("transitions", {"style": tr[0], "duration_ms": tr[1]})

    # colour
    look = None
    if brief.look:
        look = (brief.look, 1.0 if brief.look == "black_white" else 0.6)
    else:
        look = {"cinematic": ("cinematic", 0.5), "emotional": ("warm", 0.4), "aesthetic": ("pastel", 0.45),
                "hype": ("vibrant", 0.5), "energetic": ("vibrant", 0.35), "calm": ("warm", 0.3), "funny": ("vibrant", 0.3),
                "professional": ("bright_clean", 0.3), "informative": None}.get(style)
        if content == "cooking" and style not in ("cinematic",):
            look = ("warm", 0.4)
        if content == "travel" and style in ("energetic", "hype"):
            look = ("vibrant", 0.45)
    if look:
        add("filter", {"look": look[0], "intensity": look[1]})

    # captions
    cap_on = brief.captions if brief.captions is not None else (lang not in ("none", None) and speech >= 0.25
                                                                and content not in ("dance", "concert") and talk_share >= 0.25)
    cap_style = None
    if cap_on:
        cap_lang = brief.caption_lang or (lang if lang in LANG_NAME else "en")
        cap_style = {"hype": "bold_pop", "funny": "bold_pop", "energetic": "karaoke", "informative": "clean_minimal",
                     "professional": "subtitle", "calm": "clean_minimal", "emotional": "subtitle", "cinematic": "subtitle",
                     "aesthetic": "typewriter"}[style]
        vertical = aspect in ("9:16", "4:5")
        pos = ("center" if cap_style in ("bold_pop", "karaoke") else "lower_third") if vertical else "bottom"
        mw = (3 if cap_style in ("bold_pop", "karaoke") else 4 if cap_style in ("clean_minimal", "typewriter") else 5) if vertical else 7
        add("auto_captions", {"style": cap_style, "position": pos, "language": cap_lang, "max_words": mw,
                              "highlight_keywords": cap_style in ("bold_pop", "karaoke")})
        if brief.caption_lang and lang in LANG_NAME and brief.caption_lang != lang:
            asks.append(f"{LANG_NAME[brief.caption_lang]} captions translated from {LANG_NAME[lang]}")

    # emoji
    emoji_items = []
    if brief.emoji is True or (brief.emoji is None and funny_ok and style in ("funny", "hype") or
                               (brief.emoji is None and style == "energetic" and content in ("vlog", "comedy", "family"))):
        cap = max(1, min(12, target // 5000))
        table = {"laughter": ["😂", "🤣", "😅"], "cheer": ["🔥", "🙌", "🎉"], "scream": ["😱", "🤯"], "explosion": ["🤯", "💥"],
                 "applause": ["👏", "🙌"], "gasp": ["😱", "👀"], "crowd": ["🔥", "🙌"]}
        for c in chosen:
            ev = next((e for e in c.events if e in table), None)
            if ev:
                opts = [x for x in table[ev] if x != "💥"]
                emoji_items.append({"clip": c.id, "emoji": opts[_h(c.id) % len(opts)]})
            elif c.text and "?" in c.text:
                emoji_items.append({"clip": c.id, "emoji": ["👀", "🤔"][_h(c.id) % 2]})
            if len(emoji_items) >= cap:
                break
        if not emoji_items and brief.emoji is True:
            for c in sorted(chosen, key=lambda c: -c.score)[:cap]:
                emoji_items.append({"clip": c.id, "emoji": ["🔥", "✨", "💯", "😎"][_h(c.id) % 4]})
        if emoji_items:
            emoji_items.sort(key=lambda e: chosen_ids.index(e["clip"]))
            add("add_emoji", {"items": emoji_items})

    # sound effects
    if brief.sfx is True or (brief.sfx is None and funny_ok and style in ("funny", "hype") and brief.emoji is not False):
        cap = max(1, min(12, target // 6000))
        items = []
        if len(chosen) > 1:
            items.append({"clip": chosen[1].id, "sfx": "whoosh"})
        for c in chosen:
            if len(items) >= cap:
                break
            if "laughter" in c.events and style == "funny":
                items.append({"clip": c.id, "sfx": "pop"})
            elif set(c.events) & {"cheer", "explosion", "scream"} and style == "hype":
                items.append({"clip": c.id, "sfx": "bass_drop" if "explosion" in c.events else "boom"})
        if not items:
            items.append({"clip": hook.id, "sfx": "pop" if style == "funny" else "whoosh"})
        seen = set()
        items = [i for i in items if not (i["clip"] in seen or seen.add(i["clip"]))][:cap]
        items.sort(key=lambda e: chosen_ids.index(e["clip"]))
        add("add_sound_effect", {"items": items})

    # music
    has_music = analysis.get("has_music", False)
    music_on = brief.music
    if music_on is None:
        if has_music:
            music_on = False
        elif content in ("podcast", "speech", "tutorial", "review"):
            music_on = style in ("emotional", "hype", "energetic") or (brief.platform in ("shorts", "reels", "tiktok") and style != "professional")
        else:
            music_on = True
    mood = None
    if music_on:
        mood = brief.music_mood or {"funny": "funny", "energetic": "upbeat", "hype": "hype", "cinematic": "epic",
                                    "emotional": "romantic" if content == "wedding" else "emotional", "calm": "chill",
                                    "aesthetic": "lofi", "informative": "lofi", "professional": "corporate"}[style]
        speechy = talk_share >= 0.3
        vol = (-24 if has_music else -22 if style in ("calm", "informative", "professional") else -20) if speechy else (-18 if has_music else -12)
        if content in ("sports", "concert") and not speechy:
            vol = -16
        add("background_music", {"mood": mood, "volume_db": vol, "duck_under_speech": speechy})
    elif brief.music is None and has_music:
        notes.append("Kept your original soundtrack instead of adding music.")

    # voice
    noise = analysis.get("noise_level", 0) or 0
    if talk_share >= 0.3 and noise >= 0.34:
        add("voice_enhance", {"denoise": 0.7 if noise >= 0.67 else 0.45, "loudness_lufs": -14})

    decision = {"understanding": "", "style": style,
                "output": {"aspect": aspect, "target_duration_ms": target, "preset": preset},
                "intents": intents, "notes": ""}

    # --- words for the user
    _, report = compile_plan(decision, analysis)
    out_s = max(1, round(report["duration_ms"] / 1000))
    what = (f"{target // 1000} s " if not brief.keep_all else "") + (plat_name or ("YouTube cut" if aspect == "16:9" else "vertical short"))
    u = [f"{what} from a {CONTENT_WORD[content]}, {style} style"]
    if brief.focus:
        u.append({"funny": "funniest moments", "action": "best action", "key_points": "key points only", "emotional": "emotional moments",
                  "intro": "keep the intro", "ending": "keep the ending"}[brief.focus])
    if brief.keep_all:
        u = [f"Clean up the whole {CONTENT_WORD[content]} as a {aspect} video"]
    if cap_on and brief.captions:
        u.append(f"{LANG_NAME.get(brief.caption_lang or lang, 'English')} captions")
    if brief.music is False:
        u.append("no music")
    elif brief.music and brief.music_mood:
        u.append(f"{brief.music_mood} music")
    if brief.look:
        u.append(f"{brief.look.replace('_', ' ')} look")
    decision["understanding"] = ", ".join(u)[:160]

    hook_desc = _describe_hook(hook)
    n = [f"I open on {hook_desc} at {_fmt_t(hook.start_ms)} to hook viewers in the first seconds, then {len(chosen) - 1} more moments "
         f"{'in story order' if content not in MONTAGE else 'building to the strongest shot'} for about {out_s} s."
         if not brief.keep_all and len(chosen) > 1 else
         f"I kept the whole video ({out_s} s) and only polished it." if brief.keep_all else
         f"I built it around {hook_desc} at {_fmt_t(hook.start_ms)}, about {out_s} s."]
    extras = []
    if any(i["type"] == "trim_silence" for i in intents):
        extras.append("tight silence cuts" if style in ("energetic", "funny", "hype") else "dead air removed")
    if any(i["type"] == "smart_zoom" for i in intents):
        extras.append("punch-in zooms on the key lines")
    if speed_note:
        extras.append(speed_note)
    if cap_on:
        extras.append(f"{cap_style.replace('_', ' ')} captions because most people watch muted" if not brief.captions else f"{cap_style.replace('_', ' ')} captions")
    if emoji_items:
        extras.append("emojis on the reactions")
    if music_on:
        extras.append(f"{mood} music{' ducked under the voice' if talk_share >= 0.3 else ''}")
    if extras:
        n.append(("Added " + ", ".join(extras[:-1]) + (" and " if len(extras) > 1 else "") + extras[-1] + ".").replace("Added tight", "Added tight"))
    n += notes[:1]
    text = " ".join(n)
    if len(text) > 320:
        text = " ".join(n[:2])[:317].rsplit(" ", 1)[0] + "..."
    decision["notes"] = text
    return decision


def _describe_hook(c: Clip) -> str:
    if "laughter" in c.events:
        return "the big laugh"
    if set(c.events) & {"cheer", "crowd"}:
        return "the crowd going wild"
    if "scream" in c.events or "explosion" in c.events:
        return "the most intense moment"
    if "applause" in c.events:
        return "the applause moment"
    if c.text:
        words = c.text.split()
        return 'the line "' + " ".join(words[:6]) + ('..."' if len(words) > 6 else '"')
    if c.kind == "action":
        return "the most exciting shot"
    return "the strongest shot"
