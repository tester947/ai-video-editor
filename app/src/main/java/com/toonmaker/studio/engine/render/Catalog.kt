package com.toonmaker.studio.engine.render

/** What the editor offers: effects, transitions, text styles, caption styles, stickers. */
object Catalog {
    data class Entry(val id: String, val title: String, val group: String, val icon: String)

    val EFFECTS = listOf(
        Entry("glitch", "Glitch", "Trending", "⚡"), Entry("shake", "Shake", "Trending", "📳"),
        Entry("flash", "Flash", "Glow", "💥"), Entry("blur", "Blur", "Glow", "🌫️"),
        Entry("light_leak", "Light Leak", "Glow", "🌅"), Entry("sparkle", "Sparkle", "Funny", "✨"),
        Entry("fire", "Fire", "Funny", "🔥"), Entry("retro", "Retro", "Trending", "📼"),
        Entry("vhs", "VHS", "Trending", "📺"), Entry("zoom_pulse", "Zoom Pulse", "Funny", "🔍"),
        Entry("hearts", "Hearts", "Funny", "💖"), Entry("confetti", "Confetti", "Funny", "🎉"),
    )

    val TRANSITIONS = listOf(
        Entry("cut", "None", "Popular", "⛔"), Entry("zoom", "Zoom", "Popular", "🔍"),
        Entry("slide", "Slide", "Movement", "➡️"), Entry("spin", "Spin", "3D", "🌀"),
        Entry("crossfade", "Dissolve", "Popular", "🌗"), Entry("whip", "Whip", "Movement", "💨"),
        Entry("blur", "Blur", "Popular", "🌫️"), Entry("dip_to_black", "Fade", "Popular", "⬛"),
        Entry("flash", "Light", "Popular", "💡"), Entry("glitch", "Glitch", "3D", "⚡"),
    )

    val TEXT_STYLES = listOf(
        Entry("classic", "Classic", "Basic", "Aa"), Entry("bold", "Bold", "Basic", "Aa"),
        Entry("outline", "Outline", "Basic", "Aa"), Entry("box", "Box", "Basic", "Aa"),
        Entry("neon", "Neon", "Stylish", "Aa"), Entry("serif", "Serif", "Stylish", "Aa"),
        Entry("script", "Script", "Stylish", "Aa"), Entry("mono", "Mono", "Stylish", "Aa"),
        Entry("pop", "Pop In", "Animated", "Aa"), Entry("typewriter", "Typewriter", "Animated", "Aa"),
        Entry("slide", "Slide Up", "Animated", "Aa"), Entry("bounce", "Bounce", "Animated", "Aa"),
    )

    val TEXT_COLORS = listOf("#FFFFFF", "#FACC15", "#F472B6", "#22D3EE", "#A78BFA", "#22C55E", "#F97316", "#EF4444", "#000000")

    val CAPTION_STYLES = listOf(
        Entry("bold_pop", "Bold Pop", "", "Aa"), Entry("clean_minimal", "Minimal", "", "Aa"),
        Entry("karaoke", "Karaoke", "", "Aa"), Entry("subtitle", "Subtitle", "", "Aa"),
        Entry("typewriter", "Typewriter", "", "Aa"),
    )

    val EMOJIS = listOf(
        "😂", "🤣", "😍", "🔥", "😱", "🤯", "👏", "💯", "❤️", "😎", "🙌", "👀", "😭", "✨", "🎉", "💪", "🤔", "😅", "🥹", "⚡",
        "👍", "😜", "🥳", "😡", "😴", "🤩", "😇", "🙏", "💥", "🌟", "🎵", "📸", "🍕", "🚀", "🌈", "👑",
    )
    val STICKERS = listOf("WOW!", "OMG", "LOL", "NEW", "SALE", "LIKE 👍", "SUBSCRIBE", "BOOM!", "YES!", "NO WAY", "EPIC", "HAHA")
    val GIFS = listOf("💃", "🕺", "👋", "🐶", "🐱", "🦄", "🎈", "🎂", "⚽", "🏏", "🎮", "🍿") // animated (bounce) emoji stickers

    val SFX = listOf(
        Entry("laugh_funny", "Laugh Funny", "Funny", "😂"), Entry("boing", "Boing", "Cartoon", "🌀"),
        Entry("punch", "Punch", "Action", "👊"), Entry("surprise", "Surprise", "Cartoon", "😮"),
        Entry("clap", "Clap", "Funny", "👏"), Entry("whoosh", "Whoosh", "Action", "💨"),
        Entry("pop", "Pop", "UI", "🫧"), Entry("ding", "Ding", "UI", "🔔"),
        Entry("boom", "Boom", "Action", "💥"), Entry("laugh_track", "Laugh Track", "Funny", "🤣"),
        Entry("record_scratch", "Record Scratch", "Funny", "💿"), Entry("swoosh_up", "Swoosh Up", "Action", "⬆️"),
        Entry("camera_shutter", "Camera", "UI", "📸"), Entry("applause", "Applause", "Funny", "🙌"),
        Entry("bass_drop", "Bass Drop", "Action", "🔊"), Entry("bell", "Bell", "UI", "🛎️"),
        Entry("typing", "Typing", "UI", "⌨️"),
    )
}
