package com.focusguard.app.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusguard.app.ui.theme.Fg
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Chart chrome for the dark surface: recessive hairlines, muted axis text. Text never wears series colors. */
object ChartColors {
    val Grid = Color(0xFF2B2838)
    val Baseline = Color(0xFF3B3749)
    val Axis = Fg.TextDim

    /** Categorical slots 1-5 (validated: dark mode on #17151F, all checks pass). Fixed order, never cycled. */
    val Series = listOf(Color(0xFF3987E5), Color(0xFFD95926), Color(0xFF199E70), Color(0xFFC98500), Color(0xFFD55181))
}

private val BarMax = 24.dp
private val BarRadius = 4.dp
private val Gap = 2.dp
private val AxisGutter = 36.dp
private val XLabelSpace = 20.dp

/**
 * Clean axis maximum = 3 × a "nice" step, so every gridline (0 / step / 2·step / 3·step) lands on a round number.
 * Empty data gets 0/1/2/3.
 */
fun niceMax(v: Float): Float {
    if (v <= 0f) return 3f
    val raw = v / 3f
    val mag = 10.0.pow(floor(log10(raw.toDouble()))).toFloat()
    val step = listOf(1f, 2f, 2.5f, 5f, 10f).map { it * mag }.first { it * 3f >= v - 1e-4f }
    return step * 3f
}

/** Bar with a 4dp rounded data-end and a square base on the baseline. */
private fun DrawScope.columnBar(x: Float, top: Float, width: Float, bottom: Float, color: Color, roundTop: Boolean) {
    if (bottom - top <= 0.5f) return
    val r = if (roundTop) minOf(BarRadius.toPx(), (bottom - top), width / 2) else 0f
    val path = Path().apply {
        addRoundRect(
            RoundRect(
                left = x, top = top, right = x + width, bottom = bottom,
                topLeftCornerRadius = CornerRadius(r), topRightCornerRadius = CornerRadius(r),
                bottomRightCornerRadius = CornerRadius.Zero, bottomLeftCornerRadius = CornerRadius.Zero,
            ),
        )
    }
    drawPath(path, color)
}

/** Shared frame: hairline grid at 0/⅓/⅔/max, y labels in the left gutter, x labels below. */
@Composable
private fun ChartFrame(
    max: Float,
    xLabels: List<String>,
    axisFormat: (Float) -> String,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier,
    height: androidx.compose.ui.unit.Dp,
    drawBars: DrawScope.(left: Float, slot: Float, plotBottom: Float, plotHeight: Float) -> Unit,
    drawOverlay: (DrawScope.(left: Float, plotBottom: Float, plotHeight: Float) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = ChartColors.Axis, fontSize = 11.sp)
    val n = xLabels.size
    Canvas(
        modifier.fillMaxWidth().height(height).pointerInput(n) {
            detectTapGestures { off ->
                val left = AxisGutter.toPx()
                val slot = (size.width - left) / n
                val idx = ((off.x - left) / slot).toInt()
                onSelect(if (idx !in 0 until n || idx == selected) null else idx)
            }
        },
    ) {
        val left = AxisGutter.toPx()
        val plotBottom = size.height - XLabelSpace.toPx()
        val plotTop = 6.dp.toPx()
        val plotHeight = plotBottom - plotTop
        val slot = (size.width - left) / n

        for (i in 0..3) {
            val y = plotBottom - plotHeight * i / 3f
            drawLine(if (i == 0) ChartColors.Baseline else ChartColors.Grid, Offset(left, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            val label = measurer.measure(axisFormat(max * i / 3f), axisStyle)
            drawText(label, topLeft = Offset(left - label.size.width - 6.dp.toPx(), y - label.size.height / 2f))
        }
        drawBars(left, slot, plotBottom, plotHeight)
        drawOverlay?.invoke(this, left, plotBottom, plotHeight)
        xLabels.forEachIndexed { i, s ->
            val st = if (i == selected) axisStyle.copy(color = Fg.Text) else axisStyle
            val l = measurer.measure(s, st)
            drawText(l, topLeft = Offset(left + slot * i + slot / 2 - l.size.width / 2f, plotBottom + 4.dp.toPx()))
        }
    }
}

/**
 * Single-series column chart (one hue, no legend: the card title names it). The current period is in the accent,
 * earlier periods in the de-emphasised step of the same hue. Tap a column for its exact value.
 */
@Composable
fun ColumnChart(
    values: List<Float>,
    xLabels: List<String>,
    valueFormat: (Float) -> String,
    axisFormat: (Float) -> String,
    modifier: Modifier = Modifier,
    highlight: Int = values.lastIndex,
    reference: Float? = null,
    referenceLabel: String? = null,
    tooltipLabels: List<String> = xLabels,
) {
    var selected by remember { mutableStateOf<Int?>(null) }
    val max = niceMax(maxOf(values.maxOrNull() ?: 0f, reference ?: 0f))
    val measurer = rememberTextMeasurer()
    Column(modifier) {
        TooltipLine(selected?.let { "${tooltipLabels[it]} · ${valueFormat(values[it])}" })
        ChartFrame(max, xLabels, axisFormat, selected, { selected = it }, Modifier, 170.dp, drawBars = { left, slot, bottom, h ->
            val w = minOf(BarMax.toPx(), slot * 0.56f)
            values.forEachIndexed { i, v ->
                val color = when {
                    selected == i -> Fg.Accent
                    selected == null && i == highlight -> Fg.Accent
                    else -> Fg.Accent.copy(alpha = 0.42f)
                }
                columnBar(left + slot * i + (slot - w) / 2, bottom - h * (v / max), w, bottom, color, roundTop = true)
            }
        }, drawOverlay = if (reference != null && reference > 0f) { { left, bottom, h ->
            val y = bottom - h * (reference / max)
            drawLine(Fg.TextDim.copy(alpha = 0.7f), Offset(left, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            if (referenceLabel != null) {
                val l = measurer.measure(referenceLabel, TextStyle(color = Fg.TextDim, fontSize = 11.sp))
                drawText(l, topLeft = Offset(size.width - l.size.width, y - l.size.height - 2.dp.toPx()))
            }
        } } else null)
    }
}

/** Stacked columns: one segment per category, fixed slot colors, 2dp surface gaps, rounded top segment only. */
@Composable
fun StackedColumnChart(
    stacks: List<List<Float>>,
    categories: List<String>,
    xLabels: List<String>,
    valueFormat: (Float) -> String,
    modifier: Modifier = Modifier,
    tooltipLabels: List<String> = xLabels,
) {
    var selected by remember { mutableStateOf<Int?>(null) }
    val totals = stacks.map { it.sum() }
    val max = niceMax(totals.maxOrNull() ?: 0f)
    Column(modifier) {
        TooltipLine(
            selected?.let { i ->
                val parts = stacks[i].mapIndexedNotNull { c, v -> if (v > 0f) "${categories[c]} ${valueFormat(v)}" else null }
                "${tooltipLabels[i]} · ${valueFormat(totals[i])}" + if (parts.isNotEmpty()) "  (${parts.joinToString(", ")})" else ""
            },
        )
        ChartFrame(max, xLabels, { valueFormat(it) }, selected, { selected = it }, Modifier, 170.dp, drawBars = { left, slot, bottom, h ->
            val w = minOf(BarMax.toPx(), slot * 0.56f)
            val gap = Gap.toPx()
            stacks.forEachIndexed { i, segs ->
                val x = left + slot * i + (slot - w) / 2
                var y = bottom
                val lastNonZero = segs.indexOfLast { it > 0f }
                segs.forEachIndexed { c, v ->
                    if (v <= 0f) return@forEachIndexed
                    val segH = h * (v / max)
                    val top = y - segH
                    val alpha = if (selected == null || selected == i) 1f else 0.4f
                    columnBar(x, top + if (c == lastNonZero) 0f else gap, w, y, ChartColors.Series[c].copy(alpha = alpha), roundTop = c == lastNonZero)
                    y = top
                }
            }
        })
        Legend(categories.mapIndexed { i, c -> c to ChartColors.Series[i] })
    }
}

/** Legend: swatch beside text; text stays in the text color, never the series color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Legend(items: List<Pair<String, Color>>) {
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (name, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
                Spacer(Modifier.width(6.dp))
                Text(name, color = Fg.TextDim, fontSize = 12.sp)
            }
        }
    }
}

/**
 * 24-cell hour-of-day heatmap. Sequential: one hue from near-surface (zero) to the bright accent (most).
 * Tap a cell for its count.
 */
@Composable
fun HourHeatmap(counts: List<Int>, unit: String, modifier: Modifier = Modifier) {
    var selected by remember { mutableStateOf<Int?>(null) }
    val max = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    Column(modifier) {
        TooltipLine(selected?.let { "${hourLabel(it)} – ${hourLabel((it + 1) % 24)} · ${counts[it]} $unit" })
        Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(Gap)) {
            counts.forEachIndexed { h, c ->
                val t = c / max.toFloat()
                val color = if (c == 0) Fg.CardHigh else lerp(Color(0xFF3B2F66), Fg.Accent, t)
                val border = if (selected == h) Modifier.background(Fg.Text) else Modifier
                Box(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(4.dp)).then(border).padding(if (selected == h) 1.5.dp else 0.dp)
                        .clip(RoundedCornerShape(3.dp)).background(color)
                        .pointerInput(h) { detectTapGestures { selected = if (selected == h) null else h } },
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf("12 AM", "6 AM", "12 PM", "6 PM", "").forEachIndexed { i, s ->
                Text(s, color = ChartColors.Axis, fontSize = 11.sp, modifier = Modifier.weight(if (i < 4) 1f else 0.001f))
            }
        }
    }
}

private fun hourLabel(h: Int): String = when {
    h == 0 -> "12 AM"
    h < 12 -> "$h AM"
    h == 12 -> "12 PM"
    else -> "${h - 12} PM"
}

/** Thin horizontal meter used in ranked lists (one hue, fully rounded, no text inside). */
@Composable
fun ThinBar(fraction: Float, modifier: Modifier = Modifier, color: Color = Fg.Accent) {
    Box(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Fg.CardHigh)) {
        if (fraction > 0f) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(8.dp).clip(CircleShape).background(color))
        }
    }
}

@Composable
private fun TooltipLine(text: String?) {
    Text(
        text ?: "Tap the chart for details",
        color = if (text != null) Fg.Text else Fg.TextDim.copy(alpha = 0.7f),
        fontSize = 13.sp,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

/**
 * Month calendar heatmap. Sequential single hue: score 0 (no goal met) -> 1 (all met), grey = no data,
 * outlined = today. Day numbers sit inside the fill in near-black or white by the fill's lightness.
 */
@Composable
fun MonthCalendar(
    scoreOf: (java.time.LocalDate) -> Float?,
    detailOf: (java.time.LocalDate) -> String,
    today: java.time.LocalDate,
    firstDay: java.time.LocalDate,
    modifier: Modifier = Modifier,
) {
    var month by remember { mutableStateOf(java.time.YearMonth.from(today)) }
    var selected by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val firstMonth = java.time.YearMonth.from(firstDay)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val canPrev = month.isAfter(firstMonth)
            val canNext = month.isBefore(java.time.YearMonth.from(today))
            Text(
                "‹", color = if (canPrev) Fg.Text else Fg.CardHigh, fontSize = 26.sp,
                modifier = Modifier.clip(CircleShape).pointerInput(canPrev) { detectTapGestures { if (canPrev) month = month.minusMonths(1) } }.padding(horizontal = 12.dp),
            )
            Text(
                month.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()) + " " + month.year,
                color = Fg.Text, fontSize = 15.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Text(
                "›", color = if (canNext) Fg.Text else Fg.CardHigh, fontSize = 26.sp,
                modifier = Modifier.clip(CircleShape).pointerInput(canNext) { detectTapGestures { if (canNext) month = month.plusMonths(1) } }.padding(horizontal = 12.dp),
            )
        }
        TooltipLine(selected?.let(detailOf))
        Row(Modifier.fillMaxWidth()) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, color = ChartColors.Axis, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        Spacer(Modifier.height(6.dp))
        val lead = month.atDay(1).dayOfWeek.value - 1
        val cells = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth().padding(bottom = Gap), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                (0 until 7).forEach { i ->
                    val date = week.getOrNull(i)
                    Box(Modifier.weight(1f).height(38.dp), contentAlignment = Alignment.Center) {
                        if (date != null) {
                            val future = date.isAfter(today)
                            val beforeStart = date.isBefore(firstDay)
                            val score = if (future || beforeStart) null else scoreOf(date)
                            val fill = when {
                                future || beforeStart -> Color.Transparent
                                score == null -> Fg.CardHigh
                                else -> lerp(Color(0xFF3B2F66), Fg.Accent, score)
                            }
                            val ink = if (score != null && score >= 0.6f) Fg.OnAccent else if (future || beforeStart) Fg.TextDim.copy(alpha = 0.5f) else Fg.Text
                            val ring = if (date == today || date == selected) Modifier.background(Fg.Text, RoundedCornerShape(8.dp)).padding(1.5.dp) else Modifier
                            Box(
                                Modifier.fillMaxWidth().height(38.dp).then(ring).clip(RoundedCornerShape(7.dp)).background(fill)
                                    .pointerInput(date) { detectTapGestures { if (!future && !beforeStart) selected = if (selected == date) null else date } },
                                contentAlignment = Alignment.Center,
                            ) { Text("${date.dayOfMonth}", color = ink, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(Fg.CardHigh))
            Spacer(Modifier.width(6.dp))
            Text("No data", color = Fg.TextDim, fontSize = 12.sp)
            Spacer(Modifier.width(16.dp))
            Text("Fewer goals met", color = Fg.TextDim, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            listOf(0f, 0.34f, 0.67f, 1f).forEach {
                Box(Modifier.padding(end = 3.dp).size(12.dp).clip(RoundedCornerShape(3.dp)).background(lerp(Color(0xFF3B2F66), Fg.Accent, it)))
            }
            Spacer(Modifier.width(3.dp))
            Text("All met", color = Fg.TextDim, fontSize = 12.sp)
        }
    }
}
