package az.pdr.earning

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

private val types = listOf("كريدي", "يوم عمل", "عن بعد")

private fun digits(time: String) = time.filter(Char::isDigit)
private fun time(d: String) = "${d.take(2)}:${d.drop(2)}"
private fun shown(d: String) = d.padEnd(4, '-').let { "${it.take(2)}:${it.drop(2)}" }

private fun typeDigit(current: String, k: Char): String {
    val s = if (current.isEmpty() && k > '2') "0" else current
    val n = s + k
    val bad = n.length > 4 || (n.length == 2 && n.toInt() > 23) || (n.length == 3 && k > '5')
    return if (bad) current else n
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordSheet(
    shifts: ShiftState,
    edit: RecordRow?,
    shift: Shift?,
    data: Snapshot?,
    rate: Int,
    scope: CoroutineScope,
    onClose: () -> Unit,
    onChanged: () -> Unit,
    initialDate: LocalDate? = null,
    initialType: Int? = null,
    initialStart: String? = null,
    initialEnd: String? = null,
    initialBreakMins: Int? = null,
    onSaved: (() -> Unit)? = null,
    showRemote: Boolean = true,
    showCredit: Boolean = true,
    showBreak: Boolean = true
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val opened = remember { System.currentTimeMillis() }
    val over = shift != null && opened - shift.began() > 24 * 3_600_000L
    val today = LocalDate.now()

    val saveKey = "${edit?.n ?: -1L}_${shift?.date ?: "none"}_${initialDate?.toString() ?: "none"}_${initialStart ?: ""}_${initialEnd ?: ""}_${initialBreakMins ?: -1}"
    val defaultNewType = when {
        initialType != null -> initialType
        showCredit -> 0
        else -> 1
    }
    var type by rememberSaveable(saveKey) {
        mutableIntStateOf(
            if (shift != null) 1
            else if (edit != null) {
                if (edit.type != "work") 0
                else if (edit.remote) 2
                else 1
            } else defaultNewType
        )
    }
    var dateStr by rememberSaveable(saveKey) {
        mutableStateOf(
            when {
                shift != null -> runCatching { LocalDate.parse(shift.date) }.getOrDefault(today)
                edit != null -> runCatching { LocalDate.parse(edit.date) }.getOrDefault(today)
                initialDate != null -> initialDate
                else -> today
            }.toString()
        )
    }
    var date by remember(dateStr) {
        mutableStateOf(runCatching { LocalDate.parse(dateStr) }.getOrDefault(today))
    }
    LaunchedEffect(date) {
        val nextStr = date.toString()
        if (dateStr != nextStr) dateStr = nextStr
    }
    var amount by rememberSaveable(saveKey) {
        mutableStateOf(
            if (edit != null && (edit.type != "work" || edit.remote)) Money.formatNum(edit.cents).replace(",", "")
            else ""
        )
    }
    var from by rememberSaveable(saveKey) { mutableStateOf(digits(initialStart ?: shift?.start ?: edit?.startTime ?: "")) }
    var to by rememberSaveable(saveKey) {
        mutableStateOf(
            digits(
                initialEnd ?: if (shift != null) {
                    if (over) "" else clock(LocalTime.now().toSecondOfDay() / 60)
                } else edit?.endTime ?: ""
            )
        )
    }
    var brk by rememberSaveable(saveKey) {
        mutableStateOf((initialBreakMins?.toDouble() ?: shift?.breakMins(opened) ?: edit?.brk ?: 0.0).toInt().takeIf { it > 0 }?.toString() ?: "")
    }
    var note by rememberSaveable(saveKey) { mutableStateOf(edit?.note ?: "") }
    var field by rememberSaveable(saveKey) { mutableIntStateOf(if (shift != null) 1 else 0) }
    var fresh by remember { mutableStateOf(true) }
    var writing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val timed = from.length == 4 && to.length == 4
    val sameTime = type == 1 && timed && from == to
    val kept = edit != null && edit.type == "work" && !edit.remote && edit.startTime.isEmpty() && from.isEmpty() && to.isEmpty()
    val mins = when {
        type != 1 -> 0.0
        timed -> maxOf(0, workedMins(time(from), time(to), brk.toIntOrNull() ?: 0)).toDouble()
        kept -> edit!!.mins
        else -> 0.0
    }
    val usedRate = edit?.rate?.takeIf { it > 0 } ?: rate
    val cents = if (type == 1) 0L else Money.cents(amount.toDoubleOrNull() ?: 0.0)
    val value = if (type == 1) Math.round(mins * usedRate * 100.0 / 60.0) else cents

    val nowTimeStr = clock(LocalTime.now().toSecondOfDay() / 60)
    val clash = if (type == 1 && timed) {
        Money.findOverlap(
            records = data?.records.orEmpty(),
            editN = edit?.n,
            date = date.toString(),
            start = time(from),
            end = time(to),
            activeShift = shifts.shift?.takeIf { shift == null },
            nowTime = nowTimeStr
        )
    } else null

    val warning = when {
        clash != null -> clash
        sameTime -> "الوقتان متطابقان: تُحسب المدة 24 ساعة"
        mins > 14 * 60 -> "مدة طويلة، راجع الوقت"
        else -> null
    }

    val helperHint = when {
        value > 0L -> null
        type == 1 && over && to.isEmpty() -> "مضى أكثر من 24 ساعة. اكتب وقت الخروج."
        type == 1 && !timed && !kept -> "أدخل وقت الدخول والخروج بأربعة أرقام لحساب الأجر"
        type == 1 && mins <= 0.0 -> "الاستراحة تساوي أو تفوق مدة العمل"
        else -> "أدخل مبلغاً أكبر من صفر لتفعيل الحفظ"
    }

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
        when (field) {
            0 -> from = next
            1 -> to = next
            else -> brk = next
        }
        if (field == 0 && k != '⌫' && next.length == 4) {
            field = 1
            fresh = true
        }
    }

    fun store(row: RecordRow, message: String, revert: suspend (Long) -> Unit) {
        saving = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Store.put(context, row) } }
                .onSuccess { id ->
                    if (shift != null) shifts.put(null)
                    onSaved?.invoke()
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
            type = if (type == 0) "adv" else "work",
            date = date.toString(),
            startTime = if (work && timed) time(from) else "",
            endTime = if (work && timed) time(to) else "",
            brk = if (work) brk.toDoubleOrNull() ?: 0.0 else 0.0,
            mins = mins,
            rate = if (work) usedRate else 0,
            cents = cents,
            remote = type == 2,
            note = note.trim()
        )
        store(row, if (edit == null) "حُفظ السجل" else "حُفظ التعديل") { id ->
            if (edit == null) Store.remove(context, id) else Store.put(context, edit)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
        contentColor = p.ink
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = AppLayout.SheetPadX, end = AppLayout.SheetPadX, bottom = AppLayout.SheetPadBottom)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (shift != null) {
                    Text("تسجيل الخروج", style = AppType.Section, color = p.ink)
                } else {
                    val visibleTypes = buildList {
                        if (showCredit || type == 0) add(0 to types[0])
                        add(1 to types[1])
                        if (showRemote || type == 2) add(2 to types[2])
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(p.chip, RoundedCornerShape(16.dp))
                            .padding(4.dp)
                    ) {
                        visibleTypes.forEach { (i, title) ->
                            Cell(
                                modifier = Modifier.weight(1f).testTag("record_type_$i"),
                                color = if (i == type) p.card else p.chip,
                                onClick = { type = i; fresh = true }
                            ) {
                                Text(
                                    title,
                                    color = if (i == type) p.ink else p.sub,
                                    style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Arrow("اليوم السابق", IconPaths.PrevDay) { date = date.minusDays(1) }
                    var confirmDropShift by remember { mutableStateOf(false) }
                    TextButton(
                        onClick = {
                            DatePickerDialog(
                                context,
                                { _, y, m, d -> date = LocalDate.of(y, m + 1, d) },
                                date.year,
                                date.monthValue - 1,
                                date.dayOfMonth
                            ).apply {
                                datePicker.maxDate = System.currentTimeMillis()
                            }.show()
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            if (date == today) "اليوم" else if (date == today.minusDays(1)) "أمس" else date.format(day),
                            color = p.ink,
                            style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    IconButton(
                        onClick = { if (date < today) date = date.plusDays(1) },
                        enabled = date < today,
                        modifier = Modifier.semantics { contentDescription = "اليوم التالي" }
                    ) {
                        Glyph(IconPaths.NextDay, color = if (date < today) p.ink else p.edge)
                    }
                    Spacer(Modifier.weight(1f))
                    if (edit != null) {
                        TextButton(
                            onClick = {
                                store(edit.copy(deletedAt = opened), "حُذف إلى السلة") {
                                    Store.put(context, edit)
                                }
                            },
                            enabled = !saving,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("delete_record_button")
                        ) { Text("احذف", color = p.red, style = AppType.Body.copy(fontWeight = FontWeight.Bold)) }
                    }
                    if (shift != null) {
                        TextButton(
                            onClick = { confirmDropShift = true },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("drop_shift_button")
                        ) { Text("ألغِ الوردية", color = p.red, style = AppType.Body.copy(fontWeight = FontWeight.Bold)) }
                    }
                    if (confirmDropShift) {
                        AlertDialog(
                            onDismissRequest = { confirmDropShift = false },
                            containerColor = p.card,
                            titleContentColor = p.ink,
                            textContentColor = p.ink,
                            title = { Text("إلغاء الوردية الجارية؟", style = AppType.Section) },
                            text = { Text("سيتم حذف وقت الدخول الحالي دون حفظ سجل عمل (يمكنك التراجع بعد ذلك مباشرة).", style = AppType.Body) },
                            confirmButton = {
                                TextButton(
                                    onClick = { confirmDropShift = false; shifts.drop() },
                                    modifier = Modifier.testTag("confirm_drop_shift_button")
                                ) { Text("إلغاء الوردية", color = p.red, fontWeight = FontWeight.Bold) }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmDropShift = false }) { Text("رجوع", color = p.sub) }
                            }
                        )
                    }
                }

                Text(
                    ltr("${if (type == 0) "−" else "+"}${if (type == 1) Money.formatNum(value) else amount.ifEmpty { "0" }} ${data?.currency ?: "DH"}"),
                    color = if (value == 0L) p.sub else if (type == 0) p.red else p.money,
                    style = AppType.Display.copy(fontSize = 42.sp, lineHeight = 50.sp)
                )

                if (type == 1) {
                    val timeFields = buildList {
                        add(Triple(0, "من", ltr(shown(from))))
                        add(Triple(1, "إلى", ltr(shown(to))))
                        if (showBreak || brk.isNotEmpty()) {
                            add(Triple(2, "استراحة", "${brk.ifEmpty { "0" }} د"))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        timeFields.forEach { (i, title, text) ->
                            val on = i == field
                            Surface(
                                onClick = { field = i; fresh = true; focus.clearFocus() },
                                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = if (on) p.chip else p.card,
                                contentColor = p.ink,
                                border = BorderStroke(1.5.dp, if (on) p.accent else p.line)
                            ) {
                                Column(
                                    Modifier.padding(6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(title, color = p.sub, style = AppType.Label, maxLines = 1)
                                    Text(text, style = AppType.Section.tabular().copy(fontSize = 19.sp), maxLines = 1)
                                }
                            }
                        }
                    }
                    Text(
                        warning
                            ?: if (mins > 0) "المدة ${ltr(clock(mins.toInt()))}"
                            else helperHint ?: "اكتب الوقت بأربعة أرقام",
                        color = if (warning != null) p.red else p.sub,
                        style = AppType.Label.tabular(),
                        textAlign = TextAlign.Center
                    )
                    if (shift != null && edit == null && Probe.isTrackingEnabled(context)) {
                        val cmp = remember(shift, to, opened) {
                            val ids = Probe.workIds(context)
                            if (ids.isEmpty()) null
                            else WifiLogic.compareWithShift(
                                shift = shift,
                                sessions = Probe.sessions(context, opened),
                                workIds = ids,
                                manualEndHm = if (to.length == 4) time(to) else "",
                                nowMs = opened
                            )
                        }
                        if (cmp != null && cmp.hasAnyDifference) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = p.accentSoft,
                                border = BorderStroke(1.dp, p.accent.copy(alpha = 0.25f))
                            ) {
                                Column(
                                    Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Glyph(IconPaths.Wifi, size = 16.dp, color = p.accentText)
                                        Text(
                                            "مقارنة بالواي فاي",
                                            style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                            color = p.accentText
                                        )
                                    }
                                    cmp.wifiStart?.let { ws ->
                                        val diff = cmp.startDiffMins ?: 0
                                        Text(
                                            if (diff < 0) "الدخول: وصلت لشبكة العمل قبل وقتك بـ ${WifiLogic.formatDuration(-diff)}"
                                            else "الدخول: الواي فاي بدأ بعد وقتك بـ ${WifiLogic.formatDuration(diff)}",
                                            style = AppType.Label,
                                            color = p.sub
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            val manualSel = from == digits(cmp.manualStart)
                                            val wifiSel = from == digits(ws)
                                            Tap(
                                                onClick = { from = digits(cmp.manualStart) },
                                                color = if (manualSel) p.accent else p.card,
                                                ink = if (manualSel) p.onAccent else p.ink,
                                                modifier = Modifier.weight(1f).testTag("wf_cmp_start_manual")
                                            ) {
                                                Text("يدوي ${ltr(cmp.manualStart)}", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                            Tap(
                                                onClick = { from = digits(ws) },
                                                color = if (wifiSel) p.accent else p.card,
                                                ink = if (wifiSel) p.onAccent else p.ink,
                                                modifier = Modifier.weight(1f).testTag("wf_cmp_start_wifi")
                                            ) {
                                                Text("واي فاي ${ltr(ws)}", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                        }
                                    }
                                    cmp.wifiEnd?.let { we ->
                                        val diff = cmp.endDiffMins
                                        Text(
                                            when {
                                                diff == null -> "الخروج: خرجت من شبكة العمل الساعة ${ltr(we)}"
                                                diff > 0 -> "الخروج: انقطع الواي فاي قبل الآن بـ ${WifiLogic.formatDuration(diff)}"
                                                else -> "الخروج: الواي فاي استمر بعد الوقت المدخل بـ ${WifiLogic.formatDuration(-diff)}"
                                            },
                                            style = AppType.Label,
                                            color = p.sub
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (cmp.manualEnd.isNotBlank()) {
                                                val manualSel = to == digits(cmp.manualEnd)
                                                Tap(
                                                    onClick = { to = digits(cmp.manualEnd) },
                                                    color = if (manualSel) p.accent else p.card,
                                                    ink = if (manualSel) p.onAccent else p.ink,
                                                    modifier = Modifier.weight(1f).testTag("wf_cmp_end_manual")
                                                ) {
                                                    Text("يدوي ${ltr(cmp.manualEnd)}", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                                }
                                            }
                                            val wifiSel = to == digits(we)
                                            Tap(
                                                onClick = { to = digits(we) },
                                                color = if (wifiSel) p.accent else p.card,
                                                ink = if (wifiSel) p.onAccent else p.ink,
                                                modifier = Modifier.weight(1f).testTag("wf_cmp_end_wifi")
                                            ) {
                                                Text("واي فاي ${ltr(we)}", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (helperHint != null) {
                    Text(helperHint, color = p.sub, style = AppType.Label, textAlign = TextAlign.Center)
                }

                BasicTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .onFocusChanged { writing = it.isFocused }
                        .padding(vertical = 10.dp),
                    textStyle = AppType.Body.copy(color = p.ink, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(p.ink),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.Center) {
                            if (note.isEmpty()) Text("أضف ملاحظة", color = p.sub, style = AppType.Body)
                            inner()
                        }
                    }
                )

                HorizontalDivider(color = p.line)

                if (!writing) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf("123", "456", "789", ".0⌫").forEach { line ->
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    line.forEach { k ->
                                        val isDotDisabled = k == '.' && type == 1
                                        Cell(
                                            modifier = Modifier.weight(1f),
                                            color = p.card,
                                            enabled = !isDotDisabled,
                                            onClick = { press(k) }
                                        ) {
                                            Text(
                                                if (isDotDisabled) "" else k.toString(),
                                                style = AppType.Title.tabular().copy(fontWeight = FontWeight.Medium)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = ::save,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("save_record_button"),
                    enabled = value > 0 && !saving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.green,
                        contentColor = p.onGreen,
                        disabledContainerColor = p.disabledBg,
                        disabledContentColor = p.disabledInk
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        when {
                            warning != null -> "احفظ رغم ذلك"
                            edit != null -> "احفظ التعديل"
                            else -> "احفظ ${types[type]}"
                        },
                        style = AppType.Section
                    )
                }
            }
        }
    }
}

@Composable
private fun Cell(
    modifier: Modifier,
    color: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) = Surface(
    onClick = onClick,
    enabled = enabled,
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = color,
    contentColor = LocalPalette.current.ink
) {
    Box(Modifier.heightIn(min = 50.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Arrow(label: String, path: String, onClick: () -> Unit) =
    IconButton(onClick, Modifier.semantics { contentDescription = label }) { Glyph(path) }
