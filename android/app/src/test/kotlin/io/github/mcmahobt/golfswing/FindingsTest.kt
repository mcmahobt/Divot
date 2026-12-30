package io.github.mcmahobt.golfswing

import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.storage.GolferLevel
import io.github.mcmahobt.golfswing.swing.Confidence
import io.github.mcmahobt.golfswing.swing.FindingStatus
import io.github.mcmahobt.golfswing.swing.Findings
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.swing.ReferenceRanges
import io.github.mcmahobt.golfswing.swing.ReferenceRanges.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FindingsTest {
    private fun m(key: String, v: Double, c: Confidence = Confidence.HIGH) = Measurement(key, key, v, "", c, "")

    /** Numbers like the 7-iron test swing (2026-12-30). */
    private fun swing(tempo: Double = 2.85, back: Double = 0.72, c: Confidence = Confidence.HIGH) = listOf(
        m("backswingS", back, c), m("downswingS", back / tempo, c), m("tempoRatio", tempo, c),
        m("spineTiltAddress", 29.0), m("earlyExtension", -0.7, Confidence.MEDIUM), m("clubPlaneAngle", 53.1, Confidence.MEDIUM),
        m("clubPlaneBack", -24.8, Confidence.MEDIUM), m("clubPlaneDown", 25.1, Confidence.LOW), m("overTheTop", 49.9, Confidence.LOW),
    )

    @Test
    fun tempoInsideRangeMatchesAndRestHasNoRange() {
        val f = Findings.build(swing(), Club.IRON, null)
        assertEquals(listOf("tempoRatio", "overTheTop", "earlyExtension", "spineTiltAddress", "clubPlaneAngle"), f.map { it.key })
        assertEquals(FindingStatus.MATCHES, f[0].status)
        assertEquals("Keep this tempo. Nothing to change.", f[0].recommendation)
        assertTrue(f.drop(1).all { it.status == FindingStatus.NO_RANGE && it.recommendation.startsWith("None yet") && !it.isDrill })
        assertEquals("Nothing outside a pro range", Findings.summary(f))
        assertEquals(listOf("Going back" to "25 under", "Coming down" to "25 above"), f[1].parts)
    }

    @Test
    fun quickBackswingLeadsWithTheCountDrill() {
        val f = Findings.build(swing(tempo = 2.1, back = 0.55), Club.IRON, null)
        assertEquals(FindingStatus.WORK_ON, f[0].status)
        assertEquals(1, f[0].rank)
        assertTrue(f[0].isDrill)
        assertTrue(f[0].recommendation.startsWith("Slow the backswing"))
        assertTrue(f[0].why.contains("0.55 s"))
        assertEquals("1 to work on", Findings.summary(f))
    }

    @Test
    fun edgeIsJudgedOnTheShownNumber() {
        // 2.46 shows as 2.5, which is inside 2.5 to 3.5.
        assertEquals(FindingStatus.MATCHES, Findings.build(swing(tempo = 2.46), Club.IRON, null)[0].status)
        assertEquals(FindingStatus.WORK_ON, Findings.build(swing(tempo = 2.44), Club.IRON, null)[0].status)
    }

    @Test
    fun lowConfidenceNeverLeads() {
        val f = Findings.build(swing(tempo = 2.0, c = Confidence.LOW), Club.IRON, null)
        val t = f.first { it.key == "tempoRatio" }
        assertEquals(FindingStatus.LOW_CONFIDENCE, t.status)
        assertNull(t.rank)
        assertFalse(t.isDrill)
        assertEquals("No pro range yet for these", Findings.summary(f))
    }

    @Test
    fun noProRangeForDriverSoNoVerdict() {
        val f = Findings.build(swing(tempo = 2.0), Club.DRIVER, null)
        assertTrue(f.all { it.status == FindingStatus.NO_RANGE })
    }

    @Test
    fun referenceRangesRankByHowFarOutside() {
        // Five filmed golfers: hips 0 to 4, spine tilt 27 to 34.
        val entries = (0 until 5).map { i ->
            Entry(Club.IRON, "g$i", GolferLevel.CLUB_PRO, mapOf("earlyExtension" to i.toDouble(), "spineTiltAddress" to 27.0 + i * 1.75))
        }
        val refs = ReferenceRanges.fromEntries(entries)
        val list = swing().map {
            when (it.key) { "earlyExtension" -> m("earlyExtension", 9.0, Confidence.MEDIUM); "spineTiltAddress" -> m("spineTiltAddress", 38.0); else -> it }
        }
        val f = Findings.build(list, Club.IRON, refs)
        assertEquals("earlyExtension", f[0].key)
        assertEquals(1, f[0].rank)
        assertTrue(f[0].fromReference)
        assertTrue(f[0].recommendation.contains("chair"))
        assertEquals("spineTiltAddress", f[1].key)
        assertEquals(2, f[1].rank)
        assertTrue(f[1].recommendation.startsWith("Stand a little taller"))
        assertEquals("tempoRatio", f[2].key)
        assertEquals("2 to work on", Findings.summary(f))
    }
}
