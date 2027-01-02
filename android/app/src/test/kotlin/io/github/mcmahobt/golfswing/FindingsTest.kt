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
    private fun swing(tempo: Double = 2.85, back: Double = 0.72, c: Confidence = Confidence.HIGH, back0: Double = 30.0) = listOf(
        m("backswingS", back, c), m("downswingS", back / tempo, c), m("tempoRatio", tempo, c),
        m("spineTiltAddress", 29.0), m("earlyExtension", -0.7, Confidence.MEDIUM), m("clubPlaneAngle", 53.1, Confidence.MEDIUM),
        m("clubPlaneBack", back0, Confidence.MEDIUM), m("clubPlaneDown", 25.1, Confidence.LOW), m("overTheTop", 49.9, Confidence.LOW),
    )

    @Test
    fun insideProRangesMatchAndLowConfidenceClubIsNotJudged() {
        // Going back 24.8 under the line is below the pros' -15 to 83: work on, with the takeaway drill.
        val f = Findings.build(swing(back0 = -24.8), Club.IRON, null)
        assertEquals(listOf("clubPlaneBack", "tempoRatio", "earlyExtension", "spineTiltAddress", "clubPlaneAngle", "clubPlaneDown"), f.map { it.key })
        val back = f[0]
        assertEquals(FindingStatus.WORK_ON, back.status)
        assertEquals(1, back.rank)
        assertTrue(back.isDrill && back.recommendation.startsWith("Take the club back"))
        assertEquals("\u221225", back.value)
        assertEquals("under the plane line", back.detail)
        assertTrue(f.subList(1, 5).all { it.status == FindingStatus.MATCHES && !it.fromReference })
        assertEquals("Keep this tempo. Nothing to change.", f[1].recommendation)
        assertEquals("GolfDB tour pros", f[3].range?.short)
        assertEquals(FindingStatus.LOW_CONFIDENCE, f[5].status)
        assertEquals("1 to work on", Findings.summary(f))
    }

    @Test
    fun comingDownHighGetsTheElbowDrill() {
        val f = Findings.build(swing().map {
            when (it.key) { "clubPlaneDown" -> m("clubPlaneDown", 90.0, Confidence.MEDIUM); else -> it }
        }, Club.IRON, null)
        assertEquals("clubPlaneDown", f[0].key)
        assertTrue(f[0].recommendation.contains("trail elbow"))
        assertEquals(FindingStatus.MATCHES, f.first { it.key == "clubPlaneBack" }.status)
    }

    @Test
    fun missingClubheadShowsNotMeasured() {
        val f = Findings.build(swing().filter { it.key != "clubPlaneDown" }, Club.IRON, null)
        val dn = f.last()
        assertEquals("clubPlaneDown", dn.key)
        assertEquals(FindingStatus.NOT_MEASURED, dn.status)
        assertTrue(dn.why.contains("coming down"))
    }

    @Test
    fun postureOutsideTheGolfdbRangeIsWorkOn() {
        // Spine tilt 41 is above 29 to 39; shaft angle 57 is above 47 to 56.
        val list = swing().map {
            when (it.key) { "spineTiltAddress" -> m("spineTiltAddress", 41.0); "clubPlaneAngle" -> m("clubPlaneAngle", 57.0, Confidence.MEDIUM); else -> it }
        }
        val f = Findings.build(list, Club.IRON, null)
        assertEquals(listOf("spineTiltAddress", "clubPlaneAngle"), f.take(2).map { it.key })
        assertTrue(f[0].recommendation.startsWith("Stand a little taller"))
        assertEquals(2, f[1].rank)
        assertEquals("2 to work on", Findings.summary(f))
        // 39.4 shows as 39, inside the range.
        val edge = Findings.build(swing().map { if (it.key == "spineTiltAddress") m("spineTiltAddress", 39.4) else it }, Club.IRON, null)
        assertEquals(FindingStatus.MATCHES, edge.first { it.key == "spineTiltAddress" }.status)
        // 55.6 shows as 56, the top of the shaft range as shown.
        val top = Findings.build(swing().map { if (it.key == "clubPlaneAngle") m("clubPlaneAngle", 55.6, Confidence.MEDIUM) else it }, Club.IRON, null)
        assertEquals(FindingStatus.MATCHES, top.first { it.key == "clubPlaneAngle" }.status)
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
        assertEquals("Nothing outside a pro range", Findings.summary(f))
    }

    @Test
    fun driverHasPostureRangesOnly() {
        val f = Findings.build(swing(tempo = 2.0), Club.DRIVER, null)
        // Spine tilt 29 is inside the driver range 22 to 36; shaft angle 53 is above 38 to 46.
        assertEquals(FindingStatus.MATCHES, f.first { it.key == "spineTiltAddress" }.status)
        assertEquals(FindingStatus.WORK_ON, f.first { it.key == "clubPlaneAngle" }.status)
        assertEquals(FindingStatus.NO_RANGE, f.first { it.key == "tempoRatio" }.status)
        assertTrue(f.filter { it.key.startsWith("clubPlane") && it.key != "clubPlaneAngle" }.all { it.status != FindingStatus.WORK_ON && it.status != FindingStatus.MATCHES })
        assertEquals(FindingStatus.NO_RANGE, Findings.build(swing(), Club.WOOD, null).first { it.key == "spineTiltAddress" }.status)
    }

    @Test
    fun referenceRangesRankByHowFarOutside() {
        // Woods have no pro range, so five filmed golfers set it: hips 0 to 4, spine tilt 27 to 34.
        val entries = (0 until 5).map { i ->
            Entry(Club.WOOD, "g$i", GolferLevel.CLUB_PRO, mapOf("earlyExtension" to i.toDouble(), "spineTiltAddress" to 27.0 + i * 1.75))
        }
        val refs = ReferenceRanges.fromEntries(entries)
        val list = swing().map {
            when (it.key) { "earlyExtension" -> m("earlyExtension", 9.0, Confidence.MEDIUM); "spineTiltAddress" -> m("spineTiltAddress", 38.0); else -> it }
        }
        // For irons the GolfDB pro range wins over the reference golfers.
        val iron = Findings.build(list, Club.IRON, ReferenceRanges.fromEntries(entries.map { Entry(Club.IRON, it.golfer, it.level, it.values) }))
        assertFalse(iron.first { it.key == "spineTiltAddress" }.fromReference)
        val f = Findings.build(list, Club.WOOD, refs)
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
