"""Synthetic Analysis Index generator.

Produces realistic-looking analysis data for many kinds of phone videos
(vlogs, podcasts, tutorials, cooking, gaming, travel, weddings, sports, dance,
comedy, reviews, speeches, family moments, concerts) in English, Hindi and
Telugu, so the director can be trained without collecting user videos.
Real analysis output from the app can be mixed in later with the same schema.
"""
from __future__ import annotations

import random

# ---------------------------------------------------------------- phrase banks
EN = {
    "vlog": {
        "open": ["hey guys welcome back to my channel", "good morning everyone", "so today is a really big day",
                 "okay we just landed and I'm so tired", "what's up everybody it's me again"],
        "body": ["so we decided to try this new place downtown", "honestly I did not expect it to be this busy",
                 "let me show you what I got", "this is the view from my room", "my friend was supposed to come but she cancelled",
                 "we've been walking for like two hours", "I'm gonna be real with you", "the weather today is perfect",
                 "this is my third coffee today", "we're heading to the market now", "look at this little cafe",
                 "I've been planning this for months", "okay so here's the thing", "the line was crazy long"],
        "hook": ["you will not believe what just happened!", "this is the best thing I've ever eaten!",
                 "wait, is that really ten thousand rupees?", "why did nobody tell me about this place?",
                 "I almost missed my flight because of this!", "this changed my whole trip!"],
        "funny": ["and then I fell right into the pool", "he literally ate my whole plate", "the waiter thought I was the chef",
                  "my mom called in the middle of it", "I walked into the glass door again"],
        "close": ["that's it for today", "don't forget to like and subscribe", "see you in the next one", "comment below what you think"],
    },
    "podcast": {
        "open": ["welcome back to the show", "today we have a very special guest", "so let's get straight into it"],
        "body": ["that's a really interesting point", "I think a lot of people get this wrong", "when I started my business",
                 "the first two years were really hard", "what would you tell your younger self", "let's talk about money",
                 "I used to work twelve hours a day", "consistency is everything", "that's exactly what happened to me",
                 "most people quit right before it works", "can you explain that a bit more"],
        "hook": ["I lost everything at twenty five!", "nobody talks about this but it's the real secret!",
                 "ninety percent of people make this mistake!", "would you take one crore or this?",
                 "that one decision made me a millionaire!"],
        "funny": ["I literally cried in the parking lot", "my dad still thinks I'm unemployed", "we got kicked out of the meeting"],
        "close": ["where can people find you", "thank you so much for coming", "that's all for this episode"],
    },
    "tutorial": {
        "open": ["in this video I'll show you how to do it", "this is a quick tutorial", "let's get started"],
        "body": ["first open the settings menu", "now click on this button here", "make sure you select the right option",
                 "step two is to connect the cable", "this part is important", "you can see it's working now",
                 "if you get an error just restart it", "now we cut along this line", "apply a thin layer like this",
                 "wait for about five minutes", "repeat the same on the other side", "and that's step three done"],
        "hook": ["this one trick saves you two hours!", "stop doing it the wrong way!", "why is nobody using this setting?",
                 "it takes only three steps!", "the result is unbelievable!"],
        "funny": ["yes I messed it up the first time", "don't do what I just did"],
        "close": ["and that's how you do it", "let me know if this helped", "see you in the next tutorial"],
    },
    "cooking": {
        "open": ["today we're making my mom's recipe", "welcome to my kitchen", "this is a super easy recipe"],
        "body": ["first add two spoons of oil", "now add the onions and stir", "let it cook for ten minutes",
                 "add a pinch of salt", "the secret is fresh ginger", "keep the flame on medium", "now add the tomatoes",
                 "mix everything really well", "smell that, it's amazing", "cover it and wait", "garnish with coriander"],
        "hook": ["this is the best biryani you'll ever make!", "only five ingredients!", "ready in fifteen minutes!",
                 "look at that cheese pull!", "my family finished it in two minutes!"],
        "funny": ["I burnt the first batch", "the cat wanted some too"],
        "close": ["and it's ready", "try it and tell me", "serve it hot"],
    },
    "gaming": {
        "open": ["what's up gamers", "we're back with another match", "let's drop in"],
        "body": ["there's someone on the roof", "I need ammo", "rotate rotate rotate", "he's one shot", "where is my team",
                 "okay we're in the final circle", "let me heal real quick", "this zone is terrible", "push him now"],
        "hook": ["no way, did that just happen?!", "one versus four clutch!", "that's the craziest shot ever!",
                 "we actually won!", "how did he survive that?!"],
        "funny": ["I fell off the cliff again", "my teammate is so bad", "bro was just dancing"],
        "close": ["GG guys", "drop a like if you enjoyed", "see you next stream"],
    },
    "travel": {
        "open": ["we just arrived in Goa", "this is day one of our trip", "welcome to the mountains"],
        "body": ["the water is so clear", "this hotel is amazing", "we took a boat to the island", "the sunset here is unreal",
                 "the street food is incredible", "we hiked for three hours", "look at these colours"],
        "hook": ["this view is worth every rupee!", "best sunrise of my life!", "this beach is completely empty!"],
        "funny": ["the monkey stole my sunglasses", "we got completely lost"],
        "close": ["what a trip", "until next time"],
    },
    "wedding": {
        "open": ["we are gathered here today", "thank you all for being here"],
        "body": ["from the first day I met you", "you make me a better person", "I promise to always stand by you",
                 "our families came together", "I can't stop smiling", "this is the happiest day of my life",
                 "my brother has always been my hero", "to the bride and groom"],
        "hook": ["I knew she was the one from day one!", "and now you may kiss the bride!", "I love you more than anything!"],
        "funny": ["he was late to our first date", "the uncle started dancing first"],
        "close": ["let's raise a toast", "cheers to the couple"],
    },
    "review": {
        "open": ["I've been using this phone for two weeks", "today we're reviewing the new earbuds", "unboxing time"],
        "body": ["the build quality is really solid", "battery lasts about a day and a half", "the camera is good in daylight",
                 "low light is a bit noisy", "the price is fourteen thousand", "the display is bright", "charging takes forty minutes",
                 "here is a sample photo", "the sound is clear but bass is weak"],
        "hook": ["is this the best phone under fifteen thousand?", "don't buy it before watching this!", "this surprised me!"],
        "funny": ["I dropped it twice already", "my dog chewed the box"],
        "close": ["final verdict, it's worth it", "link is in the description", "would you buy this?"],
    },
    "speech": {
        "open": ["good evening everyone", "thank you for having me"],
        "body": ["when I was young I had nothing", "every failure taught me something", "you have to believe in yourself",
                 "discipline beats motivation", "nobody is coming to save you", "start before you're ready",
                 "the people around you matter", "work in silence"],
        "hook": ["your excuses are lying to you!", "one day or day one, you decide!", "I failed forty times before I succeeded!"],
        "funny": ["my teacher said I would never make it", "I didn't even have shoes"],
        "close": ["go out there and do it", "thank you"],
    },
    "comedy": {
        "open": ["bro you won't believe this", "so my roommate"],
        "body": ["why are you wearing my shirt", "mom is coming hide everything", "that's not what I said",
                 "who ate the last samosa", "I was just asking", "you said you were at the library"],
        "hook": ["wait you did what?!", "that's my wallet!", "why is the cake on the floor?!"],
        "funny": ["and then he slipped on the banana", "she called him by her ex's name", "the dog took the remote"],
        "close": ["never again", "tag your roommate"],
    },
    "family": {
        "open": ["say hi to the camera", "it's his first birthday"],
        "body": ["blow the candles", "look at grandma", "who wants cake", "come here baby", "everybody sing"],
        "hook": ["she just took her first steps!", "he said papa!", "surprise!"],
        "funny": ["the cake went all over his face", "grandpa fell asleep again"],
        "close": ["happy birthday", "we love you"],
    },
}
EN["sports"] = {"open": ["here we go", "final over"], "body": ["he needs six off the last ball", "great pass", "what a save",
                "the crowd is on its feet", "come on boys"], "hook": ["what a goal!", "he's out!", "six! into the stands!"],
                "funny": ["the umpire fell over"], "close": ["what a match"]}
EN["dance"] = {"open": ["one two three four"], "body": ["again from the top"], "hook": ["let's go!"], "funny": ["I missed the step"], "close": ["that's the routine"]}
EN["concert"] = {"open": ["make some noise"], "body": ["sing along with me", "this one's for you"], "hook": ["are you ready?!"], "funny": ["I forgot the lyrics"], "close": ["good night Hyderabad"]}

HI = {
    "open": ["नमस्ते दोस्तों, स्वागत है मेरे चैनल पर", "आज का दिन बहुत खास है", "तो चलिए शुरू करते हैं"],
    "body": ["हम आज बाज़ार जा रहे हैं", "यह जगह बहुत सुंदर है", "सबसे पहले दो चम्मच तेल डालिए", "मैंने यह फोन दो हफ्ते इस्तेमाल किया",
             "मेहनत का कोई विकल्प नहीं है", "यहाँ का खाना बहुत स्वादिष्ट है", "अब इसको अच्छे से मिलाइए", "भीड़ बहुत ज़्यादा थी",
             "मेरे दोस्त ने कहा था", "यह हिस्सा बहुत ज़रूरी है", "मौसम आज बहुत अच्छा है"],
    "hook": ["आप यकीन नहीं करेंगे क्या हुआ!", "सिर्फ़ पाँच मिनट में तैयार!", "यह गलती नब्बे प्रतिशत लोग करते हैं!", "ऐसा पहले कभी नहीं देखा!"],
    "funny": ["और फिर मैं पानी में गिर गया", "मम्मी ने बीच में फोन कर दिया", "बंदर मेरा चश्मा ले गया"],
    "close": ["वीडियो पसंद आए तो लाइक करें", "मिलते हैं अगली वीडियो में", "धन्यवाद"],
}
TE = {
    "open": ["అందరికీ నమస్కారం, మా ఛానెల్‌కి స్వాగతం", "ఈ రోజు చాలా స్పెషల్ డే", "సరే మొదలుపెడదాం"],
    "body": ["మనం ఇప్పుడు మార్కెట్‌కి వెళ్తున్నాం", "ఈ ప్లేస్ చాలా బాగుంది", "ముందుగా రెండు స్పూన్ల నూనె వేయండి", "ఈ ఫోన్ రెండు వారాలు వాడాను",
             "కష్టపడితేనే ఫలితం వస్తుంది", "ఇక్కడ ఫుడ్ చాలా టేస్టీగా ఉంది", "ఇప్పుడు బాగా కలపండి", "ఈ స్టెప్ చాలా ముఖ్యం", "వాతావరణం చాలా బాగుంది"],
    "hook": ["ఏం జరిగిందో మీరు నమ్మరు!", "కేవలం ఐదు నిమిషాల్లో రెడీ!", "ఇలాంటిది ఎప్పుడూ చూడలేదు!", "ఇది తొంభై శాతం మంది చేసే తప్పు!"],
    "funny": ["అప్పుడు నేను నీళ్లలో పడిపోయాను", "కోతి నా కళ్లజోడు తీసుకెళ్లింది"],
    "close": ["వీడియో నచ్చితే లైక్ చేయండి", "నెక్స్ట్ వీడియోలో కలుద్దాం", "ధన్యవాదాలు"],
}

# ---------------------------------------------------------------- genre specs
# dur: seconds range; speech: speech ratio range; faces; music prob; shot: scene length range (s);
# motion: base motion range; labels
GENRES = {
    "vlog":     dict(dur=(45, 420), speech=(0.55, 0.85), faces=(1, 2), music=0.15, shot=(6, 30), motion=(0.1, 0.5), labels=["indoor", "street", "cafe", "car"]),
    "podcast":  dict(dur=(120, 900), speech=(0.8, 0.95), faces=(2, 2), music=0.05, shot=(10, 60), motion=(0.0, 0.15), labels=["studio"]),
    "tutorial": dict(dur=(60, 600), speech=(0.6, 0.85), faces=(0, 1), music=0.1, shot=(10, 45), motion=(0.05, 0.3), labels=["screen", "desk", "hands"]),
    "cooking":  dict(dur=(90, 600), speech=(0.35, 0.65), faces=(0, 1), music=0.25, shot=(5, 25), motion=(0.1, 0.35), labels=["food", "kitchen"]),
    "gaming":   dict(dur=(60, 900), speech=(0.4, 0.75), faces=(0, 1), music=0.3, shot=(15, 90), motion=(0.4, 0.9), labels=["screen"]),
    "travel":   dict(dur=(30, 300), speech=(0.05, 0.4), faces=(0, 2), music=0.45, shot=(2, 8), motion=(0.2, 0.7), labels=["beach", "mountain", "street", "outdoor"]),
    "wedding":  dict(dur=(60, 600), speech=(0.2, 0.5), faces=(2, 8), music=0.7, shot=(3, 15), motion=(0.1, 0.5), labels=["stage", "outdoor", "hall"]),
    "sports":   dict(dur=(30, 300), speech=(0.0, 0.25), faces=(0, 6), music=0.1, shot=(3, 15), motion=(0.5, 0.95), labels=["field", "court", "outdoor"]),
    "dance":    dict(dur=(15, 120), speech=(0.0, 0.08), faces=(1, 5), music=1.0, shot=(4, 30), motion=(0.6, 0.95), labels=["studio", "stage", "outdoor"]),
    "comedy":   dict(dur=(30, 240), speech=(0.6, 0.85), faces=(2, 3), music=0.1, shot=(3, 12), motion=(0.2, 0.6), labels=["indoor", "room"]),
    "review":   dict(dur=(90, 720), speech=(0.7, 0.9), faces=(0, 1), music=0.15, shot=(5, 25), motion=(0.05, 0.25), labels=["desk", "hands"]),
    "speech":   dict(dur=(60, 900), speech=(0.75, 0.92), faces=(1, 1), music=0.05, shot=(20, 120), motion=(0.0, 0.2), labels=["stage"]),
    "family":   dict(dur=(20, 240), speech=(0.2, 0.55), faces=(1, 6), music=0.2, shot=(3, 20), motion=(0.2, 0.6), labels=["home", "outdoor"]),
    "concert":  dict(dur=(30, 400), speech=(0.0, 0.15), faces=(1, 10), music=1.0, shot=(5, 40), motion=(0.4, 0.9), labels=["stage", "crowd"]),
}
GENRE_WEIGHTS = {"vlog": 14, "podcast": 8, "tutorial": 8, "cooking": 8, "gaming": 7, "travel": 9, "wedding": 6, "sports": 6,
                 "dance": 6, "comedy": 7, "review": 7, "speech": 5, "family": 6, "concert": 3}
RESOLUTIONS = [(1920, 1080), (1080, 1920), (1280, 720), (720, 1280), (3840, 2160), (1080, 1080), (2160, 3840)]


def _line(rng: random.Random, genre: str, lang: str, kind: str) -> str:
    if lang == "hi":
        return rng.choice(HI[kind])
    if lang == "te":
        return rng.choice(TE[kind])
    bank = EN.get(genre, EN["vlog"])
    return rng.choice(bank.get(kind) or EN["vlog"][kind])


def generate_analysis(rng: random.Random, genre: str | None = None, media_id: str | None = None) -> tuple[dict, dict]:
    """Return (analysis, meta). meta holds hidden facts (genre) for dataset bookkeeping only;
    the director must decide from the analysis alone."""
    genre = genre or rng.choices(list(GENRE_WEIGHTS), weights=list(GENRE_WEIGHTS.values()))[0]
    g = GENRES[genre]
    dur_s = rng.uniform(*g["dur"])
    if rng.random() < 0.5:                      # many phone videos are short
        dur_s = rng.uniform(g["dur"][0], min(g["dur"][1], g["dur"][0] * 3))
    dur = int(dur_s * 1000)
    w, h = rng.choice(RESOLUTIONS)
    if genre in ("podcast", "gaming", "tutorial") and rng.random() < 0.7:
        w, h = rng.choice([(1920, 1080), (1280, 720), (3840, 2160)])
    speech_target = rng.uniform(*g["speech"])
    lang = "none"
    if speech_target > 0.1:
        lang = rng.choices(["en", "hi", "te"], weights=[60, 25, 15])[0]
    has_music = rng.random() < g["music"]
    noise = round(min(1.0, max(0.0, rng.gauss(0.3 if genre not in ("sports", "concert", "wedding", "family") else 0.6, 0.18))), 2)

    # scenes
    scenes = []
    t = 0
    lo_f, hi_f = g["faces"]
    while t < dur:
        L = int(rng.uniform(*g["shot"]) * 1000)
        e = min(dur, t + L)
        if dur - e < 1500:
            e = dur
        scenes.append({"start_ms": t, "end_ms": e, "motion": round(rng.uniform(*g["motion"]), 2),
                       "faces": rng.randint(lo_f, hi_f) if hi_f else 0, "label": rng.choice(g["labels"])})
        t = e

    # transcript
    transcript, silences, events = [], [], []
    hook_times, funny_times = [], []
    if lang != "none":
        t = rng.randint(200, 2500)
        n = 0
        speakers = 2 if genre in ("podcast", "comedy") else 1
        while t < dur - 1500:
            if rng.random() > speech_target and n > 0:      # non-speech stretch
                gap = int(rng.uniform(1.5, 9) * 1000)
                if not has_music:
                    silences.append({"start_ms": t, "end_ms": min(dur, t + gap)})
                t += gap
                continue
            r = rng.random()
            if n == 0:
                kind = "open"
            elif t > dur * 0.9:
                kind = "close"
            elif r < 0.1:
                kind = "hook"
            elif r < 0.18 and genre in ("vlog", "comedy", "podcast", "family", "gaming", "travel"):
                kind = "funny"
            else:
                kind = "body"
            text = _line(rng, genre, lang, kind)
            if rng.random() < 0.35 and kind == "body":
                text = text + " " + _line(rng, genre, lang, "body")
            words = len(text.split())
            L = int(words * rng.uniform(280, 420))
            e = min(dur, t + L)
            seg = {"start_ms": t, "end_ms": e, "text": text}
            if speakers > 1:
                seg["speaker"] = n % 2 if rng.random() < 0.8 else rng.randint(0, 1)
            transcript.append(seg)
            if kind == "hook":
                hook_times.append((t, e))
            if kind == "funny":
                funny_times.append((t, e))
                if rng.random() < 0.85:
                    events.append({"start_ms": e, "end_ms": min(dur, e + rng.randint(800, 2500)), "type": "laughter"})
            pause = int(rng.choice([rng.uniform(150, 450), rng.uniform(450, 1200), rng.uniform(1200, 3500)]) )
            if pause >= 400 and not has_music:
                silences.append({"start_ms": e, "end_ms": min(dur, e + pause)})
            t = e + pause
            n += 1
    elif not has_music:
        for _ in range(rng.randint(0, 3)):
            s = rng.randint(0, max(1, dur - 3000))
            silences.append({"start_ms": s, "end_ms": s + rng.randint(800, 3000)})

    # audio events by genre
    def add_ev(tp, k):
        for _ in range(k):
            s = rng.randint(0, max(1, dur - 2000))
            events.append({"start_ms": s, "end_ms": min(dur, s + rng.randint(700, 3000)), "type": tp})
    per_min = dur / 60000
    if genre in ("sports",):
        add_ev("cheer", max(1, int(per_min * rng.uniform(1, 4)))); add_ev("crowd", rng.randint(1, 3))
    if genre == "gaming":
        add_ev("scream", rng.randint(0, 3)); add_ev("explosion", max(1, int(per_min * rng.uniform(0.5, 3))))
        for (s, e) in hook_times:
            events.append({"start_ms": s, "end_ms": e, "type": "scream"})
    if genre in ("speech", "wedding", "concert"):
        add_ev("applause", max(1, int(per_min * rng.uniform(0.3, 1.5))))
    if genre == "concert":
        add_ev("cheer", max(1, int(per_min * 2)))
    if genre in ("family", "comedy"):
        add_ev("laughter", rng.randint(1, 3))
    if genre == "family":
        add_ev("cheer", rng.randint(0, 2))
    if genre == "travel" and rng.random() < 0.5:
        add_ev(rng.choice(["water", "wind", "engine", "animal"]), rng.randint(1, 3))
    if has_music:
        events.append({"start_ms": 0, "end_ms": dur, "type": "music"})
    events.sort(key=lambda e: e["start_ms"])

    # highlight score per 2 s window
    win = 2000
    highlights = []
    base = rng.uniform(0.2, 0.4)
    for s in range(0, dur, win):
        e = min(dur, s + win)
        sc = base + rng.gauss(0, 0.07)
        mot = next((x["motion"] for x in scenes if x["start_ms"] <= s < x["end_ms"]), 0)
        sc += 0.25 * mot if genre in ("sports", "dance", "travel", "gaming", "concert", "family") else 0.08 * mot
        for (a, b) in hook_times:
            if a <= e and b >= s:
                sc += rng.uniform(0.3, 0.45)
        for (a, b) in funny_times:
            if a <= e and b + 2000 >= s:
                sc += rng.uniform(0.2, 0.35)
        for ev in events:
            if ev["type"] != "music" and ev["start_ms"] <= e and ev["end_ms"] >= s:
                sc += {"cheer": 0.35, "applause": 0.2, "laughter": 0.3, "scream": 0.35, "explosion": 0.3,
                       "gasp": 0.25, "crowd": 0.15}.get(ev["type"], 0.05)
        for x in silences:
            if x["start_ms"] <= s and x["end_ms"] >= e:
                sc -= 0.2
        highlights.append({"start_ms": s, "end_ms": e, "score": round(min(1, max(0, sc)), 2)})

    speech_ms = sum(t["end_ms"] - t["start_ms"] for t in transcript)
    analysis = {
        "media_id": media_id or f"vid_{rng.randrange(16**8):08x}",
        "duration_ms": dur, "width": w, "height": h, "fps": rng.choice([24, 25, 30, 30, 60]),
        "language": lang, "speech_ratio": round(speech_ms / dur, 2), "has_music": has_music, "noise_level": noise,
        "scenes": scenes, "transcript": transcript, "audio_events": events,
        "silences": [s for s in silences if s["end_ms"] - s["start_ms"] >= 300], "highlights": highlights,
    }
    return analysis, {"genre": genre}
