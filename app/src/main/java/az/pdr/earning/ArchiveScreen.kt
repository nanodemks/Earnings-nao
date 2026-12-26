package az.pdr.earning

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun ArchiveScreen(
    data: Snapshot?,
    appPrefs: AppPrefs,
    shifts: ShiftState,
    onDataChanged: () -> Unit,
    onSettings: () -> Unit,
    onOpenHome: () -> Unit,
    onSelectTab: (NavTab) -> Unit,
    initialExpandedBatchId: Long? = null,
    onClearInitialExpandedBatch: () -> Unit = {}
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = data?.currency ?: "DH"

    val allRecords = remember(data) { data?.records.orEmpty() }
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val liveOldIds = remember(allRecords) { Jobs.liveRecordOldIds(allRecords) }
    val wageParts = remember(allRecords, allJobs) { Jobs.wageParts(allRecords, allJobs) }

    val ordered = remember(data) { Batches.sortPayments(data?.payments.orEmpty()) }
    val newestFirst = remember(ordered) { ordered.asReversed() }
    val totalReceived = remember(ordered) { ordered.sumOf { it.received } }
    val paysByBatch = remember(data) { data?.pays.orEmpty().groupBy { it.batch } }
    val recordsByBatch = remember(allRecords) {
        allRecords.filter { it.deletedAt == 0L }.groupBy { it.batch }
    }
    val jobsByBatch = remember(allJobs) {
        allJobs.filter { it.deletedAt == 0L }.groupBy { it.batch }
    }

    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showGlobalSearch by rememberSaveable { mutableStateOf(false) }
    var editingBatch by remember { mutableStateOf<PaymentRow?>(null) }
    var editingPay by remember { mutableStateOf<PayRow?>(null) }
    var editingJob by remember { mutableStateOf<JobRow?>(null) }
    var showPaySheet by remember { mutableStateOf(false) }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }
    var confirmUndo by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(initialExpandedBatchId) {
        if (initialExpandedBatchId != null) {
            expandedId = initialExpandedBatchId
            onClearInitialExpandedBatch()
        }
    }

    Scaffold(
        containerColor = p.bg,
        contentColor = p.ink,
        bottomBar = {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = AppLayout.DockPadX, vertical = AppLayout.DockPadY)
            ) {
                BottomNavBar(activeTab = NavTab.ARCHIVE, onSelect = onSelectTab)
            }
        }
    ) { insets ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = AppLayout.ScreenPadX,
                end = AppLayout.ScreenPadX,
                top = insets.calculateTopPadding() + AppLayout.ScreenPadTop,
                bottom = insets.calculateBottomPadding() + AppLayout.ScreenPadBottom
            ),
            verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("الأرشيف", Modifier.weight(1f), style = AppType.Title, color = p.ink)
                    if (data != null && appPrefs.featureSearch) {
                        Surface(
                            onClick = { showGlobalSearch = true },
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "البحث الشامل في كل الفترات" }
                                .testTag("archive_search_button"),
                            shape = CircleShape,
                            color = if (showGlobalSearch) p.accent else p.card,
                            contentColor = if (showGlobalSearch) p.onAccent else p.ink,
                            border = BorderStroke(1.dp, p.edge)
                        ) {
                            Box(contentAlignment = Alignment.Center) { Glyph(IconPaths.Search) }
                        }
                    }
                    if (ordered.isNotEmpty()) {
                        Surface(
                            onClick = {
                                shareRequest = ShareRequest(
                                    scope = ShareScope.ALL_BATCHES,
                                    title = "كشف الدفعات",
                                    subtitle = "عدد الدفعات: ${ltr("${ordered.size}")}",
                                    currency = currency,
                                    records = emptyList(),
                                    jobs = emptyList(),
                                    liveOldIds = liveOldIds,
                                    allBatches = ordered,
                                    allPaysByBatch = paysByBatch,
                                    allRecordsByBatch = recordsByBatch,
                                    allJobsByBatch = jobsByBatch,
                                    fileName = "work-batches-${LocalDate.now()}.pdf"
                                )
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "مشاركة كل الدفعات" }
                                .testTag("archive_share_all_button"),
                            shape = CircleShape,
                            color = p.card,
                            contentColor = p.ink,
                            border = BorderStroke(1.dp, p.edge)
                        ) {
                            Box(contentAlignment = Alignment.Center) { Glyph(IconPaths.Share) }
                        }
                    }
                    Surface(
                        onClick = onSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "الإعدادات" }
                            .testTag("archive_settings_button"),
                        shape = CircleShape,
                        color = p.card,
                        contentColor = p.ink,
                        border = BorderStroke(1.dp, p.edge)
                    ) {
                        Box(contentAlignment = Alignment.Center) { Glyph(IconPaths.Settings) }
                    }
                }
            }

            if (ordered.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Glyph(IconPaths.Archive, size = 34.dp, color = p.sub)
                            Text("لا توجد دفعات مؤرشفة بعد", style = AppType.Section, color = p.ink)
                            Text(
                                "عند استلام دفعة من الصفحة الرئيسية تظهر هنا مع كشف حسابها الكامل.",
                                style = AppType.Body,
                                color = p.sub
                            )
                            Tap(onOpenHome, p.green, ink = p.onGreen, modifier = Modifier.fillMaxWidth()) {
                                Text("العودة إلى اليوم", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }
            } else {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Row(Modifier.padding(AppLayout.HeroCardPad).height(IntrinsicSize.Min)) {
                            Column(Modifier.weight(1f)) {
                                Text("مجموع المستلم", style = AppType.Label, color = p.sub)
                                AnimatedAmountText(text = Money.format(totalReceived, currency), style = AppType.Section.tabular(), color = p.money)
                            }
                            VerticalDivider(color = p.line)
                            Column(Modifier.weight(1f).padding(start = AppLayout.CardPad)) {
                                Text("عدد الدفعات", style = AppType.Label, color = p.sub)
                                AnimatedAmountText(text = ltr("${ordered.size}"), style = AppType.Section.tabular(), color = p.ink)
                            }
                        }
                    }
                }

                itemsIndexed(newestFirst, key = { _, row -> "${row.id}_${row.n}" }) { _, batch ->
                    val orderedIndex = ordered.indexOfFirst { it.id == batch.id }
                    val kind = Batches.remKind(ordered, orderedIndex)
                    val records = recordsByBatch[batch.id].orEmpty().sortedWith(compareBy({ it.date }, { it.oldId }))
                    val jobs = if (appPrefs.featureItems) {
                        jobsByBatch[batch.id].orEmpty().sortedWith(compareBy({ it.date }, { it.t }, { it.oldId }))
                    } else emptyList()
                    val subPays = Batches.sortSubPays(
                        paysByBatch[batch.id].orEmpty().ifEmpty {
                            listOf(PayRow(batch.id, 1L, batch.paidAt, batch.received, ""))
                        }
                    )
                    val expanded = expandedId == batch.id
                    BatchStatementCard(
                        batch = batch,
                        kind = kind,
                        records = records,
                        jobs = jobs,
                        wageParts = wageParts,
                        liveOldIds = liveOldIds,
                        subPays = subPays,
                        currency = currency,
                        expanded = expanded,
                        onToggle = { expandedId = if (expanded) null else batch.id },
                        onAddSubPay = {
                            editingBatch = batch
                            editingPay = null
                            showPaySheet = true
                        },
                        onEditSubPay = { pay ->
                            editingBatch = batch
                            editingPay = pay
                            showPaySheet = true
                        },
                        onEditJob = { job -> editingJob = job },
                        onShareBatch = {
                            shareRequest = ShareRequest(
                                scope = ShareScope.BATCH,
                                title = "كشف دفعة",
                                subtitle = "استلام: ${batch.paidAt}",
                                currency = currency,
                                records = records,
                                jobs = jobs,
                                liveOldIds = liveOldIds,
                                batch = batch,
                                batchKind = kind,
                                batchSubPays = subPays,
                                fileName = "work-batch-${batch.paidAt}.pdf"
                            )
                        }
                    )
                }

                item {
                    Tap(
                        onClick = { confirmUndo = true },
                        color = p.card,
                        ink = p.red,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("undo_last_batch_button")
                    ) {
                        Glyph(IconPaths.Restore, size = 18.dp, color = p.red)
                        Text("التراجع عن آخر دفعة", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }

    val targetBatch = editingBatch
    if (showPaySheet && targetBatch != null && data != null) {
        val orderedIndex = ordered.indexOfFirst { it.id == targetBatch.id }
        val laterCount = (ordered.size - orderedIndex - 1).coerceAtLeast(0)
        val existing = paysByBatch[targetBatch.id].orEmpty().ifEmpty {
            listOf(PayRow(targetBatch.id, 1L, targetBatch.paidAt, targetBatch.received, ""))
        }
        SubPaySheet(
            batch = targetBatch,
            existingPays = existing,
            editingPay = editingPay,
            laterBatchCount = laterCount,
            batchRecords = recordsByBatch[targetBatch.id].orEmpty(),
            currency = currency,
            currentCarryCents = data.carry,
            onClose = {
                showPaySheet = false
                editingBatch = null
                editingPay = null
            },
            onSaved = {
                showPaySheet = false
                editingBatch = null
                editingPay = null
                onDataChanged()
            }
        )
    }

    if (editingJob != null) {
        JobSheet(
            data = data,
            appPrefs = appPrefs,
            shifts = shifts,
            edit = editingJob,
            onClose = { editingJob = null },
            onChanged = onDataChanged
        )
    }

    shareRequest?.let { req ->
        ShareSheet(
            request = req,
            appPrefs = appPrefs,
            onClose = { shareRequest = null }
        )
    }

    if (showGlobalSearch) {
        GlobalSearchSheet(
            data = data,
            onClose = { showGlobalSearch = false },
            onOpenRecord = { _ -> onOpenHome() },
            onOpenJob = { j -> editingJob = j },
            onOpenArchivedBatch = { batchId -> expandedId = batchId },
            includeJobs = appPrefs.featureItems && appPrefs.itemsSearchEnabled
        )
    }

    if (confirmUndo && ordered.isNotEmpty()) {
        val last = ordered.last()
        val lastPayCount = paysByBatch[last.id]?.size ?: 1
        AlertDialog(
            onDismissRequest = { confirmUndo = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("التراجع عن آخر دفعة؟", style = AppType.Section) },
            text = {
                Text(
                    buildString {
                        append("ستعود سجلات وعناصر هذه الدفعة إلى الفترة الحالية.")
                        if (lastPayCount > 1) append(" وتُحذف معها $lastPayCount دفعات مستلمة.")
                    },
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUndo = false
                        busy = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) { Store.undoLastBatch(context) }
                            }.onSuccess { undone ->
                                busy = false
                                if (undone) {
                                    Toast.makeText(context, "تم التراجع عن آخر دفعة", Toast.LENGTH_SHORT).show()
                                    onDataChanged()
                                    onOpenHome()
                                }
                            }.onFailure {
                                busy = false
                                Toast.makeText(context, "تعذر التراجع: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_undo_batch")
                ) { Text("تراجع عن الدفعة", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUndo = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@Composable
private fun BatchStatementCard(
    batch: PaymentRow,
    kind: RemKind,
    records: List<RecordRow>,
    jobs: List<JobRow>,
    wageParts: WageParts,
    liveOldIds: Set<Long>,
    subPays: List<PayRow>,
    currency: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onAddSubPay: () -> Unit,
    onEditSubPay: (PayRow) -> Unit,
    onEditJob: (JobRow) -> Unit,
    onShareBatch: () -> Unit
) {
    val p = LocalPalette.current
    val dates = remember(records) { records.map { it.date }.filter { it.isNotBlank() }.sorted() }
    val rangeText = when {
        dates.isEmpty() -> "بلا سجلات"
        dates.first() == dates.last() -> runCatching { LocalDate.parse(dates.first()).format(day) }.getOrDefault(dates.first())
        else -> "${ltr(dates.first())} إلى ${ltr(dates.last())}"
    }
    val paidLabel = runCatching { LocalDate.parse(batch.paidAt).format(day) }.getOrDefault(batch.paidAt)
    val badge = when {
        batch.remain == 0L -> Triple("مسدّدة", p.chip, p.money)
        kind != RemKind.LAST -> Triple(
            if (kind == RemKind.OLD) "رصيد قديم ${Money.formatSigned(batch.remain, currency)}"
            else "رُحِّل ${Money.formatSigned(batch.remain, currency)}",
            p.chip,
            p.sub
        )
        batch.remain > 0L -> Triple("بقي ${Money.format(batch.remain, currency)}", p.warn, p.warnInk)
        else -> Triple("زيادة ${Money.format(-batch.remain, currency)}", p.chip, p.money)
    }
    val workCents = remember(records) { Money.workTotalCents(records) }
    val advCents = remember(records) { Money.advancesCents(records) }
    val mins = remember(records) { Money.totalMinutes(records).toInt() }
    val workDays = remember(records) { records.filter { it.type == "work" }.map { it.date }.toSet().size }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .heightIn(min = 64.dp)
                    .padding(horizontal = AppLayout.CardHeaderPadX, vertical = AppLayout.CardHeaderPadY),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(paidLabel, style = AppType.Section, color = p.ink)
                    Text(rangeText, style = AppType.Label.tabular(), color = p.sub)
                    Surface(shape = RoundedCornerShape(8.dp), color = badge.second) {
                        Text(
                            badge.first,
                            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                            color = badge.third
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        Money.format(batch.received, currency),
                        style = AppType.Section.tabular(),
                        color = if (batch.received == 0L) p.sub else p.ink
                    )
                    Glyph(if (expanded) IconPaths.Close else IconPaths.ChevronStart, size = 16.dp, color = p.sub)
                }
            }

            val motion = LocalMotionLevel.current
            AnimatedVisibility(
                visible = expanded,
                enter = AppMotion.sectionEnter(motion),
                exit = AppMotion.sectionExit(motion)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(p.tint)
                        .padding(AppLayout.CardPad),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("كشف حساب الدفعة", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                    if (batch.carryIn != 0L) StatementRow("مرحّل قبلها", Money.formatSigned(batch.carryIn, currency))
                    StatementRow("أيام العمل", ltr("$workDays"))
                    StatementRow("مجموع الساعات", ltr(clock(mins)))
                    StatementRow("الأجور", Money.format(workCents, currency), p.money)
                    StatementRow("الكريدي", Money.formatSigned(-advCents, currency), p.red)
                    if (jobs.isNotEmpty()) StatementRow("العناصر المرفقة", ltr("${jobs.size}"))
                    HorizontalDivider(color = p.line)
                    StatementRow("كان المستحق", Money.formatSigned(batch.due, currency), p.ink, bold = true)
                    StatementRow(
                        if (subPays.size > 1) "استلمت (${subPays.size} دفعات)" else "استلمت",
                        Money.format(batch.received, currency),
                        p.money,
                        bold = true
                    )

                    subPays.forEach { sp ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(p.card, RoundedCornerShape(12.dp))
                                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    runCatching { LocalDate.parse(sp.date).format(day) }.getOrDefault(sp.date),
                                    style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                    color = p.ink
                                )
                                if (sp.note.isNotBlank()) Text(sp.note, style = AppType.Label, color = p.sub)
                            }
                            Text(Money.format(sp.cents, currency), style = AppType.Numeral, color = p.ink)
                            IconButton(
                                onClick = { onEditSubPay(sp) },
                                modifier = Modifier.semantics { contentDescription = "تعديل الدفعة" }
                            ) {
                                Glyph(IconPaths.Edit, size = 18.dp, color = p.sub)
                            }
                        }
                    }

                    if (batch.adj != 0L) {
                        StatementRow("تسوية من دفعة سابقة", Money.formatSigned(batch.adj, currency), p.warnInk)
                    }
                    if (batch.remain != 0L) {
                        val remLabel = when {
                            kind == RemKind.OLD -> "رصيد قديم"
                            kind == RemKind.CARRIED -> "رُحِّل إلى دفعة لاحقة"
                            batch.remain > 0L -> "بقي لك (رُحِّل)"
                            else -> "زيادة (خُصمت لاحقاً)"
                        }
                        StatementRow(remLabel, Money.formatSigned(batch.remain, currency), p.ink, bold = true)
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tap(
                            onClick = onAddSubPay,
                            color = p.card,
                            modifier = Modifier.weight(1f).testTag("add_subpay_${batch.id}")
                        ) {
                            Glyph(IconPaths.Plus, size = 16.dp, color = p.ink)
                            Text("إضافة دفعة مستلمة", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                        }
                        Tap(
                            onClick = onShareBatch,
                            color = p.card,
                            modifier = Modifier
                                .semantics { contentDescription = "مشاركة كشف الدفعة" }
                                .testTag("share_batch_${batch.id}")
                        ) {
                            Glyph(IconPaths.Share, size = 16.dp, color = p.ink)
                            Text("مشاركة", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                        }
                    }

                    if (records.isNotEmpty()) {
                        HorizontalDivider(color = p.line)
                        Text("تفاصيل الأيام (${records.size} سجل)", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                        records.forEach { r ->
                            val work = r.type == "work"
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    buildString {
                                        append(ltr(r.date))
                                        append(" · ")
                                        append(if (!work) "كريدي" else if (r.remote) "عن بعد" else ltr(clock(r.mins.toInt())))
                                        if (r.note.isNotBlank()) append(" · ${r.note}")
                                    },
                                    Modifier.weight(1f),
                                    style = AppType.Label,
                                    color = p.sub
                                )
                                Text(
                                    if (work) "+${Money.formatNum(pay(r))}" else "−${Money.formatNum(r.cents)}",
                                    style = AppType.Numeral,
                                    color = if (work) p.money else p.red
                                )
                            }
                        }
                    }

                    if (jobs.isNotEmpty()) {
                        HorizontalDivider(color = p.line)
                        Text("العناصر (${jobs.size})", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                        jobs.forEach { j ->
                            val remoteWage = Jobs.displayWageForJob(j, wageParts)
                            val isUncounted = j.remote && !Jobs.isSettled(j, liveOldIds)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(p.card, RoundedCornerShape(12.dp))
                                    .clickable { onEditJob(j) }
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        Jobs.isoName(j.dev.ifBlank { j.pr }),
                                        style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                        color = p.ink
                                    )
                                    val subParts = buildList {
                                        add(ltr(j.date))
                                        if (j.dev.isNotBlank() && j.pr.isNotBlank()) add(Jobs.isoName(j.pr))
                                        when {
                                            remoteWage != null -> add("أجرة ${Money.format(remoteWage, currency)}")
                                            isUncounted -> add("غير محسوب")
                                            j.remote -> add("عن بعد")
                                        }
                                    }
                                    Text(subParts.joinToString(" · "), style = AppType.Label, color = p.sub)
                                }
                                Text(Money.formatNum(j.cents), style = AppType.Numeral, color = p.ink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatementRow(label: String, value: String, color: androidx.compose.ui.graphics.Color = LocalPalette.current.ink, bold: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            Modifier.weight(1f),
            style = if (bold) AppType.Body.copy(fontWeight = FontWeight.Bold) else AppType.Label,
            color = if (bold) p.ink else p.sub
        )
        Text(value, style = if (bold) AppType.Numeral else AppType.Label.tabular(), color = color)
    }
}
