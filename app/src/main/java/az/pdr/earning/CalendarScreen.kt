package az.pdr.earning

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarScreen(
    data: Snapshot?,
    appPrefs: AppPrefs,
    shifts: ShiftState,
    onDataChanged: () -> Unit,
    onSettings: () -> Unit,
    onSelectTab: (NavTab) -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val now = LocalDate.now()
                if (now != today) today = now
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val currentMonth = remember(today) { YearMonth.from(today) }
    var activeMonth by remember { mutableStateOf(currentMonth) }
    var selectedDate by remember { mutableStateOf<LocalDate?>(null) }
    var wifiVersion by remember { mutableIntStateOf(0) }

    var editingRecord by remember { mutableStateOf<RecordRow?>(null) }
    var addingRecordDate by remember { mutableStateOf<LocalDate?>(null) }
    var addingRecordType by remember { mutableStateOf<Int?>(null) }
    var addingStart by remember { mutableStateOf<String?>(null) }
    var addingEnd by remember { mutableStateOf<String?>(null) }
    var addingBreakMins by remember { mutableStateOf<Int?>(null) }
    var pendingWifiDoneKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var editingJob by remember { mutableStateOf<JobRow?>(null) }
    var addingJobDate by remember { mutableStateOf<LocalDate?>(null) }

    val allRecords = remember(data) { data?.records.orEmpty() }
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val currency = data?.currency ?: "DH"
    val unloggedWifiByDate = remember(context, allRecords, wifiVersion) {
        val nowMs = System.currentTimeMillis()
        val workIds = Probe.workIds(context)
        if (workIds.isEmpty()) emptyMap()
        else {
            val existingWorkDates = allRecords
                .asSequence()
                .filter { it.deletedAt == 0L && it.type == "work" && it.date.isNotBlank() }
                .map { it.date }
                .toSet()
            WifiLogic.buildUnloggedDaysByDate(
                sessions = Probe.sessions(context, nowMs),
                workIds = workIds,
                existingWorkDates = existingWorkDates,
                doneKeys = Probe.doneKeys(context),
                skippedKeys = Probe.skippedKeys(context),
                nowMs = nowMs
            )
        }
    }
    val monthData = remember(activeMonth, allRecords, allJobs, today, unloggedWifiByDate) {
        Analytics.calendarMonth(activeMonth, allRecords, allJobs, today, unloggedWifiByDate)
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
                BottomNavBar(activeTab = NavTab.CALENDAR, onSelect = onSelectTab)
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
                    Text("التقويم", Modifier.weight(1f), style = AppType.Title, color = p.ink)
                    if (activeMonth != currentMonth) {
                        Tap(
                            onClick = { activeMonth = currentMonth },
                            color = p.chip,
                            modifier = Modifier.testTag("calendar_today_button")
                        ) {
                            Text("اليوم", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                    Surface(
                        onClick = onSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "الإعدادات" }
                            .testTag("calendar_settings_button"),
                        shape = CircleShape,
                        color = p.card,
                        contentColor = p.ink,
                        border = BorderStroke(1.dp, p.edge)
                    ) {
                        Box(contentAlignment = Alignment.Center) { Glyph(IconPaths.Settings) }
                    }
                }
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { activeMonth = activeMonth.minusMonths(1) },
                                modifier = Modifier
                                    .semantics { contentDescription = "الشهر السابق" }
                                    .testTag("calendar_prev_month")
                            ) {
                                Glyph(IconPaths.PrevDay, size = 20.dp, color = p.ink)
                            }
                            Text(
                                ltr(Analytics.formatMonthTitle(activeMonth)),
                                Modifier.weight(1f),
                                textAlign = TextAlign.Center,
                                style = AppType.Section.tabular(),
                                color = p.ink
                            )
                            IconButton(
                                onClick = { activeMonth = activeMonth.plusMonths(1) },
                                modifier = Modifier
                                    .semantics { contentDescription = "الشهر التالي" }
                                    .testTag("calendar_next_month")
                            ) {
                                Glyph(IconPaths.NextDay, size = 20.dp, color = p.ink)
                            }
                        }

                        Row(Modifier.fillMaxWidth()) {
                            Analytics.calendarWeekdays.forEach { w ->
                                Text(
                                    w,
                                    Modifier.weight(1f),
                                    textAlign = TextAlign.Center,
                                    style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                    color = p.sub
                                )
                            }
                        }

                        val slots = buildList<CalendarDayCell?> {
                            repeat(monthData.leadingBlanks) { add(null) }
                            addAll(monthData.days)
                            while (size % 7 != 0) add(null)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            slots.chunked(7).forEach { week ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    week.forEach { cell ->
                                        if (cell == null) {
                                            Spacer(Modifier.weight(1f).heightIn(min = 56.dp))
                                        } else {
                                            CalendarCell(
                                                cell = cell,
                                                modifier = Modifier.weight(1f),
                                                onClick = { selectedDate = LocalDate.parse(cell.date) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = p.line)

                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LegendItem("ساعات", p.green)
                            LegendItem("عن بعد", p.ink)
                            LegendItem("كريدي", p.red)
                            LegendItem("عناصر", p.amber)
                            if (monthData.unloggedWifiCount > 0 || Probe.isTrackingEnabled(context)) {
                                LegendItem("بلا تسجيل", p.warnInk)
                            }
                        }

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(p.tint, RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MonthMiniStat("الأيام", ltr("${monthData.stats.workDays}"), Modifier.weight(1f))
                            MonthMiniStat("الساعات", ltr(Analytics.formatHoursMinutesCompact(monthData.stats.totalMinutes)), Modifier.weight(1f))
                            MonthMiniStat("الأجور", ltr(Money.formatNum(monthData.stats.workTotalCents)), Modifier.weight(1f), p.money)
                            if (monthData.stats.advancesCents > 0L) {
                                MonthMiniStat("الكريدي", ltr("−${Money.formatNum(monthData.stats.advancesCents)}"), Modifier.weight(1f), p.red)
                            }
                        }
                        if (appPrefs.featureItems && monthData.totalJobsCount > 0) {
                            Text(
                                "إجمالي العناصر في هذا الشهر: ${ltr("${monthData.totalJobsCount}")}",
                                Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                style = AppType.Label.tabular(),
                                color = p.sub
                            )
                        }
                        if (monthData.unloggedWifiCount > 0) {
                            Text(
                                "أيام التقطها الواي فاي بلا تسجيل: ${ltr("${monthData.unloggedWifiCount}")}",
                                Modifier.fillMaxWidth().testTag("calendar_unlogged_wifi_count"),
                                textAlign = TextAlign.Center,
                                style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                                color = p.warnInk
                            )
                        }
                    }
                }
            }
        }
    }

    selectedDate?.let { picked ->
        val dateKey = picked.toString()
        val dayRecords = remember(allRecords, dateKey) {
            allRecords.filter { it.deletedAt == 0L && it.date == dateKey }.sortedBy { it.oldId }
        }
        val dayJobs = remember(allJobs, dateKey) {
            allJobs.filter { it.deletedAt == 0L && it.date == dateKey }.sortedWith(compareBy({ it.t }, { it.oldId }))
        }
        val dayWifi = unloggedWifiByDate[dateKey]
        DayDetailSheet(
            date = picked,
            records = dayRecords,
            jobs = if (appPrefs.featureItems) dayJobs else emptyList(),
            unloggedWifi = dayWifi,
            currency = currency,
            showItems = appPrefs.featureItems,
            showRemote = appPrefs.featureRemote,
            showCredit = appPrefs.featureCredit,
            onDismiss = { selectedDate = null },
            onEditRecord = { row ->
                selectedDate = null
                editingRecord = row
            },
            onEditJob = { job ->
                selectedDate = null
                editingJob = job
            },
            onQuickAddRecord = { type ->
                selectedDate = null
                addingStart = null
                addingEnd = null
                addingBreakMins = null
                pendingWifiDoneKeys = emptyList()
                addingRecordDate = picked
                addingRecordType = type
            },
            onQuickAddJob = {
                selectedDate = null
                addingJobDate = picked
            },
            onAddFromWifi = { sug ->
                selectedDate = null
                addingRecordDate = picked
                addingRecordType = 1
                addingStart = WifiLogic.formatHm(sug.mergedStartMs)
                addingEnd = WifiLogic.formatHm(sug.mergedEndMs)
                addingBreakMins = sug.mergedBreakMins.takeIf { it > 0 }
                pendingWifiDoneKeys = sug.mergedKeys
            },
            onSkipWifi = { sug ->
                Probe.markSkipped(context, sug.mergedKeys)
                wifiVersion++
            }
        )
    }

    if (addingRecordDate != null || editingRecord != null) {
        RecordSheet(
            shifts = shifts,
            edit = editingRecord,
            shift = null,
            data = data,
            rate = data?.defaultRate ?: 10,
            scope = scope,
            onClose = {
                addingRecordDate = null
                addingRecordType = null
                addingStart = null
                addingEnd = null
                addingBreakMins = null
                pendingWifiDoneKeys = emptyList()
                editingRecord = null
            },
            onChanged = onDataChanged,
            initialDate = addingRecordDate,
            initialType = addingRecordType,
            initialStart = addingStart,
            initialEnd = addingEnd,
            initialBreakMins = addingBreakMins,
            onSaved = {
                if (pendingWifiDoneKeys.isNotEmpty()) {
                    Probe.markDone(context, pendingWifiDoneKeys)
                    pendingWifiDoneKeys = emptyList()
                    wifiVersion++
                }
            },
            showRemote = appPrefs.featureRemote,
            showCredit = appPrefs.featureCredit,
            showBreak = appPrefs.featureBreak
        )
    }

    if (addingJobDate != null || editingJob != null) {
        JobSheet(
            data = data,
            appPrefs = appPrefs,
            shifts = shifts,
            edit = editingJob,
            onClose = {
                addingJobDate = null
                editingJob = null
            },
            onChanged = onDataChanged,
            initialDate = addingJobDate
        )
    }
}

@Composable
private fun CalendarCell(
    cell: CalendarDayCell,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    val hasUnlogged = cell.unloggedWifi != null
    val bg = when {
        cell.hourlyMinutes > 0 -> p.tint
        cell.hasRemote -> p.chip
        cell.hasAdvance -> p.warn
        hasUnlogged -> p.warn
        else -> Color.Transparent
    }
    val borderColor = when {
        cell.isToday -> p.green
        hasUnlogged && cell.hourlyMinutes == 0 && !cell.hasRemote -> p.warnInk.copy(alpha = 0.65f)
        cell.hourlyMinutes > 0 || cell.hasRemote || cell.hasAdvance -> p.line
        else -> Color.Transparent
    }
    val desc = buildString {
        append("${cell.dayOfMonth}")
        if (cell.hourlyMinutes > 0) append("، عمل ${Analytics.formatHoursMinutesCompact(cell.hourlyMinutes)}")
        if (cell.hasRemote) append("، عن بعد")
        if (cell.hasAdvance) append("، كريدي")
        if (cell.jobsCount > 0) append("، ${cell.jobsCount} عناصر")
        cell.unloggedWifi?.let { sug ->
            val mins = ((sug.mergedEndMs - sug.mergedStartMs).coerceAtLeast(0L) / 60_000L).toInt() - sug.mergedBreakMins
            append("، يوم بلا تسجيل، واي فاي ${WifiLogic.formatDuration(mins.coerceAtLeast(0))}")
        }
    }

    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(if (cell.isToday) 2.dp else 1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc }
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${cell.dayOfMonth}",
                style = AppType.Label.tabular().copy(
                    fontWeight = if (cell.isToday || cell.hourlyMinutes > 0 || hasUnlogged) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 12.sp
                ),
                color = if (cell.isToday) p.money else if (hasUnlogged && cell.hourlyMinutes == 0 && !cell.hasRemote) p.warnInk else p.ink
            )
            if (cell.jobsCount > 0) {
                Box(
                    Modifier
                        .background(p.amber, RoundedCornerShape(6.dp))
                        .padding(horizontal = 4.dp, vertical = 0.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "${cell.jobsCount}",
                        style = AppType.Label.tabular().copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                        color = p.onGreen
                    )
                }
            }
        }

        when {
            cell.hourlyMinutes > 0 -> Text(
                ltr(Analytics.formatHoursMinutesCompact(cell.hourlyMinutes)),
                style = AppType.Label.tabular().copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                color = p.money,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            cell.hasRemote -> Glyph(IconPaths.Home, size = 13.dp, color = p.ink)
            cell.hasAdvance -> Text(
                "كريدي",
                style = AppType.Label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                color = p.red,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            hasUnlogged -> Text(
                "واي فاي",
                style = AppType.Label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                color = p.warnInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            else -> Spacer(Modifier.height(12.dp))
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(6.dp)
        ) {
            if (cell.hourlyMinutes > 0 && cell.hasRemote) {
                Box(Modifier.size(5.dp).background(p.ink, CircleShape))
            }
            if (cell.hasAdvance && (cell.hourlyMinutes > 0 || cell.hasRemote)) {
                Box(Modifier.size(5.dp).background(p.red, CircleShape))
            }
            if (hasUnlogged && cell.hasAdvance) {
                Box(Modifier.size(5.dp).background(p.warnInk, CircleShape))
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, style = AppType.Label.copy(fontSize = 11.sp), color = p.sub)
    }
}

@Composable
private fun MonthMiniStat(label: String, value: String, modifier: Modifier, color: Color = LocalPalette.current.ink) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label,
            style = AppType.Label.copy(fontSize = 11.sp),
            color = LocalPalette.current.sub,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            value,
            style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayDetailSheet(
    date: LocalDate,
    records: List<RecordRow>,
    jobs: List<JobRow>,
    unloggedWifi: WifiDaySuggestion?,
    currency: String,
    showItems: Boolean,
    showRemote: Boolean,
    showCredit: Boolean,
    onDismiss: () -> Unit,
    onEditRecord: (RecordRow) -> Unit,
    onEditJob: (JobRow) -> Unit,
    onQuickAddRecord: (Int) -> Unit,
    onQuickAddJob: () -> Unit,
    onAddFromWifi: (WifiDaySuggestion) -> Unit,
    onSkipWifi: (WifiDaySuggestion) -> Unit
) {
    val p = LocalPalette.current
    val dayWage = remember(records) { Money.workTotalCents(records) }
    val dayJobsTotal = remember(jobs) { jobs.sumOf { it.cents } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
        contentColor = p.ink
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppLayout.SheetPadX)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(date.format(day), style = AppType.Section, color = p.ink)
                    Text(
                        if (showItems) "الأجور ${Money.format(dayWage, currency)} · العناصر ${Money.format(dayJobsTotal, currency)}"
                        else "الأجور ${Money.format(dayWage, currency)}",
                        style = AppType.Label.tabular(),
                        color = p.sub
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.semantics { contentDescription = "إغلاق" }
                ) {
                    Glyph(IconPaths.Close, size = 18.dp, color = p.sub)
                }
            }

            if (unloggedWifi != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.warn,
                    contentColor = p.warnInk,
                    border = BorderStroke(1.dp, p.warnInk.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Glyph(IconPaths.Wifi, size = 18.dp, color = p.warnInk)
                            Text(
                                "يوم بلا تسجيل · جلسات واي فاي",
                                style = AppType.Section.copy(fontSize = 14.sp),
                                color = p.warnInk
                            )
                        }
                        unloggedWifi.sessions.forEach { s ->
                            val endMs = s.endMs ?: s.startMs
                            val dur = WifiLogic.formatDuration(s.durationMins(endMs))
                            val netLabel = Jobs.isoName(s.networkLabel.ifBlank { "شبكة العمل" })
                            Text(
                                "${ltr("${WifiLogic.formatHm(s.startMs)} – ${WifiLogic.formatHm(endMs)}")} · $dur · $netLabel",
                                style = AppType.Label.tabular(),
                                color = p.warnInk
                            )
                        }
                        if (unloggedWifi.canMerge && unloggedWifi.mergedBreakMins > 0) {
                            Text(
                                "استراحة محسوبة بين الجلسات: ${WifiLogic.formatDuration(unloggedWifi.mergedBreakMins)}",
                                style = AppType.Label.tabular(),
                                color = p.warnInk
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Tap(
                                onClick = { onAddFromWifi(unloggedWifi) },
                                color = p.green,
                                ink = p.onGreen,
                                modifier = Modifier
                                    .weight(1.6f)
                                    .testTag("calendar_wifi_add_record")
                            ) {
                                Text(
                                    "إضافة سجل من هذه الأوقات",
                                    style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Tap(
                                onClick = { onSkipWifi(unloggedWifi) },
                                color = p.card,
                                ink = p.ink,
                                modifier = Modifier
                                    .weight(0.8f)
                                    .testTag("calendar_wifi_skip_day")
                            ) {
                                Text(
                                    "تخطي اليوم",
                                    style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickDayBtn("عمل", p.chip, p.ink, Modifier.weight(1f)) { onQuickAddRecord(1) }
                if (showRemote) QuickDayBtn("عن بعد", p.chip, p.ink, Modifier.weight(1f)) { onQuickAddRecord(2) }
                if (showCredit) QuickDayBtn("كريدي", p.chip, p.red, Modifier.weight(1f)) { onQuickAddRecord(0) }
                if (showItems) QuickDayBtn("+ عنصر", p.green, p.onGreen, Modifier.weight(1f), onQuickAddJob)
            }

            HorizontalDivider(color = p.line)

            Text("السجلات (${records.size})", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
            if (records.isEmpty()) {
                Text("لا توجد سجلات في هذا اليوم.", style = AppType.Body, color = p.sub)
            } else {
                records.forEach { r ->
                    val work = r.type == "work"
                    val archived = r.batch != 0L
                    Surface(
                        onClick = { if (!archived) onEditRecord(r) },
                        enabled = !archived,
                        shape = RoundedCornerShape(14.dp),
                        color = p.tint,
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        if (!work) "كريدي" else if (r.remote) "عمل عن بعد" else "عمل بالمحل",
                                        style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                                        color = p.ink
                                    )
                                    if (archived) {
                                        Surface(shape = RoundedCornerShape(6.dp), color = p.chip) {
                                            Text(
                                                "في الأرشيف",
                                                Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                style = AppType.Label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                                color = p.sub
                                            )
                                        }
                                    }
                                }
                                val meta = buildList {
                                    if (work && r.startTime.isNotEmpty() && r.endTime.isNotEmpty()) {
                                        add(ltr("${r.startTime}–${r.endTime}"))
                                    } else if (work && !r.remote && r.mins > 0) {
                                        add(ltr(Analytics.formatHoursMinutesCompact(r.mins.toInt())))
                                    }
                                    if (r.note.isNotBlank()) add(r.note)
                                }.joinToString(" · ")
                                if (meta.isNotBlank()) Text(meta, style = AppType.Label, color = p.sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                if (work) "+${Money.formatNum(pay(r))}" else "−${Money.formatNum(r.cents)}",
                                style = AppType.Numeral,
                                color = if (work) p.money else p.red
                            )
                        }
                    }
                }
            }

            if (showItems) {
                Text("العناصر (${jobs.size})", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                if (jobs.isEmpty()) {
                    Text("لا توجد عناصر في هذا اليوم.", style = AppType.Body, color = p.sub)
                } else {
                jobs.forEach { j ->
                    Surface(
                        onClick = { onEditJob(j) },
                        shape = RoundedCornerShape(14.dp),
                        color = p.tint,
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    Jobs.isoName(j.dev.ifBlank { j.pr }),
                                    style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                                    color = p.ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildList {
                                    if (j.dev.isNotBlank() && j.pr.isNotBlank()) add(Jobs.isoName(j.pr))
                                    if (j.remote) add("عن بعد")
                                    if (j.batch != 0L) add("في الأرشيف")
                                }.joinToString(" · ")
                                if (sub.isNotBlank()) Text(sub, style = AppType.Label, color = p.sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
private fun QuickDayBtn(label: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        contentColor = fg,
        border = BorderStroke(1.dp, if (bg == LocalPalette.current.green) bg else LocalPalette.current.edge)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Text(
                label,
                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
