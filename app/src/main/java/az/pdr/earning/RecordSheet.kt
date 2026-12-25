package az.pdr.earning

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val types = listOf("كريدي", "يوم عمل", "عن بعد")

private fun digits(time: String) = time.filter(Char::isDigit)
private fun time(d: String) = "${d.take(2)}:${d.drop(2)}"
private fun shown(d: String) = d.padEnd(4, '-').let { "${it.take(2)}:${it.drop(2)}" }

private fun span(date: String, start: String, end: String): LongRange? = runCatching {
    val from = LocalDate.parse(date).toEpochDay() * 1440 + LocalTime.parse(start).toSecondOfDay() / 60
    from until from + workedMins(start, end, 0)
}.getOrNull()

private fun typeDigit(current: String, k: Char): String {
    val s = if (current.isEmpty() && k > '2') "0" else current
    val n = s + k
    val bad = n.length > 4 || (n.length == 2 && n.toInt() > 23) || (n.length == 3 && k > '5')
    return if (bad) current else n
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordSheet(
    shifts: ShiftState, edit: RecordRow?, shift: Shift?, data: Snapshot?, rate: Int,
    scope: CoroutineScope, onClose: () -> Unit, onChanged: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val opened = remember { System.currentTimeMillis() }
    val over = shift != null && opened - shift.began() > 24 * 3_600_000L
    val today = LocalDate.now()

    var type by remember {
        mutableIntStateOf(if (shift != null) 1 else if (edit == null || edit.type != "work") 0 else if (edit.remote) 2 else 1)
    }
    var date by remember {
        mutableStateOf(runCatching { LocalDate.parse(shift?.date ?: edit!!.date) }.getOrDefault(today))
    }
    var amount by remember {
        mutableStateOf(if (edit != null && (edit.type != "work" || edit.remote)) num(edit.cents).replace(",", "") else "")
    }
    var from by remember { mutableStateOf(digits(shift?.start ?: edit?.startTime ?: "")) }
    var to by remember {
        mutableStateOf(digits(if (shift != null) { if (over) "" else clock(LocalTime.now().toSecondOfDay() / 60) } else edit?.endTime ?: ""))
    }
    var brk by remember {
        mutableStateOf((shift?.breakMins(opened) ?: edit?.brk ?: 0.0).toInt().takeIf { it > 0 }?.toString() ?: "")
    }
    var note by remember { mutableStateOf(edit?.note ?: "") }
    var field by remember { mutableIntStateOf(if (shift != null) 1 else 0) }
    var fresh by remember { mutableStateOf(true) }
    var writing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val timed = from.length == 4 && to.length == 4
    val kept = edit != null && edit.type == "work" && !edit.remote && edit.startTime.isEmpty() && from.isEmpty() && to.isEmpty()
    val mins = when {
        type != 1 -> 0.0
        timed -> maxOf(0, workedMins(time(from), time(to), brk.toIntOrNull() ?: 0)).toDouble()
        kept -> edit!!.mins
        else -> 0.0
    }
    val usedRate = edit?.rate?.takeIf { it > 0 } ?: rate
    val cents = if (type == 1) 0L else Math.round((amount.toDoubleOrNull() ?: 0.0) * 100)
    val value = if (type == 1) Math.round(mins * usedRate * 100 / 60) else cents

    val mine = if (type == 1 && timed) span(date.toString(), time(from), time(to)) else null
    val clash = mine?.let { m ->
        fun hits(o: LongRange) = m.first <= o.last && o.first <= m.last
        val other = data?.records?.firstOrNull { r ->
            r.n != edit?.n && r.type == "work" && !r.remote && r.deletedAt == 0L &&
                span(r.date, r.startTime, r.endTime)?.let(::hits) == true
        }
        val open = shifts.shift?.takeIf { shift == null }
        if (other != null) "يتداخل مع سجل ${ltr("${other.startTime}–${other.endTime}")}"
        else if (open != null && span(open.date, open.start, clock(LocalTime.now().toSecondOfDay() / 60))?.let(::hits) == true) "يتداخل مع الوردية الجارية"
        else null
    }
    val warning = clash ?: if (mins > 14 * 60) "مدة طويلة، راجع الوقت" else null

    fun press(k: Char) {
        if (type != 1) {
            amount = when {
                k == '⌫' -> amount.dropLast(1)
                (k == '.' && '.' in amount) || amount.length >= 7 || Regex("\\.\\d\\d$").containsMatchIn(amount) -> amount
                else -> amount + k
            }
            return
        }
        if (k == '.') return
        val current = listOf(from, to, brk)[field]
        val next = if (k == '⌫') current.dropLast(1) else {
            val base = if (fresh) "" else current
            if (field == 2) (base + k).takeLast(3) else typeDigit(base, k)
        }
        fresh = false
        when (field) { 0 -> from = next; 1 -> to = next; else -> brk = next }
        if (field == 0 && k != '⌫' && next.length == 4) { field = 1; fresh = true }
    }

    fun store(row: RecordRow, message: String, revert: suspend (Long) -> Unit) {
        saving = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Store.put(context, row) } }
                .onSuccess { id ->
                    if (shift != null) shifts.put(null)
                    onClose()
                    onChanged()
                    shifts.undo = Undo(message) {
                        scope.launch {
                            withContext(Dispatchers.IO) { revert(id) }
                            if (shift != null) shifts.put(shift)
                            onChanged()
                        }
                    }
                }
                .onFailure {
                    saving = false
                    Toast.makeText(context, "تعذر الحفظ: ${it.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    fun save() {
        val work = type == 1
        val base = edit ?: RecordRow(0, opened, "work", "", "", "", 0.0, 0.0, 0, 0, false, "", 0)
        val row = base.copy(
            type = if (type == 0) "adv" else "work", date = date.toString(),
            startTime = if (work && timed) time(from) else "", endTime = if (work && timed) time(to) else "",
            brk = if (work) brk.toDoubleOrNull() ?: 0.0 else 0.0, mins = mins,
            rate = if (work) usedRate else 0, cents = cents, remote = type == 2, note = note.trim()
        )
        store(row, "حُفظ") { id -> if (edit == null) Store.remove(context, id) else Store.put(context, edit); Unit }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card, contentColor = p.ink
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp).imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (shift != null) Text("تسجيل الخروج", fontWeight = FontWeight.Bold)
                else Row(Modifier.fillMaxWidth().background(p.chip, RoundedCornerShape(16.dp)).padding(4.dp)) {
                    types.forEachIndexed { i, title ->
                        Cell(Modifier.weight(1f), if (i == type) p.card else p.chip, { type = i; fresh = true }) {
                            Text(title, color = if (i == type) p.ink else p.sub, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Arrow("اليوم السابق", "M9 6l6 6-6 6") { date = date.minusDays(1) }
                    TextButton({
                        DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                    }) {
                        Text(if (date == today) "اليوم" else if (date == today.minusDays(1)) "أمس" else date.format(day), color = p.ink, fontWeight = FontWeight.Bold)
                    }
                    Arrow("اليوم التالي", "M15 6l-6 6 6 6") { if (date < today) date = date.plusDays(1) }
                    Spacer(Modifier.weight(1f))
                    if (edit != null) TextButton(
                        { store(edit.copy(deletedAt = opened), "حُذف إلى السلة") { Store.put(context, edit) } }, enabled = !saving
                    ) { Text("احذف", color = p.red) }
                    if (shift != null) TextButton(shifts::drop) { Text("ألغِ الوردية", color = p.red) }
                }
                Text(
                    ltr("${if (type == 0) "−" else "+"}${if (type == 1) num(value) else amount.ifEmpty { "0" }} ${data?.currency ?: "DH"}"),
                    color = if (value == 0L) p.sub else if (type == 0) p.red else p.money,
                    fontSize = 44.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold
                )
                if (type == 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("من" to ltr(shown(from)), "إلى" to ltr(shown(to)), "استراحة" to "${brk.ifEmpty { "0" }} د").forEachIndexed { i, (title, text) ->
                            val on = i == field
                            Surface(
                                onClick = { field = i; fresh = true; focus.clearFocus() }, modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp), color = if (on) p.chip else p.card, contentColor = p.ink,
                                border = BorderStroke(1.5.dp, if (on) p.ink else p.line)
                            ) {
                                Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(title, color = p.sub, fontSize = 12.sp)
                                    Text(text, fontSize = 20.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Text(
                        warning ?: if (over && to.isEmpty()) "مضى أكثر من 24 ساعة. اكتب وقت الخروج." else if (mins > 0) "المدة ${ltr(clock(mins.toInt()))}" else "اكتب الوقت بأربعة أرقام",
                        color = if (warning != null) p.red else p.sub, fontSize = 13.sp
                    )
                }
                BasicTextField(
                    note, { note = it }, Modifier.fillMaxWidth().onFocusChanged { writing = it.isFocused }.padding(vertical = 12.dp),
                    textStyle = TextStyle(color = p.ink, fontSize = 15.sp, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(p.ink),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.Center) {
                            if (note.isEmpty()) Text("أضف ملاحظة", color = p.sub)
                            inner()
                        }
                    }
                )
                HorizontalDivider(color = p.line)
                if (!writing) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Column {
                        listOf("123", "456", "789", ".0⌫").forEach { line ->
                            Row {
                                line.forEach { k ->
                                    Cell(Modifier.weight(1f), p.card, { press(k) }) {
                                        Text(if (k == '.' && type == 1) "" else k.toString(), fontSize = 26.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }
                        }
                    }
                }
                Button(
                    ::save, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = value > 0 && !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = p.green, contentColor = p.onGreen),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(if (warning != null) "احفظ رغم ذلك" else if (edit != null) "احفظ التعديل" else "احفظ ${types[type]}", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun Cell(modifier: Modifier, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit, content: @Composable () -> Unit) =
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp), color = color, contentColor = LocalPalette.current.ink) {
        Box(Modifier.heightIn(min = 50.dp), contentAlignment = Alignment.Center) { content() }
    }

@Composable
private fun Arrow(label: String, path: String, onClick: () -> Unit) =
    IconButton(onClick, Modifier.semantics { contentDescription = label }) { Glyph(path) }
