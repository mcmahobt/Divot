package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.swing.Confidence
import io.github.mcmahobt.golfswing.swing.Finding
import io.github.mcmahobt.golfswing.swing.FindingStatus
import java.util.Locale

/** Short status for a card and the panel. */
private fun statusText(f: Finding, short: Boolean): String = when (f.status) {
    FindingStatus.WORK_ON -> {
        val below = f.range != null && f.m.value < f.range.low
        val side = if (below) "Below" else "Above"
        if (f.fromReference) "$side ${if (short) "range" else "reference range"}" else "$side ${if (short) "range" else "pro range"}"
    }
    FindingStatus.MATCHES -> if (f.fromReference) (if (short) "In range" else "In reference range") else "In pro range"
    FindingStatus.NO_RANGE -> if (short) "No pro range" else "No pro range yet"
    FindingStatus.LOW_CONFIDENCE -> "Low confidence"
    FindingStatus.NOT_MEASURED -> if (short) "Not tracked" else "Not measured: clubhead not tracked"
}

/** One finding in the row under the film; the selected one points down at its panel. */
@Composable
internal fun FindingCard(f: Finding, selected: Boolean, onClick: () -> Unit) {
    val c = findingColor(f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.width(108.dp).clip(RoundedCornerShape(14.dp))
                .background(if (selected) Pal.panel2 else Pal.panel)
                .border(1.5.dp, if (selected) c else Pal.line, RoundedCornerShape(14.dp))
                .clickable(onClickLabel = "Show ${f.title}") { onClick() }
                .semantics { this.selected = selected; contentDescription = listOf(f.title, f.value, f.unit).filter { it.isNotEmpty() }.joinToString(" ") + ", " + statusText(f, false) }
                .padding(horizontal = 9.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                f.rank?.let {
                    Box(Modifier.size(15.dp).clip(RoundedCornerShape(5.dp)).background(Pal.amber), contentAlignment = Alignment.Center) {
                        Text("$it", color = Color(0xFF1B1404), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Text(f.short, color = Pal.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 1.dp)) {
                Text(f.value, color = Pal.text, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (f.unit.isNotEmpty() && f.unit != "% torso") Text(f.unit, color = Pal.soft, fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
                if (f.unit == "% torso") Text("%", color = Pal.soft, fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(c))
                Text(statusText(f, true), color = c, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
            }
        }
        // Pointer joining the selected card to its panel.
        Canvas(Modifier.width(16.dp).height(9.dp)) {
            if (selected) {
                val p = Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                drawPath(p, c)
            }
        }
    }
}

private fun rangeNum(f: Finding, v: Double) = when (f.key) {
    "tempoRatio", "earlyExtension" -> String.format(Locale.US, "%.1f", v)
    else -> String.format(Locale.US, "%.0f", v)
}.replace('-', '\u2212')

/** The tapped finding: recommendation first, then the range, why it matters and confidence. */
@Composable
internal fun FindingPanel(f: Finding, modifier: Modifier) {
    val c = findingColor(f)
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Pal.panel2).border(1.5.dp, c, RoundedCornerShape(18.dp))
            .verticalScroll(rememberScrollState()).padding(horizontal = 13.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.title, color = Pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(
                statusText(f, false), color = c, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
            Text(f.value, color = Pal.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            if (f.unit.isNotEmpty()) Text(" ${f.unit}", color = Pal.soft, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))
            if (f.detail.isNotEmpty()) Text(f.detail, color = Pal.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp, bottom = 5.dp))
        }
        if (f.parts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                f.parts.forEach { (k, v) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(Pal.bg).border(1.dp, Pal.line, RoundedCornerShape(11.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(k, color = Pal.muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(v, color = Pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        // Recommendation, first and set apart.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).background(Color(0x09FFFFFF))) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(c))
            Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                Text(if (f.isDrill) "RECOMMENDATION · ONE FIX" else "RECOMMENDATION", color = c, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp)
                Text(
                    f.recommendation, color = if (f.status == FindingStatus.WORK_ON || f.status == FindingStatus.MATCHES) Pal.text else Pal.soft,
                    fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 3.dp),
                )
                if (f.isDrill) Text("A common coaching drill; the app has not tested it.", color = Pal.muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        f.range?.let { r ->
            val (lo, hi) = if (f.key == "tempoRatio") 1.5 to 4.5 else (r.low - (r.high - r.low)) to (r.high + (r.high - r.low))
            Canvas(Modifier.fillMaxWidth().padding(top = 10.dp).height(12.dp)) {
                fun x(v: Double) = (((v - lo) / (hi - lo)).coerceIn(0.0, 1.0) * size.width).toFloat()
                val th = 9.dp.toPx(); val y = (size.height - th) / 2
                drawRoundRect(Pal.rail, Offset(0f, y), Size(size.width, th), CornerRadius(th / 2))
                drawRoundRect(Pal.green.copy(alpha = 0.45f), Offset(x(r.low), y), Size(x(r.high) - x(r.low), th), CornerRadius(th / 2))
                drawCircle(Color.Black.copy(alpha = 0.35f), 8.5.dp.toPx(), Offset(x(f.m.value), size.height / 2))
                drawCircle(if (f.status == FindingStatus.WORK_ON) Pal.amber else Color.White, 7.dp.toPx(), Offset(x(f.m.value), size.height / 2))
            }
            Text(
                (if (f.fromReference) "Reference " else "Pros ") + "${rangeNum(f, r.low)} to ${rangeNum(f, r.high)} · ${r.who}" + if (r.short.isNotEmpty() && !f.fromReference) " · ${r.short}" else "",
                color = Pal.muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(Modifier.padding(top = 10.dp)) {
            Text("WHY IT MATTERS", color = Color(0xFF5D6762), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, modifier = Modifier.width(78.dp).padding(top = 2.dp))
            Text(f.why, color = Pal.soft, fontSize = 12.5.sp, lineHeight = 17.sp)
        }
        Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.Top) {
            Text("CONFIDENCE", color = Color(0xFF5D6762), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, modifier = Modifier.width(78.dp).padding(top = 2.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val n = when (f.m.confidence) { Confidence.HIGH -> 3; Confidence.MEDIUM -> 2; Confidence.LOW -> 1 }
                    val on = if (n == 1) Pal.amber else Pal.green
                    repeat(3) { i -> Box(Modifier.padding(end = 2.dp).width(4.dp).height(10.dp).clip(RoundedCornerShape(1.dp)).background(if (i < n) on else Color(0xFF2B3236))) }
                    Text(f.m.confidence.name.lowercase().replaceFirstChar { it.uppercase() }, color = Pal.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                }
                if (f.m.reason.isNotEmpty()) Text(f.m.reason, color = Pal.soft, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
