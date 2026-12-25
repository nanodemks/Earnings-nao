package az.pdr.earning

import android.app.TimePickerDialog
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Shift(val date: String, val start: String, val brk: Double = 0.0, val breakAt: Long = 0) {
    fun began() = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(start))
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    fun breakMins(now: Long) = brk + if (breakAt > 0) maxOf(0L, now - breakAt) / 60000.0 else 0.0
    fun netMins(now: Long) = maxOf(0.0, (now - began()) / 60000.0 - breakMins(now)).toInt()
}

fun workedMins(start: String, end: String, brk: Int): Int {
    val a = LocalTime.parse(start).toSecondOfDay() / 60
    val b = LocalTime.parse(end).toSecondOfDay() / 60
    return (if (b > a) b - a else b + 1440 - a) - brk
}

fun clock(mins: Int): String = "%02d:%02d".format(Locale.US, mins / 60, mins % 60)
private fun timeNow() = clock(LocalTime.now().toSecondOfDay() / 60)

class Undo(val text: String, val run: () -> Unit)

class ShiftState(context: Context) {
    private val prefs = context.getSharedPreferences("shift", Context.MODE_PRIVATE)
    var shift by mutableStateOf(read())
        private set
    var undo by mutableStateOf<Undo?>(null)
    var sheet by mutableStateOf(false)

    private fun read(): Shift? {
        val date = prefs.getString("date", null) ?: return null
        return Shift(date, prefs.getString("start", "")!!, prefs.getFloat("brk", 0f).toDouble(), prefs.getLong("breakAt", 0))
    }

    fun put(value: Shift?) {
        shift = value
        prefs.edit().apply {
            if (value == null) clear()
            else putString("date", value.date).putString("start", value.start)
                .putFloat("brk", value.brk.toFloat()).putLong("breakAt", value.breakAt)
        }.apply()
    }

    fun clockIn() {
        val start = timeNow()
        put(Shift(LocalDate.now().toString(), start))
        undo = Undo("سُجّل الدخول ${ltr(start)}") { put(null) }
    }

    fun toggleBreak() {
        val s = shift ?: return
        val now = System.currentTimeMillis()
        put(if (s.breakAt > 0) s.copy(brk = s.breakMins(now), breakAt = 0) else s.copy(breakAt = now))
    }

    fun setStart(start: String) {
        val s = shift ?: return
        var next = s.copy(start = start)
        if (next.began() > System.currentTimeMillis()) next = next.copy(date = LocalDate.parse(s.date).minusDays(1).toString())
        if (next.breakAt > 0) next = next.copy(breakAt = maxOf(next.breakAt, next.began()))
        put(next)
    }

    fun drop() {
        val old = shift
        sheet = false
        put(null)
        undo = Undo("أُلغيت الوردية") { put(old) }
    }
}

fun pickTime(context: Context, value: String, onPick: (String) -> Unit) {
    val t = if (value.isEmpty()) LocalTime.now() else LocalTime.parse(value)
    TimePickerDialog(context, { _, h, m -> onPick(clock(h * 60 + m)) }, t.hour, t.minute, true).show()
}

@Composable
fun ShiftBar(state: ShiftState, now: Long) {
    val p = LocalPalette.current
    val context = LocalContext.current
    state.undo?.let { undo ->
        LaunchedEffect(undo) {
            delay(7000)
            state.undo = null
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(undo.text, Modifier.weight(1f))
            Tap({ undo.run(); state.undo = null }, p.card) { Text("تراجع", fontWeight = FontWeight.Bold) }
        }
    }
    val s = state.shift ?: return
    if (now - s.began() > 16 * 3_600_000L) Text("مضى وقت طويل على الدخول. تأكد من وقت الخروج.", color = p.red, fontSize = 12.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Tap({ pickTime(context, s.start, state::setStart) }, p.card) { Text("دخلت ${ltr(s.start)} ✎") }
        Tap(state::toggleBreak, p.card) { Text(if (s.breakAt > 0) "أنهِ الاستراحة" else "استراحة") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShiftSheet(state: ShiftState, shift: Shift, currency: String, rate: Int, scope: CoroutineScope, onChanged: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val opened = remember { System.currentTimeMillis() }
    val over = opened - shift.began() > 24 * 3_600_000L
    var end by remember { mutableStateOf(if (over) "" else timeNow()) }
    var brk by remember { mutableStateOf(shift.breakMins(opened).roundToInt().takeIf { it > 0 }?.toString() ?: "") }
    var saving by remember { mutableStateOf(false) }
    val pause = brk.toIntOrNull() ?: 0
    val mins = if (end.isEmpty()) 0 else workedMins(shift.start, end, pause)
    val row = RecordRow(0, opened, "work", shift.date, shift.start, end, pause.toDouble(), mins.toDouble(), rate, 0, false, "", 0)

    fun save() {
        saving = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Store.add(context, row) } }
                .onSuccess { id ->
                    state.sheet = false
                    state.put(null)
                    onChanged()
                    state.undo = Undo("حُفظ اليوم") {
                        scope.launch {
                            withContext(Dispatchers.IO) { Store.remove(context, id) }
                            state.put(shift)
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

    ModalBottomSheet(
        onDismissRequest = { state.sheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card, contentColor = p.ink
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(Modifier.padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("تسجيل الخروج", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pickTime(context, shift.start, state::setStart) }, Modifier.weight(1f)) {
                        Text("الدخول ${ltr(shift.start)}")
                    }
                    OutlinedButton({ pickTime(context, end) { end = it } }, Modifier.weight(1f)) {
                        Text("الخروج ${ltr(end.ifEmpty { "--:--" })}")
                    }
                }
                if (over) Text("مضى أكثر من 24 ساعة على الدخول. اختر وقت الخروج الصحيح.", color = p.red, fontSize = 12.sp)
                OutlinedTextField(
                    brk, { brk = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(),
                    label = { Text("الاستراحة بالدقائق") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (end.isEmpty()) "" else if (mins > 0) "المدة ${ltr(clock(mins))}" else "راجع الوقت أو الاستراحة")
                    if (mins > 0) Text(ltr("${num(pay(row))} $currency"), color = p.money, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    ::save, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = mins > 0 && !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = p.green, contentColor = p.onGreen)
                ) { Text("احفظ اليوم", fontWeight = FontWeight.Bold) }
                TextButton(state::drop) { Text("ألغِ الوردية", color = p.red) }
            }
        }
    }
}
