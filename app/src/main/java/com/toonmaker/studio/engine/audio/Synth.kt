package com.toonmaker.studio.engine.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Procedural sound engine. Every sound effect and music track in the app is generated here,
 * on the device, so the app ships no third-party audio and needs no licences or downloads.
 */
object Synth {
    private const val SR = SAMPLE_RATE.toFloat()
    private const val TAU = (2 * PI).toFloat()

    private fun buf(sec: Float) = FloatArray((sec * SR).toInt())
    private fun env(i: Int, n: Int, attack: Float, decay: Float): Float {
        val t = i / SR
        val a = if (attack > 0) (t / attack).coerceAtMost(1f) else 1f
        return a * exp(-t / decay) * (1f - i.toFloat() / n).coerceAtLeast(0f).pow(0.3f)
    }

    // ------------------------------------------------------------------ SFX
    val SFX_IDS = listOf(
        "laugh_funny", "boing", "punch", "surprise", "clap", "whoosh", "pop", "ding", "boom", "laugh_track",
        "record_scratch", "swoosh_up", "camera_shutter", "applause", "bass_drop", "bell", "typing",
    )

    fun sfx(id: String, seed: Int = 7): FloatArray {
        val r = Random(seed)
        return when (id) {
            "pop" -> buf(0.18f).also { b -> var ph = 0f; for (i in b.indices) { val f = 900f * exp(-i / SR / 0.03f) + 300f; ph += TAU * f / SR; b[i] = sin(ph) * env(i, b.size, 0.002f, 0.05f) } }
            "ding" -> buf(1.2f).also { b -> for (i in b.indices) { val t = i / SR; b[i] = (sin(TAU * 1318f * t) * 0.6f + sin(TAU * 2636f * t) * 0.25f) * env(i, b.size, 0.003f, 0.35f) } }
            "bell" -> buf(2f).also { b -> val parts = floatArrayOf(1f, 2.76f, 5.4f, 8.93f); for (i in b.indices) { val t = i / SR; var s = 0f; parts.forEachIndexed { k, p -> s += sin(TAU * 523f * p * t) * exp(-t * (1.2f + k)) / (k + 1) }; b[i] = s * 0.6f } }
            "boom" -> buf(1.4f).also { b -> var ph = 0f; for (i in b.indices) { val t = i / SR; ph += TAU * (40f + 60f * exp(-t * 8)) / SR; b[i] = (sin(ph) * 0.9f + (r.nextFloat() * 2 - 1) * 0.4f * exp(-t * 18)) * env(i, b.size, 0.001f, 0.45f) } }
            "bass_drop" -> buf(1.8f).also { b -> var ph = 0f; for (i in b.indices) { val t = i / SR; ph += TAU * (140f * exp(-t * 1.6f) + 35f) / SR; b[i] = softClip(sin(ph) * 1.6f) * env(i, b.size, 0.005f, 0.9f) } }
            "punch" -> buf(0.35f).also { b -> var ph = 0f; for (i in b.indices) { val t = i / SR; ph += TAU * (60f + 120f * exp(-t * 30)) / SR; b[i] = (sin(ph) + (r.nextFloat() * 2 - 1) * exp(-t * 60) * 0.8f) * env(i, b.size, 0.0005f, 0.08f) } }
            "boing" -> buf(0.7f).also { b -> var ph = 0f; for (i in b.indices) { val t = i / SR; val f = 180f + 260f * t + 60f * sin(TAU * 14f * t) * exp(-t * 3); ph += TAU * f / SR; b[i] = sin(ph) * env(i, b.size, 0.003f, 0.25f) } }
            "surprise" -> buf(0.9f).also { b -> var ph = 0f; for (i in b.indices) { val t = i / SR; val f = 500f + 1400f * t + 25f * sin(TAU * 6f * t); ph += TAU * f / SR; b[i] = sin(ph) * 0.7f * (1f - t / 0.9f) } }
            "clap" -> buf(0.25f).also { b -> for (burst in 0 until 3) { val o = (burst * 0.012f * SR).toInt(); for (i in 0 until (0.2f * SR).toInt()) if (o + i < b.size) b[o + i] += bandNoise(r) * exp(-i / SR / 0.025f) * 0.7f } }
            "applause" -> buf(2.5f).also { b -> repeat(220) { val o = r.nextInt(b.size); val g = 0.25f + r.nextFloat() * 0.3f; for (i in 0 until (0.05f * SR).toInt()) if (o + i < b.size) b[o + i] += bandNoise(r) * exp(-i / SR / 0.01f) * g }; fadeEdges(b, 0.2f, 0.6f) }
            "whoosh" -> noiseSweep(0.6f, 300f, 2500f, r, 0.25f)
            "swoosh_up" -> noiseSweep(0.5f, 400f, 5000f, r, 0.3f)
            "record_scratch" -> buf(0.5f).also { b -> var ph = 0f; for (i in b.indices) { val t = i / SR; val f = 300f + 900f * sin(TAU * 7f * t).let { abs(it) }; ph += TAU * f / SR; b[i] = (sin(ph) * 0.4f + bandNoise(r) * 0.5f) * env(i, b.size, 0.002f, 0.25f) } }
            "camera_shutter" -> buf(0.25f).also { b -> for (c in listOf(0f, 0.09f)) { val o = (c * SR).toInt(); for (i in 0 until (0.04f * SR).toInt()) if (o + i < b.size) b[o + i] += bandNoise(r) * exp(-i / SR / 0.006f) } }
            "typing" -> buf(1.5f).also { b -> var t = 0.02f; while (t < 1.4f) { val o = (t * SR).toInt(); val g = 0.4f + r.nextFloat() * 0.4f; for (i in 0 until (0.02f * SR).toInt()) if (o + i < b.size) b[o + i] += bandNoise(r) * exp(-i / SR / 0.003f) * g; t += 0.06f + r.nextFloat() * 0.12f } }
            "laugh_track", "laugh_funny" -> laugh(r, if (id == "laugh_track") 2.2f else 1.4f, if (id == "laugh_track") 5 else 1)
            else -> sfx("pop", seed)
        }.also { normalize(it, 0.9f) }
    }

    private fun laugh(r: Random, sec: Float, voices: Int): FloatArray {
        val b = buf(sec)
        repeat(voices) { v ->
            val base = 180f + r.nextFloat() * 160f
            var t = 0.05f + r.nextFloat() * 0.15f
            while (t < sec - 0.2f) {
                val o = (t * SR).toInt()
                val len = (0.11f * SR).toInt()
                var ph = 0f
                for (i in 0 until len) {
                    if (o + i >= b.size) break
                    val tt = i / SR
                    val f = base * (1.15f - tt * 1.5f)
                    ph += TAU * f / SR
                    // vowel-ish: fundamental with formant partials
                    val s = sin(ph) * 0.5f + sin(ph * 3) * 0.3f + sin(ph * 5) * 0.15f + bandNoise(r) * 0.15f
                    b[o + i] += s * sin(PI.toFloat() * i / len) * (0.6f / voices.coerceAtLeast(1) + 0.2f)
                }
                t += 0.17f + r.nextFloat() * 0.05f + v * 0.003f
            }
        }
        fadeEdges(b, 0.02f, 0.4f)
        return b
    }

    private fun noiseSweep(sec: Float, f0: Float, f1: Float, r: Random, q: Float): FloatArray {
        val b = buf(sec)
        var lp = 0f
        var bp = 0f
        for (i in b.indices) {
            val t = i.toFloat() / b.size
            val f = f0 * (f1 / f0).pow(t)
            val k = 2f * sin(PI.toFloat() * f / SR)
            val x = r.nextFloat() * 2 - 1
            lp += k * bp
            val hp = x - lp - q * bp
            bp += k * hp
            b[i] = bp * sin(PI.toFloat() * t)
        }
        return b
    }

    private var bnState = 0f
    private fun bandNoise(r: Random): Float { val x = r.nextFloat() * 2 - 1; bnState = bnState * 0.5f + x * 0.5f; return x - bnState }
    private fun softClip(x: Float) = (x / (1 + abs(x)))
    private fun fadeEdges(b: FloatArray, inSec: Float, outSec: Float) {
        val ni = (inSec * SR).toInt().coerceAtMost(b.size); val no = (outSec * SR).toInt().coerceAtMost(b.size)
        for (i in 0 until ni) b[i] *= i.toFloat() / ni
        for (i in 0 until no) b[b.size - 1 - i] *= i.toFloat() / no
    }

    fun normalize(b: FloatArray, peak: Float) {
        val m = b.maxOfOrNull { abs(it) } ?: 0f
        if (m > 1e-6f) { val g = peak / m; for (i in b.indices) b[i] *= g }
    }

    // ------------------------------------------------------------------ MUSIC
    data class Mood(val id: String, val title: String, val bpm: Int, val root: Int, val minor: Boolean, val prog: IntArray, val drums: Int, val lead: Int, val bright: Float)

    val MOODS = listOf(
        Mood("upbeat", "Happy Vibes", 118, 60, false, intArrayOf(0, 4, 5, 3), 2, 1, 0.8f),
        Mood("funny", "Fun Comedy", 132, 62, false, intArrayOf(0, 3, 4, 0), 3, 2, 0.9f),
        Mood("lofi", "Lo-fi Travel Beats", 84, 57, true, intArrayOf(0, 5, 3, 4), 1, 0, 0.35f),
        Mood("chill", "Chill Sunset", 92, 55, false, intArrayOf(0, 5, 3, 4), 1, 0, 0.45f),
        Mood("epic", "Cinematic Epic", 96, 50, true, intArrayOf(0, 5, 2, 6), 4, 1, 0.6f),
        Mood("emotional", "Inspiring Emotional", 76, 57, true, intArrayOf(0, 5, 2, 6), 0, 0, 0.4f),
        Mood("romantic", "Romantic Strings", 70, 60, false, intArrayOf(0, 5, 3, 4), 0, 0, 0.4f),
        Mood("suspense", "Suspense Pulse", 100, 52, true, intArrayOf(0, 0, 1, 0), 4, 0, 0.3f),
        Mood("corporate", "Corporate Clean", 110, 60, false, intArrayOf(0, 4, 5, 3), 2, 1, 0.6f),
        Mood("devotional", "Devotional Calm", 72, 62, false, intArrayOf(0, 3, 4, 0), 0, 1, 0.45f),
        Mood("hype", "Hype Trap", 140, 53, true, intArrayOf(0, 0, 5, 6), 3, 2, 0.7f),
    )

    fun mood(id: String) = MOODS.firstOrNull { it.id == id } ?: MOODS.first()

    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private fun hz(midi: Float) = 440f * 2f.pow((midi - 69f) / 12f)

    /** Generates [sec] seconds of looping music for a mood, with a gentle fade in/out. */
    fun music(moodId: String, sec: Float): FloatArray {
        val m = mood(moodId)
        val scale = if (m.minor) MINOR else MAJOR
        val b = buf(sec.coerceAtLeast(1f))
        val beat = 60f / m.bpm
        val bar = beat * 4
        val r = Random(m.id.hashCode())
        fun degree(d: Int, oct: Int = 0) = m.root + scale[((d % 7) + 7) % 7] + 12 * (oct + Math.floorDiv(d, 7))

        val totalBars = (sec / bar).toInt() + 1
        for (barIdx in 0 until totalBars) {
            val chordDeg = m.prog[barIdx % m.prog.size]
            val t0 = barIdx * bar
            val chord = intArrayOf(degree(chordDeg), degree(chordDeg + 2), degree(chordDeg + 4))
            // pad
            addTone(b, t0, bar, chord.map { hz(it.toFloat()) }, 0.09f, m.bright, pad = true)
            // bass
            for (k in 0 until 4) {
                if (m.drums == 0 && k % 2 == 1) continue
                addTone(b, t0 + k * beat, beat * 0.9f, listOf(hz((chord[0] - 24).toFloat())), 0.22f, 0.3f, pad = false)
            }
            // lead / arpeggio
            if (m.lead > 0) {
                val steps = if (m.lead == 2) 8 else 4
                for (k in 0 until steps) {
                    val note = chord[(k + barIdx) % 3] + 12 + if (r.nextFloat() < 0.2f) 12 else 0
                    addTone(b, t0 + k * bar / steps, bar / steps * 0.8f, listOf(hz(note.toFloat())), 0.07f, m.bright, pad = false, pluck = true)
                }
            }
            // drums
            for (k in 0 until 8) {
                val t = t0 + k * beat / 2
                when (m.drums) {
                    1 -> { if (k == 0 || k == 5) kick(b, t, 0.5f); if (k == 2 || k == 6) snare(b, t, 0.18f, r); hat(b, t, 0.05f, r) }
                    2 -> { if (k % 2 == 0) kick(b, t, 0.55f); if (k == 2 || k == 6) snare(b, t, 0.25f, r); hat(b, t, 0.07f, r) }
                    3 -> { if (k == 0 || k == 3 || k == 4) kick(b, t, 0.6f); if (k == 2 || k == 6) snare(b, t, 0.3f, r); hat(b, t, 0.08f, r); hat(b, t + beat / 4, 0.05f, r) }
                    4 -> { if (k == 0) kick(b, t, 0.7f); if (k == 4) kick(b, t, 0.4f); if (k == 6) snare(b, t, 0.2f, r) }
                }
            }
        }
        // fades
        val fi = (0.6f * SR).toInt().coerceAtMost(b.size); val fo = (1.5f * SR).toInt().coerceAtMost(b.size)
        for (i in 0 until fi) b[i] *= i.toFloat() / fi
        for (i in 0 until fo) b[b.size - 1 - i] *= i.toFloat() / fo
        for (i in b.indices) b[i] = softClip(b[i] * 1.2f)
        normalize(b, 0.85f)
        return b
    }

    private fun addTone(b: FloatArray, t0: Float, dur: Float, freqs: List<Float>, gain: Float, bright: Float, pad: Boolean, pluck: Boolean = false) {
        val s0 = (t0 * SR).toInt(); val n = (dur * SR).toInt()
        for ((fi, f) in freqs.withIndex()) {
            var ph = fi * 0.7f
            for (i in 0 until n) {
                val idx = s0 + i; if (idx >= b.size) break
                ph += TAU * f / SR; if (ph > TAU) ph -= TAU
                val e = when {
                    pluck -> exp(-i / SR / 0.12f)
                    pad -> (i / (0.25f * SR)).coerceAtMost(1f) * ((n - i) / (0.25f * SR)).coerceIn(0f, 1f)
                    else -> exp(-i / SR / (dur * 0.6f)) * (i / (0.005f * SR)).coerceAtMost(1f)
                }
                // sine + a little saw for brightness
                val saw = (ph / PI.toFloat()) - 1f
                b[idx] += (sin(ph) * (1 - bright * 0.5f) + saw * bright * 0.25f) * e * gain
            }
        }
    }

    private fun kick(b: FloatArray, t: Float, g: Float) { val s0 = (t * SR).toInt(); var ph = 0f; for (i in 0 until (0.25f * SR).toInt()) { val idx = s0 + i; if (idx >= b.size) break; val tt = i / SR; ph += TAU * (50f + 110f * exp(-tt * 35)) / SR; b[idx] += sin(ph) * exp(-tt * 12) * g } }
    private fun snare(b: FloatArray, t: Float, g: Float, r: Random) { val s0 = (t * SR).toInt(); for (i in 0 until (0.18f * SR).toInt()) { val idx = s0 + i; if (idx >= b.size) break; val tt = i / SR; b[idx] += ((r.nextFloat() * 2 - 1) * 0.8f + sin(TAU * 190f * tt) * 0.4f) * exp(-tt * 22) * g } }
    private fun hat(b: FloatArray, t: Float, g: Float, r: Random) { val s0 = (t * SR).toInt(); var prev = 0f; for (i in 0 until (0.04f * SR).toInt()) { val idx = s0 + i; if (idx >= b.size) break; val x = r.nextFloat() * 2 - 1; b[idx] += (x - prev) * exp(-i / SR / 0.01f) * g; prev = x } }

    // ------------------------------------------------------------------ VOICE FX
    val VOICE_FX = listOf("normal", "child", "robot", "deep", "funny", "echo")

    fun voiceFx(input: FloatArray, fx: String): FloatArray = when (fx) {
        "child" -> pitchShift(input, 1.45f)
        "deep" -> pitchShift(input, 0.75f)
        "funny" -> pitchShift(input, 1.8f)
        "robot" -> FloatArray(input.size) { i -> input[i] * sin(TAU * 55f * i / SR) * 1.6f }.also { normalize(it, 0.9f) }
        "echo" -> FloatArray(input.size + (0.6f * SR).toInt()).also { o ->
            val d1 = (0.18f * SR).toInt(); val d2 = (0.36f * SR).toInt()
            for (i in input.indices) { o[i] += input[i]; o[i + d1] += input[i] * 0.45f; o[i + d2] += input[i] * 0.22f }
            normalize(o, 0.9f)
        }
        else -> input
    }

    /** Simple overlap-add pitch shift that keeps the duration (granular, good enough for fun voices). */
    fun pitchShift(input: FloatArray, ratio: Float): FloatArray {
        val grain = 1024; val hop = grain / 4
        val out = FloatArray(input.size)
        val norm = FloatArray(input.size)
        var pos = 0
        while (pos + grain < input.size) {
            for (i in 0 until grain) {
                val src = pos + i * ratio
                val i0 = floor(src).toInt()
                if (i0 + 1 >= input.size) break
                val f = src - i0
                val w = 0.5f - 0.5f * kotlin.math.cos(TAU * i / grain)
                out[pos + i] += (input[i0] * (1 - f) + input[i0 + 1] * f) * w
                norm[pos + i] += w
            }
            pos += hop
        }
        for (i in out.indices) if (norm[i] > 1e-3f) out[i] /= norm[i]
        return out
    }
}
