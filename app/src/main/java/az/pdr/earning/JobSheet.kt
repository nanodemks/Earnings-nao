package az.pdr.earning

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private fun parseNonNegativeCents(text: String): Long? {
    val clean = text.trim().replace(',', '.')
    if (clean.isEmpty()) return null
    val v = clean.toDoubleOrNull() ?: return null
    if (v < 0.0) return null
    return Money.cents(v)
}

private sealed class WageSubtractPrompt(val linkedRecord: RecordRow, val groupCount: Int) {
    class ForTrash(linkedRecord: RecordRow, groupCount: Int) : WageSubtractPrompt(linkedRecord, groupCount)
    class ForUnlink(val keepOpenForMore: Boolean, linkedRecord: RecordRow, groupCount: Int) : WageSubtractPrompt(linkedRecord, groupCount)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobSheet(
    data: Snapshot?,
    appPrefs: AppPrefs,
    shifts: ShiftState,
    edit: JobRow?,
    onClose: () -> Unit,
    onChanged: () -> Unit,
    initialDate: LocalDate? = null
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = data?.currency ?: "DH"
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val allRecs = remember(data) { data?.records.orEmpty() }
    val liveOldIds = remember(allRecs) { Jobs.liveRecordOldIds(allRecs) }

    val defaultDate = remember(edit, shifts.shift, initialDate) {
        when {
            edit != null -> runCatching { LocalDate.parse(edit.date) }.getOrDefault(LocalDate.now())
            initialDate != null -> initialDate
            else -> runCatching { LocalDate.parse(shifts.shift?.date ?: "") }.getOrDefault(LocalDate.now())
        }
    }

    val saveKey = edit?.n ?: -1L
    var dev by rememberSaveable(saveKey) { mutableStateOf(edit?.dev ?: "") }
    var pr by rememberSaveable(saveKey) { mutableStateOf(edit?.pr ?: "") }
    var amtText by rememberSaveable(saveKey) {
        mutableStateOf(if (edit != null && edit.cents > 0L) Money.formatNum(edit.cents).replace(",", "") else "")
    }
    var dateStr by rememberSaveable(saveKey) { mutableStateOf(defaultDate.toString()) }
    val date = remember(dateStr) { runCatching { LocalDate.parse(dateStr) }.getOrDefault(defaultDate) }
    var remote by rememberSaveable(saveKey) { mutableStateOf(edit?.remote ?: false) }
    var inlineWageOn by rememberSaveable(saveKey) { mutableStateOf(false) }
    var inlineWageText by rememberSaveable(saveKey) { mutableStateOf("") }

    val linkedRec = remember(edit, allRecs) {
        if (edit != null && edit.rid != 0L) allRecs.firstOrNull { it.oldId == edit.rid && it.deletedAt == 0L } else null
    }
    val groupCount = remember(edit, allJobs) {
        if (edit != null && edit.rid != 0L) allJobs.count { it.deletedAt == 0L && it.rid == edit.rid } else 0
    }
    var rwText by rememberSaveable(saveKey) {
        val initial = when {
            edit == null || linkedRec == null -> ""
            edit.wage >= 0L -> Money.formatNum(edit.wage).replace(",", "")
            groupCount == 1 -> Money.formatNum(linkedRec.cents).replace(",", "")
            else -> ""
        }
        mutableStateOf(initial)
    }

    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var confirmDup by remember { mutableStateOf<Boolean?>(null) }
    var wagePrompt by remember { mutableStateOf<WageSubtractPrompt?>(null) }
    var subtractDraft by remember { mutableStateOf("") }
    var subtractError by remember { mutableStateOf("") }

    val isSettled = edit != null && Jobs.isSettled(edit, liveOldIds)
    val canAddInlineWage = remote && !isSettled

    val devSuggestions = remember(allJobs, dev, appPrefs.hiddenDevices, appPrefs.itemsSuggestionsEnabled, appPrefs.itemsSuggestionsLimit) {
        if (appPrefs.itemsSuggestionsEnabled) {
            Jobs.suggest(allJobs, TagKind.DEVICE, dev, appPrefs.hiddenDevices, limit = appPrefs.itemsSuggestionsLimit)
        } else emptyList()
    }
    val prSuggestions = remember(allJobs, pr, appPrefs.hiddenProblems, appPrefs.itemsSuggestionsEnabled, appPrefs.itemsSuggestionsLimit) {
        if (appPrefs.itemsSuggestionsEnabled) {
            Jobs.suggest(allJobs, TagKind.PROBLEM, pr, appPrefs.hiddenProblems, limit = appPrefs.itemsSuggestionsLimit)
        } else emptyList()
    }
    val lastPriceCents = remember(allJobs, edit, dev, pr, appPrefs.itemsLastPriceHint) {
        if (appPrefs.itemsLastPriceHint) Jobs.lastPrice(allJobs, edit?.n ?: 0L, dev, pr) else null
    }

    fun executeSave(keepOpenForMore: Boolean, unlinkSubtractOverride: Long? = null) {
        val cleanDev = dev.trim()
        val cleanPr = Jobs.splitProblems(pr).joinToString("، ")
        val amtCents = parseNonNegativeCents(amtText)
        if (cleanDev.isEmpty()) {
            errorText = "اكتب اسم الجهاز"
            return
        }
        if (amtCents == null) {
            errorText = "أدخل الثمن (صفر أو أكثر)"
            return
        }

        // If user toggled OFF remote on a settled current-period job with unknown individual wage
        if (edit != null && edit.remote && !remote && edit.rid != 0L && unlinkSubtractOverride == null) {
            val plan = RemoteWageLogic.planForJobRemovalOrUnlink(edit, allRecs, allJobs)
            if (plan is RemoteWagePlan.NeedsAmountPrompt) {
                subtractDraft = ""
                subtractError = ""
                wagePrompt = WageSubtractPrompt.ForUnlink(keepOpenForMore, plan.linkedRecord, plan.groupCount)
                return
            }
        }

        val inlineWageCents = if (canAddInlineWage && inlineWageOn) {
            val w = parseNonNegativeCents(inlineWageText)
            if (w == null || w <= 0L) {
                errorText = "أدخل أجرة العمل عن بعد أكبر من صفر"
                return
            }
            w
        } else null

        val rwProvided = linkedRec != null && remote
        val updatedRwCents = if (rwProvided) {
            if (rwText.isBlank()) -1L else parseNonNegativeCents(rwText)
        } else null
        if (rwProvided && rwText.isNotBlank() && updatedRwCents == null) {
            errorText = "أدخل أجرة صالحة أو اتركها فارغة"
            return
        }

        val draft = (edit ?: JobRow(0L, 0L, "", 0L, "", "", 0L, false, 0L, -1L, 0L, 0L)).copy(
            date = date.format(fullDay),
            dev = cleanDev,
            pr = cleanPr,
            cents = amtCents,
            remote = remote
        )

        errorText = ""
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    EarningRepository.get(context).saveJob(
                        draft = draft,
                        inlineRemoteWageCents = inlineWageCents,
                        updatedRwCents = updatedRwCents,
                        rwProvided = rwProvided,
                        unlinkSubtractCentsOverride = unlinkSubtractOverride
                    )
                }
            }.onSuccess { (_, noteMsg) ->
                busy = false
                onChanged()
                if (keepOpenForMore) {
                    dev = ""
                    pr = ""
                    amtText = ""
                    inlineWageOn = false
                    inlineWageText = ""
                    Toast.makeText(context, noteMsg.ifEmpty { "حُفظ العنصر" }, Toast.LENGTH_SHORT).show()
                } else {
                    if (noteMsg.isNotEmpty()) Toast.makeText(context, noteMsg, Toast.LENGTH_SHORT).show()
                    onClose()
                }
            }.onFailure {
                busy = false
                errorText = "تعذر الحفظ: ${it.message}"
            }
        }
    }

    fun requestSave(keepOpenForMore: Boolean) {
        val cleanDev = dev.trim()
        val cleanPr = Jobs.splitProblems(pr).joinToString("، ")
        val amtCents = parseNonNegativeCents(amtText)
        if (cleanDev.isEmpty()) { errorText = "اكتب اسم الجهاز"; return }
        if (amtCents == null) { errorText = "أدخل الثمن (صفر أو أكثر)"; return }
        if (edit == null && Jobs.hasDuplicate(allJobs, date.format(fullDay), cleanDev, cleanPr, amtCents)) {
            confirmDup = keepOpenForMore
        } else {
            executeSave(keepOpenForMore)
        }
    }

    fun executeDeleteToTrash(subtractOverride: Long? = null) {
        val target = edit ?: return
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    EarningRepository.get(context).trashJob(target.n, overrideSubtractCents = subtractOverride)
                }
            }.onSuccess { outcome ->
                busy = false
                onClose()
                onChanged()
                if (outcome.original != null) {
                    val undoText = outcome.message.ifEmpty { "حُذف العنصر إلى السلة" }
                    shifts.undo = Undo(undoText) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                EarningRepository.get(context).undoTrashJob(outcome)
                            }
                            onChanged()
                        }
                    }
                }
            }.onFailure {
                busy = false
                errorText = "تعذر الحذف: ${it.message}"
            }
        }
    }

    fun deleteToTrash() {
        val target = edit ?: return
        val plan = RemoteWageLogic.planForJobRemovalOrUnlink(target, allRecs, allJobs)
        if (plan is RemoteWagePlan.NeedsAmountPrompt) {
            subtractDraft = ""
            subtractError = ""
            wagePrompt = WageSubtractPrompt.ForTrash(plan.linkedRecord, plan.groupCount)
        } else {
            executeDeleteToTrash(null)
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onClose() },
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (edit == null) "عنصر جديد" else "تعديل العنصر", style = AppType.Title, modifier = Modifier.weight(1f))
                    if (edit != null) {
                        TextButton(
                            onClick = ::deleteToTrash,
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("delete_job_button")
                        ) { Text("احذف", color = p.red, style = AppType.Body.copy(fontWeight = FontWeight.Bold)) }
                    }
                }

                if (errorText.isNotEmpty()) {
                    Surface(shape = RoundedCornerShape(12.dp), color = p.warn, contentColor = p.warnInk) {
                        Text(errorText, Modifier.fillMaxWidth().padding(10.dp), style = AppType.Label)
                    }
                }

                OutlinedTextField(
                    value = dev,
                    onValueChange = { dev = it; errorText = "" },
                    label = { Text("الجهاز") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("job_dev_input")
                )
                if (devSuggestions.isNotEmpty()) {
                    SuggestionStrip(devSuggestions) { chosen ->
                        dev = chosen
                        errorText = ""
                    }
                }

                OutlinedTextField(
                    value = pr,
                    onValueChange = { pr = it; errorText = "" },
                    label = { Text("المشكلة أو العمل (افصل بـ ،)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("job_pr_input")
                )
                if (prSuggestions.isNotEmpty()) {
                    SuggestionStrip(prSuggestions) { chosen ->
                        pr = Jobs.tailSplit(pr).head + chosen + "، "
                        errorText = ""
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = amtText,
                        onValueChange = { amtText = it; errorText = "" },
                        label = { Text("الثمن ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = AppType.Section.tabular(),
                        modifier = Modifier.weight(1f).testTag("job_amt_input")
                    )
                    if (lastPriceCents != null) {
                        Tap(
                            onClick = { amtText = Money.formatNum(lastPriceCents).replace(",", "") },
                            color = p.chip,
                            modifier = Modifier.testTag("job_last_price_chip")
                        ) {
                            Text("آخر مرة: ${Money.formatNum(lastPriceCents)}", style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }

                Tap(
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> dateStr = LocalDate.of(y, m + 1, d).toString() },
                            date.year,
                            date.monthValue - 1,
                            date.dayOfMonth
                        ).show()
                    },
                    color = p.card,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Glyph(IconPaths.Calendar, size = 18.dp, color = p.sub)
                    Text("التاريخ: ${date.format(day)}", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }

                val showRemoteSection = appPrefs.featureRemote || remote || linkedRec != null
                if (showRemoteSection) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = p.tint,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("عن بعد", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                                    Text("لا يُحسب ضمن نسبة اليوم حتى تتحول أجرته", style = AppType.Label, color = p.sub)
                                }
                                Switch(
                                    checked = remote,
                                    onCheckedChange = {
                                        remote = it
                                        if (!it) inlineWageOn = false
                                    },
                                    modifier = Modifier.testTag("job_remote_switch")
                                )
                            }

                        if (canAddInlineWage) {
                            HorizontalDivider(color = p.line)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("تسجيل أجرة عن بعد مباشرة", style = AppType.Label.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                                Switch(checked = inlineWageOn, onCheckedChange = { inlineWageOn = it })
                            }
                            if (inlineWageOn) {
                                OutlinedTextField(
                                    value = inlineWageText,
                                    onValueChange = { inlineWageText = it; errorText = "" },
                                    label = { Text("أجرة العمل عن بعد ($currency)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    textStyle = AppType.Numeral,
                                    modifier = Modifier.fillMaxWidth().testTag("job_inline_wage_input")
                                )
                            }
                        }

                        if (linkedRec != null && remote) {
                            HorizontalDivider(color = p.line)
                            Text(
                                if (linkedRec.batch == 0L) {
                                    "ضمن سجل أجرة ${Money.format(linkedRec.cents, currency)}. تعديل أجرة هذا العنصر يحدّث السجل إن كانت لكل عناصره أجرة."
                                } else {
                                    "ضمن سجل أجرة مؤرشف (${Money.format(linkedRec.cents, currency)}). لا يتغير مبلغ السجل المؤرشف تلقائياً."
                                },
                                style = AppType.Label,
                                color = p.sub
                            )
                            OutlinedTextField(
                                value = rwText,
                                onValueChange = { rwText = it; errorText = "" },
                                label = { Text("أجرة هذا العنصر ($currency)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                textStyle = AppType.Numeral,
                                modifier = Modifier.fillMaxWidth().testTag("job_rw_input")
                            )
                        }
                    }
                }
                }

                if (edit == null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tap(
                            onClick = { requestSave(true) },
                            color = p.card,
                            enabled = !busy,
                            modifier = Modifier.weight(1f).testTag("save_job_more_button")
                        ) {
                            Text("حفظ وإضافة آخر", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                        }
                        Tap(
                            onClick = { requestSave(false) },
                            color = p.green,
                            ink = p.onGreen,
                            enabled = !busy,
                            modifier = Modifier.weight(1f).testTag("save_job_button")
                        ) {
                            Text(if (busy) "جارٍ الحفظ…" else "حفظ", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                } else {
                    Tap(
                        onClick = { requestSave(false) },
                        color = p.green,
                        ink = p.onGreen,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("save_job_button")
                    ) {
                        Text(if (busy) "جارٍ الحفظ…" else "حفظ التعديل", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }

    confirmDup?.let { keepMore ->
        AlertDialog(
            onDismissRequest = { confirmDup = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("العنصر موجود", style = AppType.Section) },
            text = {
                val label = listOf(dev.trim(), Jobs.splitProblems(pr).joinToString("، "), amtText.trim())
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                Text("$label مسجّل في هذا اليوم. أضيفه مرة أخرى؟", style = AppType.Body)
            },
            confirmButton = {
                TextButton(onClick = { confirmDup = null; executeSave(keepMore) }) {
                    Text("أضف مرة أخرى", color = p.money, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDup = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    wagePrompt?.let { prompt ->
        val recTotal = prompt.linkedRecord.cents
        AlertDialog(
            onDismissRequest = { wagePrompt = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = {
                Text(
                    if (prompt is WageSubtractPrompt.ForTrash) "كم يُنقص من أجرة السجل؟"
                    else "كم يُنقص عند إلغاء «عن بعد»؟",
                    style = AppType.Section
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "هذا العنصر المستورد مرتبط بسجل عن بعد يضم ${prompt.groupCount} عناصر بأجرة إجمالية ${Money.format(recTotal, currency)}. أدخل المبلغ المطلوب إنقاصه من السجل (أو 0 لإبقاء الأجرة كما هي).",
                        style = AppType.Body,
                        color = p.sub
                    )
                    OutlinedTextField(
                        value = subtractDraft,
                        onValueChange = { subtractDraft = it; subtractError = "" },
                        label = { Text("المبلغ المطلوب إنقاصه ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = subtractError.isNotEmpty(),
                        supportingText = if (subtractError.isNotEmpty()) {
                            { Text(subtractError, color = p.red) }
                        } else null,
                        modifier = Modifier.fillMaxWidth().testTag("subtract_remote_wage_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = { subtractDraft = "0"; subtractError = "" },
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = p.chip
                        ) {
                            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text("0 (لا تنقص)", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            }
                        }
                        Surface(
                            onClick = {
                                subtractDraft = Money.formatNum(recTotal).replace(",", "")
                                subtractError = ""
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = p.chip
                        ) {
                            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text("كامل الأجرة", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = parseNonNegativeCents(subtractDraft)
                        if (parsed == null) {
                            subtractError = "أدخل مبلغاً صحيحاً (صفر أو أكثر)"
                        } else if (parsed > recTotal) {
                            subtractError = "المبلغ أكبر من أجرة السجل (${Money.format(recTotal, currency)})"
                        } else {
                            val current = prompt
                            wagePrompt = null
                            if (current is WageSubtractPrompt.ForTrash) {
                                executeDeleteToTrash(parsed)
                            } else if (current is WageSubtractPrompt.ForUnlink) {
                                executeSave(current.keepOpenForMore, parsed)
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_subtract_remote_wage")
                ) {
                    Text("تأكيد", color = p.money, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { wagePrompt = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@Composable
private fun SuggestionStrip(items: List<TagStat>, onPick: (String) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items.forEach { stat ->
            Surface(
                onClick = { onPick(stat.label) },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                color = p.chip,
                contentColor = p.ink
            ) {
                Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(Jobs.isoName(stat.label), style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteConvertSheet(
    pending: List<JobRow>,
    currency: String,
    onClose: () -> Unit,
    onConverted: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val selected = remember(pending) { mutableStateMapOf<Long, Boolean>().apply { pending.forEach { put(it.n, true) } } }
    val wages = remember(pending) { mutableStateMapOf<Long, String>().apply { pending.forEach { put(it.n, "") } } }

    val selectedJobs = pending.filter { selected[it.n] == true }
    val uniqueDates = selectedJobs.map { it.date }.toSet()
    var convertDate by remember(pending) {
        mutableStateOf(
            if (uniqueDates.size == 1) runCatching { LocalDate.parse(uniqueDates.first()) }.getOrDefault(LocalDate.now())
            else LocalDate.now()
        )
    }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }

    val parsedWages = selectedJobs.associate { it.n to parseNonNegativeCents(wages[it.n].orEmpty()) }
    val totalWageCents = parsedWages.values.filterNotNull().sum()
    val allValid = selectedJobs.isNotEmpty() && parsedWages.values.all { it != null } && totalWageCents > 0L

    fun submit() {
        if (!allValid) {
            errorText = when {
                selectedJobs.isEmpty() -> "حدّد عنصراً واحداً على الأقل"
                parsedWages.values.any { it == null } -> "أدخل أجرة كل عنصر محدّد"
                else -> "يجب أن يكون مجموع الأجرة أكبر من صفر"
            }
            return
        }
        val wageMap = parsedWages.mapValues { it.value ?: 0L }
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    Store.convertRemoteJobs(context, wageMap, convertDate.format(fullDay))
                }
            }.onSuccess {
                Toast.makeText(context, "تم التحويل إلى أجرة عن بعد", Toast.LENGTH_SHORT).show()
                onConverted()
            }.onFailure {
                busy = false
                errorText = "تعذر التحويل: ${it.message}"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onClose() },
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("تحويل عن بعد إلى أجرة", style = AppType.Title, color = p.ink)
                Text(
                    "المحدّد: ${selectedJobs.size} · مجموع الأثمنة: ${Money.format(selectedJobs.sumOf { it.cents }, currency)}",
                    style = AppType.Label.tabular(),
                    color = p.sub
                )
                if (uniqueDates.size > 1) {
                    Surface(shape = RoundedCornerShape(12.dp), color = p.warn, contentColor = p.warnInk) {
                        Text(
                            "العناصر من أكثر من يوم، فلن تُنسب الأجرة ليوم واحد في النسبة؛ حوّل كل يوم على حدة لتظهر له النسبة.",
                            Modifier.fillMaxWidth().padding(10.dp),
                            style = AppType.Label
                        )
                    }
                }
                if (errorText.isNotEmpty()) {
                    Text(errorText, color = p.red, style = AppType.Label)
                }

                pending.forEach { j ->
                    val checked = selected[j.n] == true
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = p.tint,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { selected[j.n] = it; errorText = "" }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(Jobs.isoName(j.dev), style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                                Text(
                                    buildString {
                                        if (j.pr.isNotBlank()) append("${Jobs.isoName(j.pr)} · ")
                                        append(Money.format(j.cents, currency))
                                    },
                                    style = AppType.Label.tabular(),
                                    color = p.sub
                                )
                            }
                            OutlinedTextField(
                                value = wages[j.n].orEmpty(),
                                onValueChange = { wages[j.n] = it; errorText = "" },
                                enabled = checked,
                                singleLine = true,
                                placeholder = { Text("أجرة", style = AppType.Label) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                textStyle = AppType.Numeral,
                                modifier = Modifier.width(96.dp)
                            )
                        }
                    }
                }

                Tap(
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> convertDate = LocalDate.of(y, m + 1, d) },
                            convertDate.year,
                            convertDate.monthValue - 1,
                            convertDate.dayOfMonth
                        ).show()
                    },
                    color = p.card,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Glyph(IconPaths.Calendar, size = 18.dp, color = p.sub)
                    Text("تاريخ سجل الأجرة: ${convertDate.format(day)}", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }

                Surface(shape = RoundedCornerShape(14.dp), color = p.chip) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("مجموع الأجرة", Modifier.weight(1f), style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                        Text(Money.format(totalWageCents, currency), style = AppType.Section.tabular(), color = p.money)
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(onClick = onClose, color = p.chip, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text("إلغاء", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = ::submit,
                        color = p.green,
                        ink = p.onGreen,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).testTag("confirm_convert_remote")
                    ) {
                        Text(if (busy) "جارٍ التحويل…" else "تحويل وحفظ", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
}
