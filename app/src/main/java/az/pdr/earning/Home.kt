package az.pdr.earning

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlinx.coroutines.withContext

private val number = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
internal val day = DateTimeFormatter.ofPattern("EEEE، d MMMM", Locale.forLanguageTag("ar"))
internal fun num(cents: Long) = number.format(cents / 100.0)
internal fun ltr(text: String) = "\u2066$text\u2069"
internal fun pay(r: RecordRow) = if (r.remote) r.cents else Math.round(r.mins * r.rate * 100 / 60)

@Composable
fun Home(onSettings: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    var data by remember { mutableStateOf<Snapshot?>(null) }
    var message by remember { mutableStateOf("جارٍ القراءة…") }
    val shifts = remember { ShiftState(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        withContext(Dispatchers.IO) { runCatching { Store.load(context) } }
            .onSuccess { data = it; message = if (it == null) "لا توجد بيانات. افتح الإعدادات ثم «استيراد»." else "" }
            .onFailure { message = "تعذرت قراءة البيانات: ${it.message}" }
    }
    val soon: () -> Unit = { Toast.makeText(context, "يعمل في مرحلة لاحقة", Toast.LENGTH_SHORT).show() }

    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RecordRow?>(null) }

    Scaffold(containerColor = p.bg, contentColor = p.ink, bottomBar = { Dock(soon, shifts) { adding = true } }) { insets ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = insets.calculateTopPadding() + 12.dp, bottom = insets.calculateBottomPadding() + 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("العمل", Modifier.weight(1f), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Tap(onSettings, p.card, Modifier.semantics { contentDescription = "الإعدادات" }, radius = 50) {
                        Glyph("M4 8h9M17 8h3M4 16h3M11 16h9M15 6v4M9 14v4")
                    }
                }
            }
            val s = data
            if (s == null) item { Text(message, color = p.sub) }
            else {
                item { Due(Backup.summarize(s), soon) }
                val records = s.records.filter { it.batch == 0L && it.deletedAt == 0L }.groupBy { it.date }
                val jobs = s.jobs.filter { it.batch == 0L && it.deletedAt == 0L }.groupBy { it.date }
                val days = (records.keys + jobs.keys).sortedDescending()
                if (days.isEmpty()) item { Text("لا سجلات في الفترة الحالية.", color = p.sub) }
                items(days, key = { it }) { Day(it, records[it].orEmpty(), jobs[it].orEmpty(), s.currency) { row -> editing = row } }
            }
        }
    }
    val open = shifts.shift
    if (adding || editing != null || (shifts.sheet && open != null)) {
        val rate = data?.let { JSONObject(it.header).optInt("rate", 10) }?.takeIf { it > 0 } ?: 10
        RecordSheet(
            shifts, editing, if (shifts.sheet) open else null, data, rate, scope,
            onClose = { adding = false; editing = null; shifts.sheet = false }
        ) { version++ }
    }
}

@Composable
private fun Due(s: Summary, soon: () -> Unit) {
    val p = LocalPalette.current
    Panel {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(p.green))
                Text("المستحق الآن", Modifier.weight(1f).padding(start = 6.dp), color = p.sub)
                Tap(soon, p.card) { Text("✓ استلمت الدفعة", fontWeight = FontWeight.Bold) }
            }
            Text(ltr("${num(s.due)} ${s.currency}"), fontSize = 40.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            if (s.carry != 0L) Text("منها مرحَّل ${ltr(num(s.carry))}", color = p.sub, fontSize = 12.sp)
            HorizontalDivider(color = p.line)
            Row(Modifier.height(IntrinsicSize.Min)) {
                Stat("الأجور", "${num(s.current.work)} ${s.currency}", p.ink, Modifier.weight(1f))
                VerticalDivider(color = p.line)
                Stat("الكريدي", "−${num(s.current.advances)} ${s.currency}", p.red, Modifier.weight(1f).padding(start = 16.dp))
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) = Column(modifier) {
    Text(label, color = LocalPalette.current.sub, fontSize = 12.sp)
    Text(ltr(value), color = color, fontSize = 17.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
}

@Composable
private fun Day(date: String, records: List<RecordRow>, jobs: List<JobRow>, currency: String, onEdit: (RecordRow) -> Unit) {
    val p = LocalPalette.current
    val wage = records.filter { it.type == "work" }.sumOf { pay(it) }
    val total = jobs.sumOf { it.cents }
    Panel {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(runCatching { LocalDate.parse(date).format(day) }.getOrDefault(date), Modifier.weight(1f), fontWeight = FontWeight.Bold)
            if (wage > 0 && total > 0) {
                val r = total.toDouble() / wage
                Surface(shape = RoundedCornerShape(8.dp), color = if (r > 1) p.warn else p.chip, contentColor = if (r > 1) p.warnInk else p.ink) {
                    Text(
                        ltr("${if (r > 1) "▲" else "▼"} ${"%.1f".format(Locale.US, r)}×"),
                        Modifier.padding(10.dp, 2.dp), fontSize = 12.sp, fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
        HorizontalDivider(color = p.line)
        Row(Modifier.height(IntrinsicSize.Min)) {
            Side("السجل", p.green, "${num(wage)} $currency", p.card, Modifier.weight(1f)) {
                records.forEachIndexed { i, r ->
                    val work = r.type == "work"
                    Entry(
                        i,
                        if (!work) "كريدي" else if (r.remote) "عمل عن بعد" else "عمل بالمحل",
                        if (work) "+${num(pay(r))}" else "−${num(r.cents)}",
                        if (work) p.money else p.red,
                        if (work && r.startTime.isNotEmpty() && r.endTime.isNotEmpty()) ltr("${r.startTime}–${r.endTime}") else r.note,
                        { onEdit(r) }
                    )
                }
            }
            VerticalDivider(color = p.line)
            Side("العناصر", p.amber, "${num(total)} $currency", p.tint, Modifier.weight(1f)) {
                if (jobs.isEmpty()) Text("لا توجد عناصر", Modifier.padding(vertical = 12.dp), color = p.sub, fontSize = 12.sp)
                jobs.forEachIndexed { i, j ->
                    Entry(i, j.dev.ifBlank { j.pr }, num(j.cents), p.ink, if (j.dev.isBlank()) "" else j.pr)
                }
            }
        }
    }
}

@Composable
private fun Side(title: String, dot: Color, total: String, back: Color, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(modifier.fillMaxHeight().background(back)) {
        Row(Modifier.fillMaxWidth().background(p.band).padding(10.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(dot))
            Text(title, Modifier.weight(1f).padding(start = 5.dp), color = p.sub, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(ltr(total), color = p.sub, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        HorizontalDivider(color = p.line)
        Column(Modifier.padding(horizontal = 10.dp), content = content)
    }
}

@Composable
private fun Entry(index: Int, name: String, amount: String, color: Color, sub: String, onClick: (() -> Unit)? = null) {
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).drawBehind {
            if (index > 0) drawLine(
                p.edge, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            )
        }.padding(vertical = 10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(ltr(amount), color = color, fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        if (sub.isNotBlank()) Text(sub, color = p.sub, fontSize = 12.sp)
    }
}

@Composable
private fun Dock(soon: () -> Unit, shifts: ShiftState, onAdd: () -> Unit) {
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(shifts.shift) {
        while (true) {
            now = System.currentTimeMillis()
            delay(5000)
        }
    }
    Column(
        Modifier.navigationBarsPadding().padding(14.dp, 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ShiftBar(shifts, now)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                val s = shifts.shift
                Tap({ if (s == null) shifts.clockIn() else shifts.sheet = true; Unit }, p.card, radius = 50, shadow = 2) {
                    Box(Modifier.size(22.dp).border(3.dp, p.ink, CircleShape), contentAlignment = Alignment.Center) {
                        if (s == null) Box(Modifier.size(10.dp).border(1.5.dp, p.sub, CircleShape))
                        else Box(Modifier.size(10.dp).background(p.amber, CircleShape))
                    }
                    Text(
                        if (s == null) "دخول العمل" else "${ltr(clock(s.netMins(now)))} · ${if (s.breakAt > 0) "استراحة" else "في العمل"}",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Tap(onAdd, p.card, Modifier.semantics { contentDescription = "إضافة سجل" }, shadow = 4) { Text("···", fontWeight = FontWeight.Bold) }
            Tap(soon, p.green, ink = p.onGreen, shadow = 4) { Text("+ عنصر", fontWeight = FontWeight.Bold) }
        }
        Surface(shape = RoundedCornerShape(26.dp), color = p.card, contentColor = p.ink, border = BorderStroke(1.dp, p.edge), shadowElevation = 8.dp) {
            Row(Modifier.padding(4.dp)) {
                listOf(
                    "اليوم" to "M6 3h12v18H6zM9 8h6M9 12h6M9 16h4",
                    "التقويم" to "M4 6h16v15H4zM4 10h16M8 3v4M16 3v4",
                    "الملخص" to "M5 20v-7M12 20V5M19 20v-10M3 20h18",
                    "الأرشيف" to "M3 4h18v4H3zM5 8v12h14V8M10 12h4"
                ).forEachIndexed { i, (title, icon) ->
                    Surface(
                        onClick = { if (i > 0) soon() }, modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(20.dp), color = if (i == 0) p.chip else p.card, contentColor = p.ink
                    ) {
                        Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Glyph(icon)
                            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = p.card, contentColor = p.ink, border = BorderStroke(1.dp, p.line)
    ) { Column(content = content) }
}

@Composable
internal fun Tap(
    onClick: () -> Unit, color: Color, modifier: Modifier = Modifier, ink: Color = LocalPalette.current.ink,
    radius: Int = 12, shadow: Int = 0, content: @Composable RowScope.() -> Unit
) {
    val p = LocalPalette.current
    Surface(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(radius.dp), color = color,
        contentColor = ink, shadowElevation = shadow.dp,
        border = BorderStroke(1.dp, if (color == p.green) p.green else p.edge)
    ) {
        Row(
            Modifier.heightIn(min = 46.dp).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically, content = content
        )
    }
}

@Composable
internal fun Glyph(data: String) {
    val color = LocalContentColor.current
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(20.dp)) {
        scale(size.width / 24f, Offset.Zero) {
            drawPath(path, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
