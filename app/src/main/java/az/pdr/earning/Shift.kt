package az.pdr.earning

import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay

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
        Surface(shape = RoundedCornerShape(16.dp), color = p.card, contentColor = p.ink, shadowElevation = 6.dp) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(undo.text, Modifier.weight(1f))
                Tap({ undo.run(); state.undo = null }, p.card) { Text("تراجع", fontWeight = FontWeight.Bold) }
            }
        }
    }
    val s = state.shift ?: return
    if (now - s.began() > 16 * 3_600_000L) Text("مضى وقت طويل على الدخول. تأكد من وقت الخروج.", Modifier.background(p.card, RoundedCornerShape(8.dp)).padding(8.dp, 4.dp), color = p.red, fontSize = 12.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Tap({ pickTime(context, s.start, state::setStart) }, p.card) { Text("دخلت ${ltr(s.start)} ✎") }
        Tap(state::toggleBreak, p.card) { Text(if (s.breakAt > 0) "أنهِ الاستراحة" else "استراحة") }
    }
}

