package io.github.mcmahobt.golfswing.swing

import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.storage.GolferLevel
import io.github.mcmahobt.golfswing.storage.ReferenceInfo
import io.github.mcmahobt.golfswing.storage.SwingFile
import org.json.JSONObject
import java.io.File

/** Ranges built from the user's own reference swings, per club. */
class ReferenceSet(
    private val ranges: Map<Club, Map<String, ProRange>>,
    /** Golfers and swings with consent, per club (counted even below [ReferenceRanges.MIN_GOLFERS]). */
    val golfers: Map<Club, Int>,
    val swings: Map<Club, Int>,
) {
    fun range(club: Club, key: String): ProRange? = ranges[club]?.get(key)
}

/**
 * Pro ranges from strong players the user filmed (brief: build ranges by running pro swings
 * through this same pipeline). Every saved swing marked as a reference, with the golfer's
 * consent confirmed, is measured again with today's [Measurements], so the ranges always match
 * how the app measures now. Each golfer counts once per measurement (the median of their
 * swings), so one golfer with many swings does not set the range. The range is the middle 80%
 * of golfers (10th to 90th percentile), shown only with at least [MIN_GOLFERS] golfers.
 * LOW-confidence values are left out, except club path, which is always LOW.
 */
object ReferenceRanges {
    const val MIN_GOLFERS = 5

    /** One measured reference swing. */
    class Entry(val club: Club, val golfer: String, val level: GolferLevel, val values: Map<String, Double>)

    fun build(savedRoot: File): ReferenceSet = fromEntries(
        savedRoot.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { dir ->
            runCatching {
                val text = File(dir, "swing.json").readText()
                // Most saved swings are the user's own: skip them without parsing every frame.
                if (!text.contains("\"reference\"")) null else entry(JSONObject(text))
            }.getOrNull()
        },
    )

    /** Measures one saved swing if it is a reference swing with consent, else null. */
    fun entry(j: JSONObject): Entry? {
        val ref = ReferenceInfo.fromJson(j.optJSONObject("reference")) ?: return null
        if (!ref.consent || ref.golfer.isBlank()) return null
        val club = runCatching { Club.valueOf(j.optString("club")) }.getOrNull() ?: return null
        val d = SwingFile.parse(j)
        val e = d.events ?: return null
        val values = Measurements.measure(d.poses, d.timesUs, d.width.toFloat(), d.height.toFloat(), e)
            .filter { it.confidence != Confidence.LOW || it.key == "clubPath" }
            .associate { it.key to it.value }
        return Entry(club, ref.golfer.trim().lowercase(), ref.level, values)
    }

    fun fromEntries(entries: List<Entry>): ReferenceSet {
        val ranges = HashMap<Club, Map<String, ProRange>>()
        val golfers = HashMap<Club, Int>()
        val swings = HashMap<Club, Int>()
        for ((club, list) in entries.groupBy { it.club }) {
            val byGolfer = list.groupBy { it.golfer }
            golfers[club] = byGolfer.size
            swings[club] = list.size
            val levels = list.map { it.level }.distinct().sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase() }
            val keys = list.flatMap { it.values.keys }.toSet()
            val m = HashMap<String, ProRange>()
            for (key in keys) {
                val perGolfer = byGolfer.values.mapNotNull { sw -> median(sw.mapNotNull { it.values[key] }) }.sorted()
                if (perGolfer.size < MIN_GOLFERS) continue
                val n = byGolfer.values.sumOf { sw -> sw.count { it.values.containsKey(key) } }
                m[key] = ProRange(
                    percentile(perGolfer, 0.1), percentile(perGolfer, 0.9),
                    "${perGolfer.size} golfers you filmed ($levels), $n swings",
                    "Your reference swings, measured by this app. Middle 80% of golfers, each golfer's median.",
                    short = "${perGolfer.size} filmed golfers",
                )
            }
            ranges[club] = m
        }
        return ReferenceSet(ranges, golfers, swings)
    }

    private fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Linear interpolation between sorted values. */
    private fun percentile(sorted: List<Double>, q: Double): Double {
        val pos = q * (sorted.size - 1)
        val i = pos.toInt().coerceAtMost(sorted.size - 1)
        val j = (i + 1).coerceAtMost(sorted.size - 1)
        return sorted[i] + (sorted[j] - sorted[i]) * (pos - i)
    }
}
