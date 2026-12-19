package com.toonmaker.studio.engine.speech

import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.core.plan.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionsTest {
    // Word timings whisper.cpp v1.9.6 gives for samples/jfk.wav with max_len=1, split_on_word.
    private val jfk = listOf(
        0L to 360L to "And", 360L to 690L to "so", 690L to 840L to "my", 840L to 1570L to "fellow", 1570L to 3260L to "Americans,",
        3260L to 3290L to "ask", 3290L to 3620L to "not", 3620L to 4100L to "what", 4100L to 4620L to "your", 4620L to 5430L to "country",
        5430L to 5790L to "can", 5790L to 6030L to "do", 6030L to 6390L to "for", 6390L to 7010L to "you,", 7010L to 7350L to "ask",
        7350L to 8180L to "what", 8180L to 8190L to "you", 8190L to 8630L to "can", 8630L to 8910L to "do", 8910L to 9140L to "for",
        9140L to 9630L to "your", 9630L to 11000L to "country.",
    ).map { (t, w) -> TimedWord(t.first, t.second, w) }

    @Test fun phrasesAreShortAndCoverEveryWord() {
        val ph = Transcriber.phrases(Transcriber.cleanup(jfk), maxWords = 6)
        assertEquals(jfk.joinToString(" ") { it.w }, ph.joinToString(" ") { it.text })
        assertTrue(ph.all { it.text.split(' ').size <= 6 && it.endMs > it.startMs })
        assertTrue(ph.last().text.endsWith("country."))
    }

    @Test fun cleanupGluesPunctuationPieces() {
        val w = Transcriber.cleanup(listOf(TimedWord(0, 100, "don"), TimedWord(100, 200, "'t"), TimedWord(200, 300, "stop"), TimedWord(300, 310, ".")))
        assertEquals(listOf("don't", "stop."), w.map { it.w })
    }

    @Test fun autoCaptionsFollowCutsAndSpeed() {
        val ph = Transcriber.phrases(jfk)
        var plan = PlanOps.initial("p", "m", 11_000, 640, 360, "9:16")
        // keep 3.0–7.0 s of the source at 2x speed, starting at timeline 0
        plan = PlanOps.mapItems(plan, TrackKind.VIDEO) { listOf(PlanItem("v0", srcInMs = 3000, srcOutMs = 7000, startMs = 0, endMs = 2000)) }
        plan = PlanOps.setSpeed(plan, "v0", 2.0)
        val caps = PlanOps.autoCaptions(plan, ph, "bold_pop|bottom|en|plain|#FFFFFF").items(TrackKind.CAPTION)
        assertTrue(caps.isNotEmpty())
        assertTrue(caps.all { it.start >= 0 && it.end <= 2000 && it.id.startsWith("acap_") })
        // running it again replaces, not duplicates
        val again = PlanOps.autoCaptions(PlanOps.autoCaptions(plan, ph, "x"), ph, "x").items(TrackKind.CAPTION)
        assertEquals(caps.size, again.size)
    }
}
