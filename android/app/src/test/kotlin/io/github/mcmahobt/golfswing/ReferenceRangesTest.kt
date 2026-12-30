package io.github.mcmahobt.golfswing

import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.storage.GolferLevel
import io.github.mcmahobt.golfswing.storage.ReferenceInfo
import io.github.mcmahobt.golfswing.swing.ReferenceRanges
import io.github.mcmahobt.golfswing.swing.ReferenceRanges.Entry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ReferenceRangesTest {
    private fun e(golfer: String, v: Double, club: Club = Club.IRON) =
        Entry(club, golfer, GolferLevel.CLUB_PRO, mapOf("tempoRatio" to v))

    @Test
    fun rangeIsMiddle80PercentOfGolferMedians() {
        // Golfer a has three swings (median 3.0); the rest one each.
        val list = listOf(e("a", 2.0), e("a", 3.0), e("a", 9.0), e("b", 2.0), e("c", 2.5), e("d", 3.5), e("f", 4.0))
        val set = ReferenceRanges.fromEntries(list)
        val r = set.range(Club.IRON, "tempoRatio")
        assertNotNull(r)
        // Sorted medians 2.0, 2.5, 3.0, 3.5, 4.0: 10th pct = 2.0 + 0.4 * 0.5 = 2.2, 90th = 3.5 + 0.6 * 0.5 = 3.8.
        assertEquals(2.2, r!!.low, 1e-9)
        assertEquals(3.8, r.high, 1e-9)
        assertEquals(5, set.golfers[Club.IRON])
        assertEquals(7, set.swings[Club.IRON])
        assertNull(set.range(Club.DRIVER, "tempoRatio"))
    }

    @Test
    fun noRangeBelowFiveGolfers() {
        val list = listOf(e("a", 2.0), e("a", 3.0), e("b", 2.5), e("c", 3.0), e("d", 3.5))
        val set = ReferenceRanges.fromEntries(list)
        assertNull(set.range(Club.IRON, "tempoRatio"))
        assertEquals(4, set.golfers[Club.IRON])
    }

    @Test
    fun swingsWithoutConsentAreIgnored() {
        val noConsent = JSONObject().put("club", "IRON")
            .put("reference", ReferenceInfo("x", GolferLevel.TOUR, "", false).toJson("s"))
        assertNull(ReferenceRanges.entry(noConsent))
        assertNull(ReferenceRanges.entry(JSONObject().put("club", "IRON")))
    }

    @Test
    fun buildSkipsOwnSwingsAndBadFiles() {
        val root = kotlin.io.path.createTempDirectory("refs").toFile()
        try {
            File(root, "a").apply { mkdirs() }.resolve("swing.json").writeText(JSONObject().put("club", "IRON").toString())
            File(root, "b").apply { mkdirs() }.resolve("swing.json").writeText("not json \"reference\"")
            File(root, "c").mkdirs()
            val set = ReferenceRanges.build(root)
            assertNull(set.golfers[Club.IRON])
        } finally {
            root.deleteRecursively()
        }
    }

    /**
     * Real-data check (skipped unless GOLF3D_INPUT is set): treats every pulled swing as a
     * reference swing from a different golfer and prints the ranges they would give.
     */
    @Test
    fun rangesFromPulledSwings() {
        val dir = System.getenv("GOLF3D_INPUT")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val entries = dir!!.walk().filter { it.name == "swing.json" }.sortedBy { it.path }.mapNotNull { f ->
            val name = f.parentFile.relativeTo(dir).path
            val j = JSONObject(f.readText()).put("club", "IRON")
                .put("reference", ReferenceInfo(name, GolferLevel.CLUB_PRO, "", true).toJson("test"))
            ReferenceRanges.entry(j)?.also { en ->
                println("$name: " + en.values.entries.joinToString("  ") { "${it.key}=${"%.2f".format(it.value)}" })
            }
        }.toList()
        val set = ReferenceRanges.fromEntries(entries)
        println("golfers ${set.golfers}, swings ${set.swings}")
        for (k in entries.flatMap { it.values.keys }.toSortedSet()) {
            val r = set.range(Club.IRON, k)
            println("  $k: " + (r?.let { "%.2f to %.2f (%s)".format(it.low, it.high, it.who) } ?: "no range"))
        }
    }
}
