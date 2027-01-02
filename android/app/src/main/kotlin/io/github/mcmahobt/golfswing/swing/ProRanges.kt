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
 * points (for example the C7 vertebra instead of the shoulder joints), so posture and shaft
 * ranges come from pro swings run through this app's own tracking and measurements (brief:
 * build ranges with the same pipeline): GolfDB's down-the-line iron swings, 2026-12-31. Each
 * player counts once (the median of their swings); range = middle 80% of players. Swings with
 * low confidence, and club numbers where the clubhead was not found at address, are left out.
 */
object ProRanges {
    private const val YALE = "Grober and Cholewicki, Yale, 2006 (arXiv physics/0611291): sensors in the club shaft, " +
        "10 to 20 swings each. Start = club starts moving, top = club changes direction."
    private const val YALE_WHO = "12 playing professionals, 5-iron"

    private const val GOLFDB = "GolfDB (McNally and others, 2019, arXiv 1903.06528): tour players' swings from YouTube, " +
        "with the swing moments marked by its authors. 77 down-the-line iron swings run through this app's own tracking " +
        "and measurements (2026-12-31). Middle 80% of players, each player's median. Camera height and angle vary " +
        "between these videos, which widens the range a little."
    // Clubhead against the plane line going back and coming down (2027-01-01): clubhead model v4,
    // moments where the hands are a third of the way from hip to lead shoulder height. 6 swings left
    // out where the app's clubhead mark was checked by eye and was not on the club. Unrounded: back
    // -14.5 to 82.5, down 13.3 to 81.8. Judged separately rather than as over the top (down minus
    // back, -44.6 to 30.1), so a card names the half of the swing that differs.
    private const val GOLFDB_OTT = "GolfDB (McNally and others, 2019, arXiv 1903.06528): tour players' swings from YouTube. " +
        "Down-the-line iron swings run through this app's own tracking and clubhead model (2027-01-01), 6 left out where " +
        "the clubhead mark was checked by eye and was wrong. Middle 80% of players, each player's median. The clips are " +
        "30 to 60 fps, so the clubhead is blurred and each number is rough."
    private const val GOLFDB_SHORT = "GolfDB tour pros"
    // Rounded as the cards show them (whole degrees), so a number is never judged against a
    // limit the card does not show. Unrounded: spine tilt 28.7 to 39.1, shaft angle 46.7 to 55.9.

    private val IRONS = mapOf(
        "tempoRatio" to ProRange(2.5, 3.5, YALE_WHO, YALE, short = "Yale 2006"),
        "spineTiltAddress" to ProRange(29.0, 39.0, "31 PGA and LPGA Tour players (17 men, 14 women), irons, 77 swings", GOLFDB, short = GOLFDB_SHORT),
        "clubPlaneAngle" to ProRange(47.0, 56.0, "19 PGA and LPGA Tour players, irons, 39 swings", GOLFDB, short = GOLFDB_SHORT),
        "earlyExtension" to ProRange(-5.9, 14.2, "23 PGA and LPGA Tour players, irons, 52 swings", GOLFDB, short = GOLFDB_SHORT),
        "clubPlaneBack" to ProRange(-15.0, 83.0, "26 PGA and LPGA Tour players, irons, 51 swings", GOLFDB_OTT, short = GOLFDB_SHORT),
        "clubPlaneDown" to ProRange(13.0, 82.0, "28 PGA and LPGA Tour players, irons, 66 swings", GOLFDB_OTT, short = GOLFDB_SHORT),
        "backswingS" to ProRange(0.7, 0.8, YALE_WHO, YALE, "Their backswings cluster around this: a guide, not a strict range.", "Yale 2006"),
    )

    // Driver (2027-01-02): 131 GolfDB down-the-line driver swings, 52 players, same pipeline and rules
    // (LOW left out). Unrounded: spine tilt 21.8 to 35.7, shaft angle 37.7 to 46.1, hips -2.8 to 16.4.
    // No club plane ranges: the clubhead model (trained mostly on irons) missed the driver head on
    // about half the swings checked by eye. No tempo range: the Yale numbers are for a 5-iron.
    private const val GOLFDB_DRIVER = "GolfDB (McNally and others, 2019, arXiv 1903.06528): tour players' swings from YouTube, " +
        "with the swing moments marked by its authors. 131 down-the-line driver swings run through this app's own tracking " +
        "and measurements (2027-01-02). Middle 80% of players, each player's median. Camera height and angle vary " +
        "between these videos, which widens the range a little."

    private val DRIVER = mapOf(
        "spineTiltAddress" to ProRange(22.0, 36.0, "52 PGA and LPGA Tour players (driver), 131 swings", GOLFDB_DRIVER, short = GOLFDB_SHORT),
        "clubPlaneAngle" to ProRange(38.0, 46.0, "49 PGA and LPGA Tour players (driver), 121 swings", GOLFDB_DRIVER, short = GOLFDB_SHORT),
        "earlyExtension" to ProRange(-2.8, 16.4, "49 PGA and LPGA Tour players (driver), 122 swings", GOLFDB_DRIVER, short = GOLFDB_SHORT),
    )

    /** Range for [key], or null. [club] null = not chosen yet: the iron range is shown, labelled with its club. */
    fun forKey(key: String, club: Club?): ProRange? = when (club) {
        null, Club.IRON -> IRONS[key]
        Club.DRIVER -> DRIVER[key]
        else -> null
    }
}
