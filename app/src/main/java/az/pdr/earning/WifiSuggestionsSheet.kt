package az.pdr.earning

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

private data class WifiRecordPrefill(
    val edit: RecordRow? = null,
    val date: LocalDate,
    val startHm: String,
    val endHm: String,
    val breakMins: Int,
    val keys: List<String>
)

private data class ReconSelection(
    val useWifiStart: Boolean = false,
    val useWifiEnd: Boolean = false,
    val useWifiBreak: Boolean = false
)

private data class ReconConfirmState(
    val recon: WifiReconciliation,
    val result: WifiReconciliationResult,
    val warning: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiSuggestionsSheet(
    data: Snapshot?,
    shifts: ShiftState,
    showRemote: Boolean = true,
    showCredit: Boolean = true,
    showBreak: Boolean = true,
    onDataChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var armClearAll by remember { mutableStateOf(false) }
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }
    var showUnknown by remember { mutableStateOf(false) }
    var prefill by remember { mutableStateOf<WifiRecordPrefill?>(null) }
    var reconSelections by remember { mutableStateOf<Map<String, ReconSelection>>(emptyMap()) }
    var reconConfirm by remember { mutableStateOf<ReconConfirmState?>(null) }

    val allRecords = remember(data) { data?.records.orEmpty() }
    val existingWorkDates = remember(allRecords) {
        allRecords
            .filter { it.type == "work" && !it.remote && it.deletedAt == 0L }
            .map { it.date }
            .toSet()
    }
    val rate = data?.defaultRate ?: 10

    val allSessions = remember(version, context) {
        Probe.sessions(context, System.currentTimeMillis())
    }
    val doneKeys = remember(version, context) { Probe.doneKeys(context) }
    val skippedKeys = remember(version, context) { Probe.skippedKeys(context) }
    val workIds = remember(version, context) { Probe.workIds(context) }

    val suggestions = remember(allSessions, workIds, existingWorkDates, doneKeys, skippedKeys, version) {
        val now = System.currentTimeMillis()
        WifiLogic.buildSuggestions(
            sessions = allSessions,
            workIds = workIds,
            existingWorkDates = existingWorkDates,
            doneKeys = doneKeys,
            skippedKeys = skippedKeys,
            nowMs = now
        )
    }

    val unknownSuggestions = remember(allSessions, doneKeys, skippedKeys, version) {
        WifiLogic.buildUnknownSuggestions(
            sessions = allSessions,
            doneKeys = doneKeys,
            skippedKeys = skippedKeys,
            nowMs = System.currentTimeMillis()
        )
    }

    val reconciliations = remember(suggestions, allRecords, doneKeys, skippedKeys) {
        suggestions.mapNotNull { day ->
            WifiLogic.findDayReconciliation(
                day = day.date,
                daySessions = day.sessions,
                records = allRecords,
                doneKeys = doneKeys,
                skippedKeys = skippedKeys
            )?.let { day.date to it }
        }.toMap()
    }

    val totalPending = remember(suggestions) { suggestions.sumOf { it.sessions.size } }
    val unknownCount = remember(unknownSuggestions) { unknownSuggestions.sumOf { it.sessions.size } }

    fun applyReconciliationDirect(recon: WifiReconciliation, res: WifiReconciliationResult) {
        val startHm = WifiLogic.formatHm(res.startMs)
        val endHm = WifiLogic.formatHm(res.endMs)
        val dateStr = WifiLogic.formatYmd(res.startMs)
        val usedRate = recon.record.rate.takeIf { it > 0 } ?: rate
        val roundedNet = res.netMins.toDouble()
        val updated = recon.record.copy(
            date = dateStr,
            startTime = startHm,
            endTime = endHm,
            brk = res.breakMins.toDouble(),
            mins = roundedNet,
            rate = usedRate,
            cents = Money.cents((roundedNet / 60.0) * usedRate)
        )
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    EarningRepository.get(context).putRecord(updated)
                    Probe.markDone(context, recon.keys)
                    WidgetUpdater.syncFromRoomBlocking(context)
                }
            }.onSuccess {
                version++
                onDataChanged()
                Toast.makeText(context, "حُدّث السجل: $startHm – $endHm", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "تعذر التحديث: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun tryApplyReconciliation(recon: WifiReconciliation, res: WifiReconciliationResult) {
        if (!res.valid) {
            Toast.makeText(context, "الناتج غير صالح. راجع الاستراحة.", Toast.LENGTH_SHORT).show()
            return
        }
        val dateStr = WifiLogic.formatYmd(res.startMs)
        val startHm = WifiLogic.formatHm(res.startMs)
        val endHm = WifiLogic.formatHm(res.endMs)
        val overlap = Money.findOverlap(
            records = allRecords,
            editN = recon.record.n,
            date = dateStr,
            start = startHm,
            end = endHm,
            activeShift = shifts.shift,
            nowTime = WifiLogic.formatHm(System.currentTimeMillis())
        )
        val warning = when {
            overlap != null -> "$overlap. هل تريد التطبيق رغم ذلك؟"
            res.netMins > 14 * 60 -> "مدة الوردية طويلة (${WifiLogic.formatDuration(res.netMins)}). هل هي صحيحة؟"
            else -> ""
        }
        if (warning.isNotEmpty()) {
            reconConfirm = ReconConfirmState(recon, res, warning)
        } else {
            applyReconciliationDirect(recon, res)
        }
    }

    fun openPrefilled(
        dateStr: String,
        startMs: Long,
        endMs: Long,
        breakMins: Int,
        keys: List<String>,
        edit: RecordRow? = null
    ) {
        val localDate = runCatching { LocalDate.parse(dateStr) }.getOrElse { LocalDate.now() }
        prefill = WifiRecordPrefill(
            edit = edit,
            date = localDate,
            startHm = WifiLogic.formatHm(startMs),
            endHm = WifiLogic.formatHm(endMs),
            breakMins = breakMins.coerceAtLeast(0),
            keys = keys
        )
    }

    val activePrefill = prefill
    if (activePrefill != null) {
        RecordSheet(
            shifts = shifts,
            edit = activePrefill.edit,
            shift = null,
            data = data,
            rate = rate,
            scope = scope,
            onClose = {
                prefill = null
                version++
            },
            onChanged = {
                version++
                onDataChanged()
            },
            initialDate = activePrefill.date,
            initialType = 1,
            initialStart = activePrefill.startHm,
            initialEnd = activePrefill.endHm,
            initialBreakMins = activePrefill.breakMins,
            onSaved = {
                Probe.markDone(context, activePrefill.keys)
                WidgetUpdater.syncFromRoom(context)
                version++
            },
            showRemote = showRemote,
            showCredit = showCredit,
            showBreak = showBreak
        )
        return
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
        contentColor = p.ink
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AppLayout.SheetPadX)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("اقتراحات الواي فاي", style = AppType.Title, color = p.ink)
                    if (totalPending > 0) {
                        Surface(shape = RoundedCornerShape(10.dp), color = p.accentSoft, contentColor = p.accentText) {
                            Text(
                                ltr("$totalPending"),
                                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = AppType.Numeral
                            )
                        }
                    }
                }

                when {
                    !Probe.isTrackingEnabled(context) -> {
                        EmptyWifiHint("تتبع الواي فاي متوقف حالياً. فعّله من إعدادات الواي فاي.")
                    }
                    Probe.isRootEnabled(context) && Probe.count(context) == 0 && unknownSuggestions.isEmpty() -> {
                        EmptyWifiHint("لم تُضَف شبكة عمل بعد. افتح إعدادات الواي فاي وأضف شبكتك.")
                    }
                    suggestions.isEmpty() && unknownSuggestions.isEmpty() -> {
                        EmptyWifiHint("لا توجد فترات عمل بانتظار المراجعة خلال آخر 14 يوماً.")
                    }
                    else -> {
                        suggestions.forEach { day ->
                            val recon = reconciliations[day.date]
                            val dayTitle = remember(day.date) {
                                runCatching {
                                    val d = LocalDate.parse(day.date)
                                    val dow = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale("ar"))
                                    "$dow ${d.dayOfMonth}/${d.monthValue}"
                                }.getOrDefault(day.date)
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                color = p.bg,
                                border = BorderStroke(1.dp, p.line)
                            ) {
                                Column(
                                    Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(dayTitle, style = AppType.Section, color = p.ink, modifier = Modifier.weight(1f))
                                        if (day.hasExistingRecord) {
                                            Surface(shape = RoundedCornerShape(8.dp), color = p.warn, contentColor = p.warnInk) {
                                                Text(
                                                    "يوجد سجل بهذا اليوم",
                                                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                    style = AppType.Label
                                                )
                                            }
                                        }
                                    }

                                    day.sessions.forEachIndexed { idx, s ->
                                        val endMs = s.endMs ?: return@forEachIndexed
                                        val range = "${WifiLogic.formatHm(s.startMs)} – ${WifiLogic.formatHm(endMs)}"
                                        val dur = WifiLogic.formatDuration(s.durationMins(System.currentTimeMillis()))
                                        val isExpanded = s.key in expandedKeys

                                        if (idx > 0) HorizontalDivider(color = p.line)
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(
                                                Modifier
                                                    .weight(1f)
                                                    .clickable(enabled = s.parts > 1) {
                                                        expandedKeys = if (isExpanded) expandedKeys - s.key else expandedKeys + s.key
                                                    }
                                            ) {
                                                Text(ltr(range), style = AppType.Numeral.copy(color = p.ink))
                                                Text(
                                                    buildString {
                                                        append(dur)
                                                        if (s.parts > 1) append(" · دُمجت ${s.parts} فترات")
                                                        if (s.networkLabel.isNotBlank()) append(" · ${s.networkLabel}")
                                                    },
                                                    style = AppType.Label,
                                                    color = p.sub
                                                )
                                                if (isExpanded && s.parts > 1) {
                                                    Spacer(Modifier.height(4.dp))
                                                    s.segments.forEachIndexed { segIdx, seg ->
                                                        val segEnd = seg.endMs?.let { WifiLogic.formatHm(it) } ?: "…"
                                                        Text(
                                                            "${segIdx + 1}. ${ltr("${WifiLogic.formatHm(seg.startMs)} – $segEnd")}",
                                                            style = AppType.Label,
                                                            color = p.sub
                                                        )
                                                    }
                                                }
                                            }
                                            if (recon == null) {
                                                Tap(
                                                    onClick = {
                                                        Probe.markSkipped(context, s.keys)
                                                        version++
                                                        onDataChanged()
                                                    },
                                                    color = p.card,
                                                    ink = p.sub,
                                                    modifier = Modifier.testTag("wifi_skip_${s.key}")
                                                ) {
                                                    Text("تجاهل", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                                }
                                                Tap(
                                                    onClick = {
                                                        openPrefilled(day.date, s.startMs, endMs, 0, s.keys)
                                                    },
                                                    color = p.accent,
                                                    ink = p.onAccent,
                                                    modifier = Modifier.testTag("wifi_add_${s.key}")
                                                ) {
                                                    Text("أضف", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                                }
                                            }
                                        }
                                    }

                                    if (recon != null) {
                                        val sel = reconSelections[day.date] ?: ReconSelection()
                                        val res = recon.resolve(sel.useWifiStart, sel.useWifiEnd, sel.useWifiBreak)
                                        ReconciliationBox(
                                            recon = recon,
                                            sel = sel,
                                            res = res,
                                            onSelect = { next ->
                                                reconSelections = reconSelections + (day.date to next)
                                            },
                                            onApply = { tryApplyReconciliation(recon, res) },
                                            onEdit = {
                                                openPrefilled(
                                                    dateStr = WifiLogic.formatYmd(res.startMs),
                                                    startMs = res.startMs,
                                                    endMs = res.endMs,
                                                    breakMins = res.breakMins,
                                                    keys = recon.keys,
                                                    edit = recon.record
                                                )
                                            },
                                            onKeepManual = {
                                                Probe.markSkipped(context, recon.keys)
                                                Toast.makeText(context, "أُبقي السجل اليدوي", Toast.LENGTH_SHORT).show()
                                                version++
                                                onDataChanged()
                                            }
                                        )
                                    } else if (day.canMerge) {
                                        Tap(
                                            onClick = {
                                                openPrefilled(
                                                    day.date,
                                                    day.mergedStartMs,
                                                    day.mergedEndMs,
                                                    day.mergedBreakMins,
                                                    day.mergedKeys
                                                )
                                            },
                                            color = p.accentSoft,
                                            ink = p.accentText,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("wifi_merge_${day.date}")
                                        ) {
                                            Text(
                                                "ادمج الفترات وأضف (استراحة ${day.mergedBreakMins} د)",
                                                style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (totalPending > 0) {
                            Tap(
                                onClick = {
                                    if (!armClearAll) {
                                        armClearAll = true
                                    } else {
                                        val allKeys = suggestions.flatMap { d -> d.sessions.flatMap { it.keys } }
                                        Probe.markSkipped(context, allKeys)
                                        armClearAll = false
                                        version++
                                        onDataChanged()
                                        Toast.makeText(context, "تم تجاهل $totalPending فترة", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                color = if (armClearAll) p.red else p.chip,
                                ink = if (armClearAll) p.onAccent else p.sub,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("wifi_skip_all_button")
                            ) {
                                Text(
                                    if (armClearAll) "اضغط مجدداً لتأكيد تجاهل الكل ($totalPending)" else "تجاهل الكل ($totalPending)",
                                    style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }

                if (unknownSuggestions.isNotEmpty()) {
                    HorizontalDivider(color = p.line)
                    Tap(
                        onClick = { showUnknown = !showUnknown },
                        color = p.bg,
                        ink = p.sub,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wifi_unknown_toggle")
                    ) {
                        Text(
                            "${if (showUnknown) "إخفاء" else "عرض"} شبكات غير محدّدة ($unknownCount)",
                            style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    if (showUnknown) {
                        unknownSuggestions.forEach { day ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = p.bg,
                                border = BorderStroke(1.dp, p.line)
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(day.date, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                                    day.sessions.forEachIndexed { idx, s ->
                                        val endMs = s.endMs ?: return@forEachIndexed
                                        if (idx > 0) HorizontalDivider(color = p.line)
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    ltr("${WifiLogic.formatHm(s.startMs)} – ${WifiLogic.formatHm(endMs)}"),
                                                    style = AppType.Numeral.copy(color = p.ink)
                                                )
                                                Text(
                                                    WifiLogic.formatDuration(s.durationMins(System.currentTimeMillis())),
                                                    style = AppType.Label,
                                                    color = p.sub
                                                )
                                            }
                                            Tap(
                                                onClick = {
                                                    Probe.markSkipped(context, s.keys)
                                                    version++
                                                },
                                                color = p.card,
                                                ink = p.sub,
                                                modifier = Modifier.testTag("wifi_unknown_skip_${s.key}")
                                            ) {
                                                Text("تجاهل", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                            Tap(
                                                onClick = {
                                                    openPrefilled(day.date, s.startMs, endMs, 0, s.keys)
                                                },
                                                color = p.accent,
                                                ink = p.onAccent,
                                                modifier = Modifier.testTag("wifi_unknown_add_${s.key}")
                                            ) {
                                                Text("أضف", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    reconConfirm?.let { confirm ->
        AlertDialog(
            onDismissRequest = { reconConfirm = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("تأكيد تحديث السجل", style = AppType.Section) },
            text = { Text(confirm.warning, style = AppType.Body) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val c = confirm
                        reconConfirm = null
                        applyReconciliationDirect(c.recon, c.result)
                    }
                ) { Text("طبّق رغم ذلك", color = p.accentText, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { reconConfirm = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@Composable
private fun ReconciliationBox(
    recon: WifiReconciliation,
    sel: ReconSelection,
    res: WifiReconciliationResult,
    onSelect: (ReconSelection) -> Unit,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onKeepManual: () -> Unit
) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("مطابقة اليوم", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text("السجل يختلف عن الواي فاي. اختر الأصح:", style = AppType.Label, color = p.sub)

            if (recon.startDiffers) {
                ReconRow(
                    title = "الدخول",
                    manualVal = WifiLogic.formatHm(recon.manualStartMs),
                    wifiVal = WifiLogic.formatHm(recon.wifiStartMs),
                    useWifi = sel.useWifiStart,
                    tagPrefix = "recon_s_${recon.day}",
                    onPick = { onSelect(sel.copy(useWifiStart = it)) }
                )
            }
            if (recon.endDiffers) {
                ReconRow(
                    title = "الخروج",
                    manualVal = WifiLogic.formatHm(recon.manualEndMs),
                    wifiVal = WifiLogic.formatHm(recon.wifiEndMs),
                    useWifi = sel.useWifiEnd,
                    tagPrefix = "recon_e_${recon.day}",
                    onPick = { onSelect(sel.copy(useWifiEnd = it)) }
                )
            }
            if (recon.breakDiffers) {
                ReconRow(
                    title = "الاستراحة",
                    manualVal = "${recon.manualBreakMins} د",
                    wifiVal = "${recon.wifiBreakMins} د",
                    useWifi = sel.useWifiBreak,
                    tagPrefix = "recon_b_${recon.day}",
                    onPick = { onSelect(sel.copy(useWifiBreak = it)) }
                )
            }

            val resultText = buildString {
                append("الناتج: ")
                append(ltr("${WifiLogic.formatHm(res.startMs)} – ${WifiLogic.formatHm(res.endMs)}"))
                append(" · ")
                append(if (res.valid) WifiLogic.formatDuration(res.netMins) else "غير صالح")
                if (res.breakMins > 0) append(" (استراحة ${res.breakMins} د)")
            }
            Text(
                resultText,
                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                color = if (res.valid) p.ink else p.red
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = onApply,
                    color = p.accent,
                    ink = p.onAccent,
                    enabled = res.valid,
                    modifier = Modifier.weight(1f).testTag("recon_apply_${recon.day}")
                ) {
                    Text("طبّق", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
                Tap(
                    onClick = onEdit,
                    color = p.chip,
                    ink = p.ink,
                    modifier = Modifier.weight(1f).testTag("recon_edit_${recon.day}")
                ) {
                    Text("عدّل", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
                Tap(
                    onClick = onKeepManual,
                    color = p.bg,
                    ink = p.sub,
                    modifier = Modifier.weight(1f).testTag("recon_keep_${recon.day}")
                ) {
                    Text("أبقِ اليدوي", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

@Composable
private fun ReconRow(
    title: String,
    manualVal: String,
    wifiVal: String,
    useWifi: Boolean,
    tagPrefix: String,
    onPick: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = AppType.Label, color = p.sub)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = { onPick(false) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("${tagPrefix}_manual"),
                shape = RoundedCornerShape(12.dp),
                color = if (!useWifi) p.accentSoft else p.bg,
                border = BorderStroke(if (!useWifi) 1.5.dp else 1.dp, if (!useWifi) p.accent else p.line)
            ) {
                Column(
                    Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("يدوي", style = AppType.Label, color = if (!useWifi) p.accentText else p.sub)
                    Text(ltr(manualVal), style = AppType.Numeral.copy(fontWeight = FontWeight.Bold), color = p.ink)
                }
            }
            Surface(
                onClick = { onPick(true) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("${tagPrefix}_wifi"),
                shape = RoundedCornerShape(12.dp),
                color = if (useWifi) p.accentSoft else p.bg,
                border = BorderStroke(if (useWifi) 1.5.dp else 1.dp, if (useWifi) p.accent else p.line)
            ) {
                Column(
                    Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("واي فاي", style = AppType.Label, color = if (useWifi) p.accentText else p.sub)
                    Text(ltr(wifiVal), style = AppType.Numeral.copy(fontWeight = FontWeight.Bold), color = p.ink)
                }
            }
        }
    }
}

@Composable
private fun EmptyWifiHint(text: String) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = p.bg,
        border = BorderStroke(1.dp, p.line)
    ) {
        Text(
            text,
            Modifier.padding(16.dp),
            style = AppType.Body,
            color = p.sub
        )
    }
}
