package io.github.mcmahobt.golfswing.swing

import io.github.mcmahobt.golfswing.storage.Club

/**
 * A pro range for one measurement, always with its source. Never invented (brief: with no
 * sourced range, show my number alone).
 */
data class ProRange(
    val low: Double,
    val high: Double,
    /** Who was measured, in plain words. */
    val who: String,
    /** Where the numbers come from. */
    val source: String,
    /** How to read the range, if it is not a strict one. */
    val note: String = "",
    /** Source in a few words, for small cards. */
    val short: String = "",
)

/**
 * Sourced pro ranges. Only measurements defined the same way as in the source are listed:
 * tempo is timing, so the camera angle does not change it, and the app times it from the
 * clubhead as the source does. Posture angles from motion-capture studies use other body
 * points (for example the C7 vertebra instead of the shoulder joints), so they are left out
 * until pro swings are run through this app (brief: build ranges with the same pipeline).
 */
object ProRanges {
    private const val YALE = "Grober and Cholewicki, Yale, 2006 (arXiv physics/0611291): sensors in the club shaft, " +
        "10 to 20 swings each. Start = club starts moving, top = club changes direction."
    private const val YALE_WHO = "12 playing professionals, 5-iron"

    private val IRONS = mapOf(
        "tempoRatio" to ProRange(2.5, 3.5, YALE_WHO, YALE, short = "Yale 2006"),
        "backswingS" to ProRange(0.7, 0.8, YALE_WHO, YALE, "Their backswings cluster around this: a guide, not a strict range.", "Yale 2006"),
    )

    /** Range for [key], or null. [club] null = not chosen yet: the iron range is shown, labelled with its club. */
    fun forKey(key: String, club: Club?): ProRange? = when (club) {
        null, Club.IRON -> IRONS[key]
        else -> null
    }
}
