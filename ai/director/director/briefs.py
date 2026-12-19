"""User briefs and how people actually type them.

A Brief is the structured meaning of a request. The dataset samples a brief,
renders it as messy natural language (English, Hinglish, Telugu-English,
terse, typos, emojis), and the expert director decides from the brief. The
model only ever sees the text, so it learns to read intent from real phrasing.
"""
from __future__ import annotations

import random
from dataclasses import dataclass, field, asdict, replace

PLATFORMS = ["shorts", "reels", "tiktok", "youtube", "whatsapp", "instagram_feed"]
MOODS = ["funny", "emotional", "cinematic", "energetic", "calm", "hype", "aesthetic", "professional"]
LOOKS = ["warm", "cool", "vintage", "black_white", "vibrant", "cinematic", "moody", "pastel", "bright_clean"]
MUSIC_MOODS = ["upbeat", "chill", "epic", "emotional", "lofi", "romantic", "hype", "devotional", "funny", "suspense"]
FOCUS = ["funny", "action", "key_points", "emotional", "intro", "ending"]
LANGS = {"en": "English", "hi": "Hindi", "te": "Telugu"}
GENRE_WORDS = {"vlog": "vlog", "podcast": "podcast", "tutorial": "tutorial", "cooking": "cooking video", "gaming": "gameplay",
               "travel": "travel video", "wedding": "wedding video", "sports": "match video", "dance": "dance video",
               "comedy": "comedy skit", "review": "review video", "speech": "speech", "family": "birthday video", "concert": "concert video"}


@dataclass
class Brief:
    platform: str | None = None
    length_s: int | None = None
    mood: str | None = None
    captions: bool | None = None
    caption_lang: str | None = None
    music: bool | None = None
    music_mood: str | None = None
    emoji: bool | None = None
    sfx: bool | None = None
    remove_silence: bool | None = None
    focus: str | None = None
    slowmo: bool = False
    speedup: bool = False
    look: str | None = None
    smooth_transitions: bool | None = None
    zoom: bool | None = None
    genre_hint: str | None = None
    keep_all: bool = False
    vague: str | None = None
    extra: dict = field(default_factory=dict)

    def to_dict(self):
        return {k: v for k, v in asdict(self).items()
                if v is not None and v != {} and not (k in ("slowmo", "speedup", "keep_all") and v is False)}


def sample_brief(rng: random.Random, genre: str, lang: str) -> Brief:
    b = Brief()
    r = rng.random()
    if r < 0.12:                                    # very vague
        b.vague = rng.choice(["viral", "professional", "nice", "best", "edit", "short"])
        if rng.random() < 0.3:
            b.platform = rng.choice(PLATFORMS)
        return b
    if r < 0.17:
        b.keep_all = True
        b.remove_silence = rng.random() < 0.7
        b.captions = rng.choice([None, True, True])
        return b
    if rng.random() < 0.6:
        b.platform = rng.choices(PLATFORMS, weights=[25, 25, 12, 15, 12, 8])[0]
    if rng.random() < 0.55:
        b.length_s = rng.choice([10, 15, 15, 20, 30, 30, 30, 45, 60, 60, 90, 120, 180])
    if rng.random() < 0.45:
        b.mood = rng.choice(MOODS)
    if rng.random() < 0.4:
        b.captions = rng.random() < 0.85
        if b.captions and rng.random() < 0.45:
            b.caption_lang = rng.choice(["en", "hi", "te"])
    if rng.random() < 0.4:
        b.music = rng.random() < 0.75
        if b.music and rng.random() < 0.5:
            b.music_mood = rng.choice(MUSIC_MOODS)
    if rng.random() < 0.18:
        b.emoji = rng.random() < 0.75
    if rng.random() < 0.12:
        b.sfx = rng.random() < 0.75
    if rng.random() < 0.2:
        b.remove_silence = True
    if rng.random() < 0.3:
        b.focus = rng.choice(FOCUS)
    if genre in ("sports", "dance", "family") and rng.random() < 0.2:
        b.slowmo = True
    if genre in ("cooking", "travel", "tutorial") and rng.random() < 0.15:
        b.speedup = True
    if rng.random() < 0.15:
        b.look = rng.choice(LOOKS)
    if rng.random() < 0.08:
        b.smooth_transitions = rng.random() < 0.7
    if rng.random() < 0.08:
        b.zoom = rng.random() < 0.7
    if rng.random() < 0.3:
        b.genre_hint = genre
    return b


REVISIONS = ["shorter", "longer", "no_music", "add_music", "music_mood", "captions_lang", "no_captions", "more_fun",
             "calmer", "no_emoji", "platform", "look", "slowmo", "funny_focus", "keep_intro"]


def sample_revision(rng: random.Random, b: Brief) -> tuple[Brief, str]:
    kind = rng.choice(REVISIONS)
    nb = replace(b, extra={})
    if kind == "shorter":
        nb.length_s = max(10, int((b.length_s or 30) * rng.choice([0.5, 0.5, 0.66])))
    elif kind == "longer":
        nb.length_s = int((b.length_s or 30) * rng.choice([1.5, 2]))
    elif kind == "no_music":
        nb.music = False
    elif kind == "add_music":
        nb.music = True
    elif kind == "music_mood":
        nb.music, nb.music_mood = True, rng.choice(MUSIC_MOODS)
    elif kind == "captions_lang":
        nb.captions, nb.caption_lang = True, rng.choice(["en", "hi", "te"])
    elif kind == "no_captions":
        nb.captions = False
    elif kind == "more_fun":
        nb.mood, nb.emoji, nb.sfx = "funny", True, True
    elif kind == "calmer":
        nb.mood, nb.emoji, nb.sfx = "calm", False, False
    elif kind == "no_emoji":
        nb.emoji, nb.sfx = False, False
    elif kind == "platform":
        nb.platform = rng.choice([p for p in PLATFORMS if p != b.platform])
    elif kind == "look":
        nb.look = rng.choice(LOOKS)
    elif kind == "slowmo":
        nb.slowmo = True
    elif kind == "funny_focus":
        nb.focus = "funny"
    elif kind == "keep_intro":
        nb.focus = "intro"
    nb.vague = None
    nb.keep_all = False
    return nb, kind


# ---------------------------------------------------------------- rendering
def _typo(rng, s: str) -> str:
    if len(s) < 8 or rng.random() > 0.25:
        return s
    i = rng.randrange(1, len(s) - 2)
    op = rng.random()
    if op < 0.4:
        return s[:i] + s[i + 1] + s[i] + s[i + 2:]
    if op < 0.7:
        return s[:i] + s[i + 1:]
    return s[:i] + s[i] + s[i:]


def _len_phrase(rng, s: int, style: str) -> str:
    if s >= 60 and s % 60 == 0 and rng.random() < 0.6:
        m = s // 60
        return {"hi": f"{m} minute ka", "te": f"{m} minute", }.get(style, rng.choice([f"{m} minute", f"{m} min", f"{m}-minute"]))
    if style == "hi":
        return rng.choice([f"{s} sec ka", f"{s} second ka", f"{s}s ka"])
    if style == "te":
        return rng.choice([f"{s} seconds", f"{s} sec"])
    return rng.choice([f"{s} second", f"{s} sec", f"{s}s", f"{s}-second"])


PLAT_EN = {"shorts": ["YouTube Short", "short", "yt shorts"], "reels": ["Instagram Reel", "reel", "insta reel"],
           "tiktok": ["TikTok", "tiktok"], "youtube": ["YouTube video", "youtube"], "whatsapp": ["WhatsApp status", "status"],
           "instagram_feed": ["Instagram post", "insta feed post"]}
MOOD_EN = {"funny": ["funny", "hilarious", "comedy style"], "emotional": ["emotional", "touching", "heart touching"],
           "cinematic": ["cinematic", "movie-like", "filmy"], "energetic": ["energetic", "fast paced", "high energy"],
           "calm": ["calm", "relaxing", "chill"], "hype": ["hype", "crazy hype", "mass"], "aesthetic": ["aesthetic", "dreamy"],
           "professional": ["professional", "clean and professional", "corporate"]}
LOOK_EN = {"warm": "warm", "cool": "cool blue", "vintage": "vintage", "black_white": "black and white", "vibrant": "vibrant colourful",
           "cinematic": "cinematic colour grade", "moody": "dark moody", "pastel": "soft pastel", "bright_clean": "bright clean"}
FOCUS_EN = {"funny": ["keep the funny parts", "only the funniest moments", "focus on the jokes"],
            "action": ["only the action", "best action moments", "keep the exciting parts"],
            "key_points": ["just the main points", "only the important parts", "keep the key tips"],
            "emotional": ["focus on the emotional moments", "keep the touching parts"],
            "intro": ["keep my intro", "start with the beginning", "don't cut the intro"],
            "ending": ["keep the ending", "end with the last part"]}
VAGUE_EN = {"viral": ["make it viral", "make this go viral 🔥", "viral edit pls"], "professional": ["edit this professionally", "make it look pro"],
            "nice": ["make it nice", "make it look good", "make something cool"], "best": ["best parts only", "give me the highlights"],
            "edit": ["edit this", "edit my video", "do your magic"], "short": ["make a short", "cut it short"]}


def render_en(rng, b: Brief) -> str:
    if b.vague:
        s = rng.choice(VAGUE_EN[b.vague])
        if b.platform:
            s += " for " + rng.choice(PLAT_EN[b.platform])
        return s
    if b.keep_all:
        s = rng.choice(["just clean it up and keep everything", "don't cut anything, just polish it", "keep the whole video but make it better"])
        if b.remove_silence:
            s += rng.choice([", remove the pauses", ", cut out the ums and silences", " and remove dead air"])
        if b.captions:
            s += rng.choice([", add subtitles", " with captions"])
        return s
    parts = []
    what = rng.choice(PLAT_EN[b.platform]) if b.platform else rng.choice(["video", "edit", "clip", "short video"])
    head = rng.choice(["make a", "make this a", "turn this into a", "create a", "can you make a", "i want a", "edit this into a"])
    adj = []
    if b.length_s:
        adj.append(_len_phrase(rng, b.length_s, "en"))
    if b.mood:
        adj.append(rng.choice(MOOD_EN[b.mood]))
    s = f"{head} {' '.join(adj)} {what}".replace("  ", " ")
    if b.genre_hint:
        s += rng.choice([f" from my {GENRE_WORDS[b.genre_hint]}", f" out of this {GENRE_WORDS[b.genre_hint]}"])
    parts.append(s)
    if b.focus:
        parts.append(rng.choice(FOCUS_EN[b.focus]))
    if b.captions is True:
        lang = f" in {LANGS[b.caption_lang]}" if b.caption_lang else ""
        parts.append(rng.choice([f"add captions{lang}", f"with subtitles{lang}", f"put {LANGS.get(b.caption_lang, '').lower()} text on screen".replace("put  ", "put ")]))
    elif b.captions is False:
        parts.append(rng.choice(["no captions", "no subtitles please", "don't add text"]))
    if b.music is True:
        m = b.music_mood
        parts.append(rng.choice([f"add {m} music" if m else "add some music", f"with {m} background music" if m else "with background music",
                                 f"put a {m} song" if m else "put a nice song"]))
    elif b.music is False:
        parts.append(rng.choice(["no music", "don't add music", "keep the original audio only"]))
    if b.emoji is True:
        parts.append(rng.choice(["add emojis", "some emojis would be nice", "throw in emojis 😂"]))
    elif b.emoji is False:
        parts.append(rng.choice(["no emojis", "no stickers"]))
    if b.sfx is True:
        parts.append(rng.choice(["add sound effects", "some sfx", "add whoosh sounds"]))
    elif b.sfx is False:
        parts.append("no sound effects")
    if b.remove_silence:
        parts.append(rng.choice(["remove the silences", "cut the pauses", "remove ums and dead air", "make it tight"]))
    if b.slowmo:
        parts.append(rng.choice(["slow motion on the best moment", "add slowmo", "slow-mo the peak"]))
    if b.speedup:
        parts.append(rng.choice(["speed up the boring parts", "fast forward the slow bits", "timelapse the long parts"]))
    if b.look:
        parts.append(rng.choice([f"{LOOK_EN[b.look]} filter", f"give it a {LOOK_EN[b.look]} look", f"{LOOK_EN[b.look]} colours"]))
    if b.smooth_transitions is True:
        parts.append(rng.choice(["smooth transitions", "add transitions", "fade between clips"]))
    elif b.smooth_transitions is False:
        parts.append(rng.choice(["just hard cuts", "no fancy transitions"]))
    if b.zoom is True:
        parts.append(rng.choice(["add zoom effects", "zoom in on important parts", "some punch-in zooms"]))
    elif b.zoom is False:
        parts.append("no zooms")
    head, rest = parts[0], parts[1:]
    rng.shuffle(rest)
    sep = rng.choice([", ", ". ", " and ", ", "])
    text = head + (sep + sep.join(rest) if rest else "")
    if rng.random() < 0.3:
        text = text.capitalize()
    if rng.random() < 0.15:
        text += rng.choice([" pls", " please", " 🙏", " thanks", "!"])
    return text


HI_PLAT = {"shorts": "short", "reels": "reel", "tiktok": "tiktok video", "youtube": "youtube video", "whatsapp": "status", "instagram_feed": "insta post"}
HI_MOOD = {"funny": "funny", "emotional": "emotional", "cinematic": "cinematic", "energetic": "energetic", "calm": "calm",
           "hype": "mass", "aesthetic": "aesthetic", "professional": "professional"}
TE_PLAT = HI_PLAT


def render_hinglish(rng, b: Brief) -> str:
    if b.vague:
        return rng.choice(["isko viral bana do", "ekdum mast edit karo", "accha sa edit kar do", "best part nikalo", "professional edit chahiye"])
    if b.keep_all:
        return rng.choice(["kuch mat kaato, bas clean kar do", "pura video rakho bas silence hata do", "sab rakho, thoda polish karo"])
    parts = []
    adj = " ".join(x for x in [_len_phrase(rng, b.length_s, "hi") if b.length_s else "", HI_MOOD.get(b.mood, "")] if x)
    what = HI_PLAT.get(b.platform, "video")
    parts.append(rng.choice([f"isko {adj} {what} bana do", f"ek {adj} {what} banao", f"{adj} {what} chahiye"]).replace("  ", " "))
    if b.focus == "funny":
        parts.append("funny parts rakhna")
    elif b.focus == "action":
        parts.append("sirf action wale parts")
    elif b.focus == "key_points":
        parts.append("sirf important baatein rakho")
    elif b.focus == "emotional":
        parts.append("emotional moments rakhna")
    elif b.focus == "intro":
        parts.append("intro mat kaatna")
    elif b.focus == "ending":
        parts.append("ending zaroor rakhna")
    if b.captions is True:
        parts.append(f"{LANGS[b.caption_lang]} captions daalo" if b.caption_lang else "captions daalo")
    elif b.captions is False:
        parts.append("captions mat daalna")
    if b.music is True:
        parts.append(f"{b.music_mood} gaana lagao" if b.music_mood else "background music daalo")
    elif b.music is False:
        parts.append("music nahi chahiye")
    if b.emoji is True:
        parts.append("emoji lagao")
    elif b.emoji is False:
        parts.append("emoji nahi")
    if b.sfx is True:
        parts.append("sound effects bhi")
    if b.remove_silence:
        parts.append("beech ke pause hata do")
    if b.slowmo:
        parts.append("best moment pe slow motion")
    if b.speedup:
        parts.append("boring part fast kar do")
    if b.look:
        parts.append(f"{LOOK_EN[b.look]} filter lagao")
    if b.smooth_transitions:
        parts.append("smooth transitions")
    if b.zoom:
        parts.append("zoom effect daalo")
    return ", ".join(parts)


def render_tenglish(rng, b: Brief) -> str:
    if b.vague:
        return rng.choice(["idi viral cheyyi", "manchi ga edit cheyyi", "best parts matrame", "professional ga cheyyi"])
    if b.keep_all:
        return rng.choice(["emi cut cheyyakandi, clean cheyyi chalu", "full video unchu, silence teeseyyi"])
    parts = []
    adj = " ".join(x for x in [_len_phrase(rng, b.length_s, "te") if b.length_s else "", HI_MOOD.get(b.mood, "")] if x)
    what = TE_PLAT.get(b.platform, "video")
    parts.append(rng.choice([f"ee video ni {adj} {what} ga cheyyi", f"{adj} {what} cheyyandi", f"naaku {adj} {what} kavali"]).replace("  ", " "))
    if b.focus == "funny":
        parts.append("funny parts unchandi")
    elif b.focus == "action":
        parts.append("action parts matrame")
    elif b.focus == "key_points":
        parts.append("important points matrame")
    elif b.focus == "intro":
        parts.append("intro cut cheyyakandi")
    if b.captions is True:
        parts.append(f"{LANGS[b.caption_lang]} captions pettandi" if b.caption_lang else "captions pettu")
    elif b.captions is False:
        parts.append("captions vaddu")
    if b.music is True:
        parts.append(f"{b.music_mood} song pettu" if b.music_mood else "music add cheyyi")
    elif b.music is False:
        parts.append("music vaddu")
    if b.emoji is True:
        parts.append("emojis pettu")
    if b.remove_silence:
        parts.append("gaps teeseyyi")
    if b.slowmo:
        parts.append("slow motion pettu")
    if b.look:
        parts.append(f"{LOOK_EN[b.look]} filter")
    return ", ".join(parts)


def render(rng: random.Random, b: Brief, video_lang: str) -> str:
    weights = [70, 20, 10]
    if video_lang == "hi":
        weights = [50, 45, 5]
    elif video_lang == "te":
        weights = [50, 10, 40]
    style = rng.choices(["en", "hi", "te"], weights=weights)[0]
    text = {"en": render_en, "hi": render_hinglish, "te": render_tenglish}[style](rng, b)
    if rng.random() < 0.35:
        text = text.lower()
    text = " ".join(_typo(rng, w) if rng.random() < 0.06 else w for w in text.split())
    return text


REV_TEXT = {
    "shorter": ["make it shorter", "too long, cut it to {n} seconds", "{n} sec only", "chhota karo, {n} second"],
    "longer": ["make it longer", "make it {n} seconds", "thoda lamba karo", "extend it to {n}s"],
    "no_music": ["remove the music", "no music please", "music hatao", "music teeseyyi"],
    "add_music": ["add some music", "background music daalo", "it needs music"],
    "music_mood": ["change the music to {m}", "use {m} music instead", "{m} song lagao"],
    "captions_lang": ["captions in {l}", "change subtitles to {l}", "{l} captions daalo", "{l} lo captions pettu"],
    "no_captions": ["remove the captions", "no subtitles", "captions hatao"],
    "more_fun": ["make it funnier", "more fun, add emojis and sounds", "aur funny banao"],
    "calmer": ["make it calmer", "too much, tone it down", "less effects, more calm"],
    "no_emoji": ["remove the emojis", "no stickers or sound effects", "emoji hatao"],
    "platform": ["make it for {p}", "actually I need it for {p}", "{p} ke liye banao"],
    "look": ["give it a {f} look", "change filter to {f}", "{f} filter lagao"],
    "slowmo": ["add slow motion on the best part", "slowmo on the peak moment"],
    "funny_focus": ["only keep the funny parts", "sirf funny parts rakho"],
    "keep_intro": ["keep the intro", "don't cut my intro", "intro wapas daalo"],
}


def render_revision(rng: random.Random, kind: str, nb: Brief) -> str:
    t = rng.choice(REV_TEXT[kind])
    plat = {"shorts": "YouTube Shorts", "reels": "Instagram Reels", "tiktok": "TikTok", "youtube": "YouTube",
            "whatsapp": "WhatsApp status", "instagram_feed": "Instagram feed"}
    return t.format(n=nb.length_s, m=nb.music_mood, l=LANGS.get(nb.caption_lang or "en"), p=plat.get(nb.platform or "reels"),
                    f=LOOK_EN.get(nb.look or "warm"))
