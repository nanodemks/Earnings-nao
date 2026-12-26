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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Shift(val date: String, val start: String, val brk: Double = 0.0, val breakAt: Long = 0) {
    fun began() = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(start))
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    fun breakMins(now: Long) = brk + if (breakAt > 0) maxOf(0L, now - breakAt) / 60000.0 else 0.0
    fun netMins(now: Long) = maxOf(0.0, (now - began()) / 60000.0 - breakMins(now)).toInt()
}

fun workedMins(start: String, end: String, brk: Int): Int {
    val a = LocalTime.parse(start).toSecondOfDay() / 60
    val b = LocalTime.parse(end).toSecondOfDay() / 60
    return maxOf(0, (if (b > a) b - a else b + 1440 - a) - brk)
}

fun clock(mins: Int): String = "%02d:%02d".format(Locale.US, mins / 60, mins % 60)
private fun timeNow() = clock(LocalTime.now().toSecondOfDay() / 60)

class Undo(val text: String, val run: () -> Unit)

class ShiftState(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("shift", Context.MODE_PRIVATE)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveMutex = Mutex()
    var shift by mutableStateOf(readLegacy())
        private set
    var undo by mutableStateOf<Undo?>(null)
    var sheet by mutableStateOf(false)

    private fun readLegacy(): Shift? {
        val date = prefs.getString("date", null) ?: return null
        val start = prefs.getString("start", null).orEmpty()
        if (start.isBlank()) return null
        return Shift(date, start, prefs.getFloat("brk", 0f).toDouble(), prefs.getLong("breakAt", 0))
    }

    fun applyFromDb(value: Shift?) {
        shift = value
    }

    fun put(value: Shift?) {
        shift = value
        ioScope.launch {
            saveMutex.withLock {
                runCatching {
                    EarningRepository.get(appContext).saveActiveShift(value)
                    WidgetUpdater.syncFromRoomBlocking(appContext)
                }
            }
        }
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
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val candidateToday = s.copy(date = today.toString(), start = start)
        var next = if (candidateToday.began() <= now) {
            candidateToday
        } else {
            s.copy(date = today.minusDays(1).toString(), start = start)
        }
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
fun ShiftBar(state: ShiftState, now: Long, alertHours: Int = 16, showBreak: Boolean = true) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val undo = state.undo
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(7000)
            state.undo = null
        }
    }
    val motion = LocalMotionLevel.current
    androidx.compose.animation.AnimatedVisibility(
        visible = undo != null,
        enter = AppMotion.sectionEnter(motion),
        exit = AppMotion.sectionExit(motion)
    ) {
        undo?.let { current ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.card,
                contentColor = p.ink,
                border = androidx.compose.foundation.BorderStroke(1.dp, p.edge),
                shadowElevation = 6.dp
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(current.text, Modifier.weight(1f), style = AppType.Body)
                    Tap(
                        onClick = { current.run(); state.undo = null },
                        color = p.chip,
                        modifier = Modifier.testTag("undo_button")
                    ) {
                        Glyph(IconPaths.Restore, size = 16.dp)
                        Text("تراجع", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
    val s = state.shift ?: return
    if (now - s.began() > alertHours * 3_600_000L) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = p.warn,
            contentColor = p.warnInk
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Glyph(IconPaths.Warning, size = 18.dp, color = p.warnInk)
                Text(
                    "مضى أكثر من $alertHours ساعة على الدخول. تأكد من وقت الخروج.",
                    style = AppType.Label.copy(fontWeight = FontWeight.Medium)
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tap(
            onClick = { pickTime(context, s.start, state::setStart) },
            color = p.card,
            modifier = Modifier.weight(1f)
        ) {
            Glyph(IconPaths.Edit, size = 16.dp, color = p.sub)
            Text("دخلت ${ltr(s.start)}", style = AppType.Numeral)
        }
        if (showBreak) {
            Tap(
                onClick = state::toggleBreak,
                color = if (s.breakAt > 0) p.warn else p.card,
                ink = if (s.breakAt > 0) p.warnInk else p.ink
            ) {
                Text(
                    if (s.breakAt > 0) "أنهِ الاستراحة" else "استراحة",
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}
