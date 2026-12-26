package az.pdr.earning

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun WeekHoursChart(comparison: WeekComparison) {
    val p = LocalPalette.current
    val maxMins = (comparison.bars.maxOfOrNull { it.minutes } ?: 0).coerceAtLeast(60)
    val delta = comparison.deltaMinutes

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ساعات آخر 7 أيام", Modifier.weight(1f), style = AppType.Section, color = p.ink)
                Text(
                    "${ltr(Analytics.formatHoursMinutesCompact(comparison.totalMinutes))} س",
                    style = AppType.Numeral,
                    color = p.ink
                )
            }

            if (comparison.totalMinutes > 0 || comparison.prevTotalMinutes > 0) {
                val (badgeBg, badgeFg, badgeText) = when {
                    delta > 0 -> Triple(p.chip, p.money, "▲ +${ltr(Analytics.formatHoursMinutesCompact(delta))} س عن الأسبوع السابق")
                    delta < 0 -> Triple(p.warn, p.warnInk, "▼ −${ltr(Analytics.formatHoursMinutesCompact(-delta))} س عن الأسبوع السابق")
                    else -> Triple(p.chip, p.sub, "مثل الأسبوع السابق")
                }
                Surface(shape = RoundedCornerShape(10.dp), color = badgeBg) {
                    Text(
                        badgeText,
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                        color = badgeFg
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth().height(126.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                comparison.bars.forEach { bar ->
                    val frac = if (bar.minutes > 0) (bar.minutes.toFloat() / maxMins.toFloat()).coerceIn(0.08f, 1f) else 0.03f
                    val color = when {
                        bar.minutes == 0 -> p.line
                        bar.isMax -> p.amber
                        bar.isToday -> p.green
                        else -> p.ink.copy(alpha = 0.72f)
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Text(
                            if (bar.minutes > 0) ltr(String.format(Locale.US, "%.1f", bar.minutes / 60.0).removeSuffix(".0")) else "",
                            style = AppType.Label.tabular().copy(fontSize = 10.sp),
                            color = p.sub,
                            maxLines = 1
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .fillMaxWidth(0.7f)
                                .height((82f * frac).dp)
                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                                .background(color)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            bar.label,
                            style = AppType.Label.copy(
                                fontSize = 11.sp,
                                fontWeight = if (bar.isToday) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = if (bar.isToday) p.money else p.sub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BalanceEvolutionChart(
    points: List<BalancePoint>,
    gapCents: Long,
    currency: String,
    range: BalanceRange,
    onRange: (BalanceRange) -> Unit
) {
    val p = LocalPalette.current
    var selectedIndex by remember(points, range) { mutableStateOf<Int?>(null) }
    var interactionTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(interactionTick) {
        if (selectedIndex != null) {
            delay(2200)
            selectedIndex = null
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("تطور الرصيد", Modifier.weight(1f), style = AppType.Section, color = p.ink)
                if (points.isNotEmpty()) {
                    Text(
                        Money.formatSigned(points.last().cents, currency),
                        style = AppType.Numeral,
                        color = if (points.last().cents < 0L) p.red else p.money
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BalanceRange.entries.forEach { item ->
                    val selected = range == item
                    Surface(
                        onClick = { onRange(item) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("balance_range_${item.name.lowercase(Locale.US)}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.ink else p.chip,
                        contentColor = if (selected) p.bg else p.ink
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(
                                item.label,
                                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (points.size < 2) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(100.dp)
                        .background(p.tint, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("لا توجد بيانات كافية لرسم المنحنى في هذه الفترة.", style = AppType.Label, color = p.sub)
                }
            } else {
                val epochDays = remember(points) {
                    points.map { runCatching { LocalDate.parse(it.date).toEpochDay() }.getOrDefault(0L) }
                }
                val t0 = epochDays.first()
                val t1 = epochDays.last()
                val vals = points.map { it.cents }
                val maxV = maxOf(vals.maxOrNull() ?: 0L, 0L)
                val minV = minOf(vals.minOrNull() ?: 0L, 0L)
                val span = (maxV - minV).coerceAtLeast(1L).toFloat()

                val activePoint = selectedIndex?.let { points.getOrNull(it) }
                if (activePoint != null) {
                    val dateText = runCatching { LocalDate.parse(activePoint.date).format(day) }.getOrDefault(activePoint.date)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = p.tint,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(dateText, Modifier.weight(1f), style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            if (activePoint.advancesCents > 0L) {
                                Text(
                                    "كريدي ${Money.formatSigned(-activePoint.advancesCents, currency)}",
                                    style = AppType.Label.tabular(),
                                    color = p.red
                                )
                            }
                            Text(
                                Money.formatSigned(activePoint.cents, currency),
                                style = AppType.Numeral,
                                color = if (activePoint.cents < 0L) p.red else p.money
                            )
                        }
                    }
                } else {
                    val high = vals.maxOrNull() ?: 0L
                    val low = vals.minOrNull() ?: 0L
                    Text(
                        "اضغط أو اسحب على الرسم للتفاصيل · الأعلى ${Money.formatSigned(high, currency)} · الأدنى ${Money.formatSigned(low, currency)}",
                        style = AppType.Label.tabular().copy(fontSize = 11.sp),
                        color = p.sub
                    )
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.tint)
                        .pointerInput(points) {
                            fun pickAt(x: Float) {
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                var bestIdx = 0
                                var bestDist = Float.MAX_VALUE
                                for (i in points.indices) {
                                    // RTL timeline: oldest at right (w), newest at left (0)
                                    val px = if (t1 == t0) w / 2f else (t1 - epochDays[i]).toFloat() / (t1 - t0).toFloat() * w
                                    val d = abs(px - x)
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIdx = i
                                    }
                                }
                                selectedIndex = bestIdx
                                interactionTick++
                            }
                            detectTapGestures { offset -> pickAt(offset.x) }
                        }
                        .pointerInput(points) {
                            fun pickAt(x: Float) {
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                var bestIdx = 0
                                var bestDist = Float.MAX_VALUE
                                for (i in points.indices) {
                                    val px = if (t1 == t0) w / 2f else (t1 - epochDays[i]).toFloat() / (t1 - t0).toFloat() * w
                                    val d = abs(px - x)
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIdx = i
                                    }
                                }
                                selectedIndex = bestIdx
                                interactionTick++
                            }
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                pickAt(change.position.x)
                            }
                        }
                ) {
                    Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 14.dp)) {
                        val w = size.width
                        val h = size.height

                        fun xOf(idx: Int): Float =
                            if (t1 == t0) w / 2f else (t1 - epochDays[idx]).toFloat() / (t1 - t0).toFloat() * w

                        fun yOf(cents: Long): Float =
                            ((maxV - cents).toFloat() / span) * h

                        val zeroY = yOf(0L)
                        drawLine(
                            color = p.edge,
                            start = Offset(0f, zeroY),
                            end = Offset(w, zeroY),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                        )

                        val linePath = Path()
                        val areaPath = Path()
                        points.forEachIndexed { i, pt ->
                            val x = xOf(i)
                            val y = yOf(pt.cents)
                            if (i == 0) {
                                linePath.moveTo(x, y)
                                areaPath.moveTo(x, zeroY)
                                areaPath.lineTo(x, y)
                            } else {
                                linePath.lineTo(x, y)
                                areaPath.lineTo(x, y)
                            }
                        }
                        areaPath.lineTo(xOf(points.lastIndex), zeroY)
                        areaPath.close()

                        drawPath(
                            path = areaPath,
                            brush = Brush.verticalGradient(
                                listOf(p.green.copy(alpha = 0.28f), p.green.copy(alpha = 0.02f))
                            )
                        )
                        drawPath(
                            path = linePath,
                            color = p.money,
                            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )

                        if (points.size <= 40) {
                            points.forEachIndexed { i, pt ->
                                if (pt.advancesCents > 0L) {
                                    drawCircle(p.red, radius = 3.dp.toPx(), center = Offset(xOf(i), yOf(pt.cents)))
                                }
                            }
                        }

                        // Highlight latest point
                        drawCircle(p.card, radius = 5.dp.toPx(), center = Offset(xOf(points.lastIndex), yOf(points.last().cents)))
                        drawCircle(p.money, radius = 3.5.dp.toPx(), center = Offset(xOf(points.lastIndex), yOf(points.last().cents)))

                        // Crosshair selection
                        selectedIndex?.takeIf { it in points.indices }?.let { idx ->
                            val sx = xOf(idx)
                            val sy = yOf(points[idx].cents)
                            drawLine(
                                color = p.ink.copy(alpha = 0.45f),
                                start = Offset(sx, 0f),
                                end = Offset(sx, h),
                                strokeWidth = 1.dp.toPx()
                            )
                            drawCircle(p.card, radius = 6.dp.toPx(), center = Offset(sx, sy))
                            drawCircle(p.ink, radius = 4.dp.toPx(), center = Offset(sx, sy))
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(ltr(points.first().date), style = AppType.Label.tabular().copy(fontSize = 11.sp), color = p.sub)
                    Text(ltr(points.last().date), style = AppType.Label.tabular().copy(fontSize = 11.sp), color = p.sub)
                }

                if (gapCents != 0L) {
                    Text(
                        "ملاحظة: وُجد فرق تاريخي بمقدار ${Money.formatSigned(gapCents, currency)} في البيانات المستوردة، وطوبقت نهاية المنحنى مع المستحق الحالي.",
                        style = AppType.Label.copy(fontSize = 11.sp),
                        color = p.warnInk
                    )
                }
            }
        }
    }
}

@Composable
internal fun WageVsItemsChart(bars: List<DayWageVsItems>) {
    val p = LocalPalette.current
    if (bars.isEmpty()) return
    val maxVal = bars.maxOf { maxOf(it.wageCents, it.itemsCents) }.coerceAtLeast(1L)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("الأجر مقابل العناصر لكل يوم", style = AppType.Section, color = p.ink)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(8.dp).background(p.green, CircleShape))
                    Text("الأجر", style = AppType.Label, color = p.sub)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(8.dp).background(p.amber, CircleShape))
                    Text("العناصر", style = AppType.Label, color = p.sub)
                }
            }

            Row(
                Modifier.fillMaxWidth().height(126.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                bars.forEach { d ->
                    val wf = if (d.wageCents > 0L) (d.wageCents.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f) else 0.03f
                    val jf = if (d.itemsCents > 0L) (d.itemsCents.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f) else 0.03f
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Row(
                            Modifier.fillMaxWidth().height(96.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column(
                                Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                Text(
                                    if (d.wageCents > 0L) ltr(Analytics.compactAmount(d.wageCents)) else "",
                                    style = AppType.Label.tabular().copy(fontSize = 9.sp),
                                    color = p.sub,
                                    maxLines = 1
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.9f)
                                        .height((74f * wf).dp)
                                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                        .background(if (d.wageCents > 0L) p.green else p.line)
                                )
                            }
                            Column(
                                Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                Text(
                                    if (d.itemsCents > 0L) ltr(Analytics.compactAmount(d.itemsCents)) else "",
                                    style = AppType.Label.tabular().copy(fontSize = 9.sp),
                                    color = p.sub,
                                    maxLines = 1
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.9f)
                                        .height((74f * jf).dp)
                                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                        .background(if (d.itemsCents > 0L) p.amber else p.line)
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            ltr(d.label),
                            style = AppType.Label.tabular().copy(fontSize = 10.sp),
                            color = p.sub,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
