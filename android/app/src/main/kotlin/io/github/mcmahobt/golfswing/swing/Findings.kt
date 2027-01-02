package io.github.mcmahobt.golfswing.swing

import io.github.mcmahobt.golfswing.storage.Club
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

enum class FindingStatus { WORK_ON, MATCHES, NO_RANGE, LOW_CONFIDENCE, NOT_MEASURED }

/** The moment of the swing a finding is shown at on the film. */
enum class FindingMoment(val label: String) {
    CLUB_START("Address"), ADDRESS("Address"), TOP("Top"), GOING_BACK("Going back"), COMING_DOWN("Coming down"), IMPACT("Impact"),
}

/**
 * One finding on the review screen (brief: measurement, pro range, confidence, why it matters,
 * one fix; lead with the one or two biggest issues).
 */
data class Finding(
    val key: String,
    /** Heading in the recommendation panel, and the short title on its card. */
    val title: String,
    val short: String,
    /** Your number as shown, its unit, and a few words on how it is measured. */
    val value: String,
    val unit: String,
    val detail: String,
    /** Extra parts shown under the number, for example going back and coming down. */
    val parts: List<Pair<String, String>>,
    val m: Measurement,
    /** The range compared with: a published pro range or your reference golfers; null = none yet. */
    val range: ProRange?,
    val fromReference: Boolean,
    val status: FindingStatus,
    /** 1 or 2 for the things to work on that lead, else null. */
    val rank: Int?,
    val recommendation: String,
    /** The recommendation is a coaching drill (not tested by the app). */
    val isDrill: Boolean,
    val why: String,
    val moment: FindingMoment,
)

/**
 * Turns measurements into findings. Only a sourced range can make something a problem (brief: never
 * invent pro numbers); with no range the finding shows your number and what it means, but no verdict
 * and no fix. At most two lead, ranked by how far outside the range for the size of the range; LOW
 * confidence never leads. Guide ranges (pros "cluster around") are not used to judge.
 */
object Findings {
    /** Cards in this order (within each group), from the brief's "OK to score" list. */
    val KEYS = listOf("tempoRatio", "clubPlaneBack", "clubPlaneDown", "earlyExtension", "spineTiltAddress", "clubPlaneAngle")
    const val MAX_LEAD = 2

    private const val NO_RANGE_REC = "None yet. There is no pro range for this, so the app does not call it good or bad. " +
        "It gets one once 5 strong players you film are saved as reference swings."
    private const val TOUR_TEMPO = "the 3 to 1 count from Tour Tempo (Novosel and Garrity, 2004)"

    fun build(list: List<Measurement>, club: Club?, refs: ReferenceSet?): List<Finding> {
        val byKey = list.associateBy { it.key }
        val raw = KEYS.mapNotNull { key ->
            val m = byKey[key] ?: return@mapNotNull notMeasured(key, byKey)?.let { it to 0.0 }
            val pro = ProRanges.forKey(key, club)?.takeIf { it.note.isEmpty() }
            val ref = if (pro == null && club != null) refs?.range(club, key) else null
            make(m, byKey, club, pro ?: ref, fromReference = pro == null && ref != null)
        }
        // Lead: the things to work on, biggest first.
        val work = raw.filter { it.first.status == FindingStatus.WORK_ON }.sortedByDescending { it.second }
        val ranked = work.mapIndexed { i, (f, _) -> if (i < MAX_LEAD) f.copy(rank = i + 1) else f }
        fun group(s: FindingStatus) = raw.filter { it.first.status == s }.map { it.first }
        return ranked + group(FindingStatus.MATCHES) + group(FindingStatus.NO_RANGE) + group(FindingStatus.LOW_CONFIDENCE) +
            group(FindingStatus.NOT_MEASURED)
    }

    /**
     * A card for a number the swing has no value for, saying why, instead of leaving the card out.
     * Only the clubhead against the plane line for now: it needs the clubhead tracked at that
     * moment, so it is the one most often missing. Null for the others (they are still left out).
     */
    private fun notMeasured(key: String, all: Map<String, Measurement>): Finding? {
        val back = key == "clubPlaneBack"
        if (!back && key != "clubPlaneDown") return null
        val way = if (back) "going back" else "coming down"
        val why = if (all["clubPlaneAngle"] == null) "The clubhead or hands were not seen clearly at address, so there is no plane line to measure from."
            else "The clubhead was not tracked $way, when the hands were a little above hip height."
        val title = if (back) "Club going back" else "Club coming down"
        val m = Measurement(key, title, Double.NaN, "% torso", Confidence.LOW, why, why)
        return Finding(
            key, title, if (back) "Going back" else "Coming down", "\u2014", "", "not measured on this swing", emptyList(), m, null, false,
            FindingStatus.NOT_MEASURED, null,
            "None. $why Filming in good light with the whole club in the picture helps.", false,
            "Where the clubhead is against the blue plane line $way. It could not be measured on this swing: $why",
            if (back) FindingMoment.GOING_BACK else FindingMoment.COMING_DOWN,
        )
    }

    /** One line for the top of the findings. */
    fun summary(f: List<Finding>): String {
        val work = f.count { it.status == FindingStatus.WORK_ON }
        return when {
            work > 0 -> "$work to work on"
            f.any { it.status == FindingStatus.MATCHES } -> "Nothing outside a pro range"
            else -> "No pro range yet for these"
        }
    }

    /** The finding and, for things to work on, how far outside its range (for the size of the range). */
    private fun make(m: Measurement, all: Map<String, Measurement>, club: Club?, range: ProRange?, fromReference: Boolean): Pair<Finding, Double> {
        val decimals = when (m.key) { "tempoRatio", "earlyExtension" -> 1; else -> 0 }
        val shown = round(m.value * Math.pow(10.0, decimals.toDouble())) / Math.pow(10.0, decimals.toDouble())
        val status = when {
            range == null -> FindingStatus.NO_RANGE
            m.confidence == Confidence.LOW -> FindingStatus.LOW_CONFIDENCE
            shown < range.low || shown > range.high -> FindingStatus.WORK_ON
            else -> FindingStatus.MATCHES
        }
        val width = (range?.let { it.high - it.low } ?: 1.0).coerceAtLeast(1e-6)
        val outside = range?.let { if (shown < it.low) (it.low - shown) / width else if (shown > it.high) (shown - it.high) / width else 0.0 } ?: 0.0
        val below = range != null && shown < range.low
        fun num(v: Double, d: Int = decimals) = String.format(Locale.US, "%.${d}f", v).replace('-', '\u2212')
        val back = all["backswingS"]?.value
        val down = all["downswingS"]?.value
        val guide = ProRanges.forKey("backswingS", club)

        var value = num(m.value)
        var unit = ""
        var detail = ""
        var parts = emptyList<Pair<String, String>>()
        val why: String
        var rec: String? = null
        var drill = false
        val moment: FindingMoment
        val title: String
        val short: String
        when (m.key) {
            "tempoRatio" -> {
                title = "Tempo"; short = "Tempo"; unit = ":1"; moment = FindingMoment.TOP
                if (back != null && down != null) detail = String.format(Locale.US, "Back %.2f s · Down %.2f s", back, down)
                val quick = back != null && guide != null && back < guide.low
                val slowBack = back != null && guide != null && back > guide.high
                why = "How long the backswing takes compared with the downswing, timed from the clubhead." +
                    (if (range?.short == "Yale 2006") " All 12 pros in the Yale study were between 2.5 and 3.5; the other golfers in it averaged about the same but varied far more." else "") +
                    (if (status == FindingStatus.WORK_ON && below && quick) String.format(Locale.US, " Yours is low because the backswing is quick: %.2f s, where the pros' were around %.2f to %.2f s.", back, guide!!.low, guide.high) else "") +
                    (if (status == FindingStatus.WORK_ON && !below && slowBack) String.format(Locale.US, " Yours is high because the backswing is slow: %.2f s, where the pros' were around %.2f to %.2f s.", back, guide!!.low, guide.high) else "")
                if (status == FindingStatus.MATCHES) rec = "Keep this tempo. Nothing to change."
                if (status == FindingStatus.WORK_ON) {
                    drill = true
                    rec = when {
                        below && quick -> "Slow the backswing, not the downswing. Count \"one, two, three\" to the top and \"four\" at impact: $TOUR_TEMPO. Start with half swings."
                        below -> "Keep your backswing and let the downswing go. Count \"one, two, three\" to the top and swing through on \"four\": $TOUR_TEMPO."
                        slowBack -> "Take the club back a little quicker, with no pause at the top. Count \"one, two, three\" to the top and \"four\" at impact: $TOUR_TEMPO."
                        else -> "Count \"one, two, three\" to the top and \"four\" at impact, so the backswing and downswing keep the same rhythm: $TOUR_TEMPO."
                    }
                }
            }
            "clubPlaneBack", "clubPlaneDown" -> {
                val back = m.key == "clubPlaneBack"
                title = if (back) "Club going back" else "Club coming down"
                short = if (back) "Going back" else "Coming down"
                moment = if (back) FindingMoment.GOING_BACK else FindingMoment.COMING_DOWN
                value = num(m.value); unit = "% torso"
                detail = (if (m.value < 0) "under" else "above") + " the plane line"
                val other = all[if (back) "clubPlaneDown" else "clubPlaneBack"]?.value
                fun side(v: Double) = String.format(Locale.US, "%.0f%% of your torso length %s", abs(v), if (v < 0) "under" else "above")
                why = "Where the clubhead is against the blue plane line (the shaft at address) when your hands are a little above hip height " +
                    (if (back) "going back" else "coming down") + ". Pros' clubs are usually well above the line at this point both ways, " +
                    "and come down a little lower than they went back. " +
                    (if (back) "Going back under the line means the club was taken inside; far above means it was lifted or taken outside."
                    else "Coming down far above the line is the usual sign of coming over the top; under it means the club dropped inside.") +
                    " Yours was ${side(m.value)} the line" +
                    (if (other != null) ", and ${side(other)} it ${if (back) "coming down" else "going back"}." else ".") +
                    " Camera height and aim move this number, so film from hand height, pointing down the target line."
                if (status == FindingStatus.MATCHES) rec = "Nothing to change."
                if (status == FindingStatus.WORK_ON) {
                    if (back && below) { drill = true; rec = "Take the club back so the clubhead stays outside your hands until the shaft is level with the ground. A club laid on the ground along your toes helps you see it." }
                    else if (!back && !below) { drill = true; rec = "Start down by letting your trail elbow drop toward your trail hip, so the club comes down lower than it went back." }
                    else rec = "No drill suggested for this side yet. Compare your film with a reference swing."
                }
            }
            "earlyExtension" -> {
                title = "Hips toward ball"; short = "Hips to ball"; unit = "% torso"; moment = FindingMoment.IMPACT
                detail = "address to impact"
                why = "Hips moving toward the ball by impact is called early extension. It takes away room for the arms and usually stands you up through the ball." +
                    if (abs(m.value) < 1.0) " Yours stayed about where they were at address."
                    else String.format(Locale.US, " Yours moved %.1f%% of your torso length %s the ball.", abs(m.value), if (m.value > 0) "toward" else "away from")
                if (status == FindingStatus.MATCHES) rec = "Nothing to change."
                if (status == FindingStatus.WORK_ON) {
                    if (!below) { drill = true; rec = "Set up with your backside lightly touching a chair or wall. Swing slowly and keep touching it until just after impact." }
                    else rec = "No drill suggested for this side yet. Compare your film with a reference swing."
                }
            }
            "spineTiltAddress" -> {
                title = "Spine tilt at address"; short = "Spine tilt"; value = num(m.value) + "°"; moment = FindingMoment.ADDRESS
                detail = "hips to shoulders, from upright"
                why = "How far your upper body leans toward the ball at address. It sets the angle the club swings on."
                if (status == FindingStatus.MATCHES) rec = "Nothing to change."
                if (status == FindingStatus.WORK_ON) {
                    drill = true
                    rec = if (!below) "Stand a little taller at address: bend from the hips only until your arms hang straight down from your shoulders."
                    else "Push your hips back and bend more from the hips, until your arms hang straight down from your shoulders."
                }
            }
            "clubPlaneAngle" -> {
                title = "Shaft angle at address"; short = "Shaft angle"; value = num(m.value) + "°"; moment = FindingMoment.CLUB_START
                detail = "from the ground, ball to hands"
                why = "The club's angle from the ground at address. The blue plane line is drawn along it, and the plane numbers are measured from it."
                if (status == FindingStatus.MATCHES) rec = "Nothing to change."
                if (status == FindingStatus.WORK_ON) { drill = true; rec = "Set the club's sole flat on the ground behind the ball, then let your arms hang and take your grip there." }
            }
            else -> { title = m.label; short = m.label; unit = m.unit; moment = FindingMoment.ADDRESS; why = m.note }
        }
        val recommendation = when (status) {
            FindingStatus.NO_RANGE -> NO_RANGE_REC
            FindingStatus.LOW_CONFIDENCE -> "None. This number is not reliable enough on this swing to judge."
            else -> rec ?: "Nothing to change."
        }
        return Finding(
            m.key, title, short, value, unit, detail, parts, m, range, fromReference, status, null,
            recommendation, drill && status == FindingStatus.WORK_ON, why, moment,
        ) to outside
    }
}
