package az.pdr.earning

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.Locale

@Composable
fun SummaryScreen(
    data: Snapshot?,
    appPrefs: AppPrefs,
    onSettings: () -> Unit,
    onSelectTab: (NavTab) -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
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
    val currency = data?.currency ?: "DH"
    val allRecords = remember(data) { data?.records.orEmpty() }
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val liveOldIds = remember(allRecords) { Jobs.liveRecordOldIds(allRecords) }
    val liveSummary = remember(data) { data?.let(Backup::summarize) }

    var modeName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SummaryMode.CURRENT.name) }
    val mode = remember(modeName) { runCatching { SummaryMode.valueOf(modeName) }.getOrDefault(SummaryMode.CURRENT) }
    var subTab by remember { mutableStateOf(SummarySubTab.WORK) }
    var balanceRange by remember { mutableStateOf(BalanceRange.CURRENT) }
    var breakdownKind by remember { mutableStateOf(ItemsBreakdownKind.PROBLEM) }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }

    var fromDateKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var toDateKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var userEditedRange by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    val initialRange = remember(allRecords, today) {
        Analytics.defaultRangeFor(mode, allRecords, today)
    }
    LaunchedEffect(data, mode, today, userEditedRange) {
        if (!userEditedRange && mode != SummaryMode.CUSTOM) {
            val r = Analytics.defaultRangeFor(mode, allRecords, today)
            fromDateKey = r.first?.toString().orEmpty()
            toDateKey = r.second?.toString().orEmpty()
        }
    }
    val fromDate: LocalDate? = remember(fromDateKey, initialRange) {
        fromDateKey.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: initialRange.first
    }
    val toDate: LocalDate? = remember(toDateKey, initialRange) {
        toDateKey.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: initialRange.second
    }

    fun selectMode(next: SummaryMode) {
        modeName = next.name
        userEditedRange = next == SummaryMode.CUSTOM
        if (next != SummaryMode.CUSTOM) {
            val r = Analytics.defaultRangeFor(next, allRecords, today)
            fromDateKey = r.first?.toString().orEmpty()
            toDateKey = r.second?.toString().orEmpty()
        }
    }

    fun pickDate(current: LocalDate?, onPicked: (LocalDate) -> Unit) {
        val base = current ?: today
        DatePickerDialog(
            context,
            { _, y, m, d ->
                modeName = SummaryMode.CUSTOM.name
                userEditedRange = true
                onPicked(LocalDate.of(y, m + 1, d))
            },
            base.year,
            base.monthValue - 1,
            base.dayOfMonth
        ).show()
    }

    val filteredRecords = remember(allRecords, mode, fromDate, toDate) {
        Analytics.filterRecords(allRecords, mode, fromDate, toDate)
    }
    val filteredJobs = remember(allJobs, mode, fromDate, toDate) {
        Analytics.filterJobs(allJobs, mode, fromDate, toDate)
    }
    val stats = remember(filteredRecords) { Analytics.periodStats(filteredRecords) }
    val weekCmp = remember(allRecords, today) { Analytics.weekComparison(allRecords, today) }
    val balResult = remember(data, liveSummary) {
        if (data != null && liveSummary != null) Analytics.balanceSeries(data, liveSummary.due)
        else BalanceSeriesResult(emptyList(), 0L)
    }
    val visibleBalPoints = remember(balResult, balanceRange, allRecords, today) {
        Analytics.filterBalancePoints(balResult.points, balanceRange, allRecords, today)
    }
    val itemStats = remember(filteredJobs, filteredRecords, allJobs, allRecords) {
        Analytics.itemsStats(filteredJobs, filteredRecords, allJobs, allRecords)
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
                BottomNavBar(activeTab = NavTab.SUMMARY, onSelect = onSelectTab)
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
                    Text("الملخص", Modifier.weight(1f), style = AppType.Title, color = p.ink)
                    Surface(
                        onClick = {
                            if (filteredRecords.isEmpty() && filteredJobs.isEmpty()) {
                                Toast.makeText(context, "لا توجد سجلات في هذه الفترة", Toast.LENGTH_SHORT).show()
                            } else {
                                val sub = when {
                                    mode == SummaryMode.ALL -> "كل الفترات"
                                    fromDate != null && toDate != null -> "من ${fromDate.format(day)} إلى ${toDate.format(day)}"
                                    fromDate != null -> "من ${fromDate.format(day)}"
                                    toDate != null -> "حتى ${toDate.format(day)}"
                                    else -> mode.label
                                }
                                shareRequest = ShareRequest(
                                    scope = ShareScope.SUMMARY,
                                    title = "ملخص العمل",
                                    subtitle = sub,
                                    currency = currency,
                                    records = filteredRecords,
                                    jobs = filteredJobs,
                                    liveOldIds = liveOldIds,
                                    fileName = "work-summary-${LocalDate.now()}.pdf"
                                )
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "مشاركة الملخص" }
                            .testTag("summary_share_button"),
                        shape = CircleShape,
                        color = p.card,
                        contentColor = p.ink,
                        border = BorderStroke(1.dp, p.edge)
                    ) {
                        Box(contentAlignment = Alignment.Center) { Glyph(IconPaths.Share) }
                    }
                    Surface(
                        onClick = onSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "الإعدادات" }
                            .testTag("summary_settings_button"),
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(SummaryMode.CURRENT, SummaryMode.MONTH, SummaryMode.WEEK, SummaryMode.ALL).forEach { m ->
                        val selected = mode == m
                        Surface(
                            onClick = { selectMode(m) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("summary_mode_${m.name.lowercase(Locale.US)}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) p.ink else p.chip,
                            contentColor = if (selected) p.bg else p.ink
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                Text(
                                    m.label,
                                    style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (mode != SummaryMode.ALL) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DateRangeChip(
                            label = "من",
                            date = fromDate,
                            modifier = Modifier.weight(1f).testTag("summary_from_date"),
                            onClick = { pickDate(fromDate) { fromDateKey = it.toString() } }
                        )
                        DateRangeChip(
                            label = "إلى",
                            date = toDate,
                            modifier = Modifier.weight(1f).testTag("summary_to_date"),
                            onClick = { pickDate(toDate) { toDateKey = it.toString() } }
                        )
                    }
                }
            }

            if (appPrefs.featureItems) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = p.band,
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            SummarySubTab.entries.forEach { tab ->
                                val selected = subTab == tab
                                Surface(
                                    onClick = { subTab = tab },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("summary_subtab_${tab.name.lowercase(Locale.US)}"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) p.card else Color.Transparent,
                                    contentColor = p.ink,
                                    shadowElevation = if (selected) 1.dp else 0.dp
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            tab.label,
                                            style = AppType.Body.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal),
                                            color = if (selected) p.ink else p.sub
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!appPrefs.featureItems || subTab == SummarySubTab.WORK) {
                item {
                    WorkStatsSection(
                        stats = stats,
                        carry = if (mode == SummaryMode.CURRENT) data?.carry ?: 0L else 0L,
                        currency = currency
                    )
                }
                item { WeekHoursChart(comparison = weekCmp) }
                item {
                    BalanceEvolutionChart(
                        points = visibleBalPoints,
                        gapCents = balResult.gapCents,
                        currency = currency,
                        range = balanceRange,
                        onRange = { balanceRange = it }
                    )
                }
            } else {
                item {
                    ItemsStatsSection(
                        stats = itemStats,
                        currency = currency,
                        breakdownKind = breakdownKind,
                        onBreakdownKind = { breakdownKind = it }
                    )
                }
                if (itemStats.dailyBars.isNotEmpty()) {
                    item { WageVsItemsChart(bars = itemStats.dailyBars) }
                }
            }
        }
    }

    shareRequest?.let { req ->
        ShareSheet(
            request = req,
            appPrefs = appPrefs,
            onClose = { shareRequest = null }
        )
    }
}

@Composable
private fun DateRangeChip(label: String, date: LocalDate?, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(label, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
            Text(
                date?.format(day) ?: "اختر",
                Modifier.weight(1f),
                style = AppType.Label.tabular(),
                color = p.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Glyph(IconPaths.Calendar, size = 16.dp, color = p.sub)
        }
    }
}

@Composable
private fun WorkStatsSection(stats: PeriodStats, carry: Long, currency: String) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (carry != 0L) {
            SummaryWideCard(
                label = "مرحّل من قبل",
                value = Money.formatSigned(carry, currency),
                valueColor = if (carry < 0L) p.red else p.ink
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("أيام العمل", ltr("${stats.workDays}"), p.ink, Modifier.weight(1f))
            KpiCard("مجموع الساعات", "${ltr(Analytics.formatHoursMinutesCompact(stats.totalMinutes))} س", p.ink, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("متوسط الأجر / يوم", Money.format(stats.avgPayPerDayCents, currency), p.ink, Modifier.weight(1f))
            KpiCard("متوسط الساعات / يوم", "${ltr(Analytics.formatHoursMinutesCompact(stats.avgMinsPerHourlyDay))} س", p.ink, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("الأجور", Money.format(stats.workTotalCents, currency), p.money, Modifier.weight(1f))
            KpiCard("الكريدي", Money.formatSigned(-stats.advancesCents, currency), p.red, Modifier.weight(1f))
        }
        if (stats.remoteWorkCents > 0L) {
            SummaryWideCard("منها أجور عن بعد", Money.format(stats.remoteWorkCents, currency), p.ink)
        }
        SummaryWideCard(
            label = "الصافي",
            value = Money.formatSigned(stats.netCents, currency),
            valueColor = if (stats.netCents < 0L) p.red else p.money,
            highlight = true
        )
    }
}

@Composable
private fun ItemsStatsSection(
    stats: ItemsPeriodStats,
    currency: String,
    breakdownKind: ItemsBreakdownKind,
    onBreakdownKind: (ItemsBreakdownKind) -> Unit
) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (stats.count == 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Glyph(IconPaths.EmptyBox, size = 30.dp, color = p.sub)
                    Text("لا توجد عناصر في هذه الفترة", style = AppType.Section, color = p.ink)
                    Text("غيّر الفترة أو أضف عناصر جديدة لعرض الإحصاءات.", style = AppType.Label, color = p.sub)
                }
            }
            return
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("مجموع العناصر", Modifier.weight(1f), style = AppType.Label, color = p.sub)
                    stats.ratio?.let { r ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (r > 1.0) p.warn else p.chip
                        ) {
                            Text(
                                ltr("${if (r > 1.0) "▲" else "▼"} ${String.format(Locale.US, "%.1f", r)}×"),
                                Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                                color = if (r > 1.0) p.warnInk else p.ink
                            )
                        }
                    }
                }
                Text(Money.format(stats.totalCents, currency), style = AppType.Display, color = p.ink)
                HorizontalDivider(color = p.line)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactStat("العدد", ltr("${stats.count}"), Modifier.weight(1f))
                    CompactStat("المتوسط", Money.formatNum(stats.avgCents), Modifier.weight(1f))
                    CompactStat("الأعلى", Money.formatNum(stats.maxCents), Modifier.weight(1f))
                }
            }
        }

        if (stats.comparedItemsCents > 0L || stats.comparedWageCents > 0L) {
            val maxCmp = maxOf(stats.comparedItemsCents, stats.comparedWageCents, 1L)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("مقارنة بالأجر", style = AppType.Section, color = p.ink)
                    CompareBarRow("عناصر هذه الأيام", Money.format(stats.comparedItemsCents, currency), stats.comparedItemsCents.toFloat() / maxCmp, p.amber)
                    CompareBarRow("أجر نفس الأيام", Money.format(stats.comparedWageCents, currency), stats.comparedWageCents.toFloat() / maxCmp, p.green)
                    HorizontalDivider(color = p.line)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("عناصر المحل / ساعة", style = AppType.Label, color = p.sub)
                            Text(
                                stats.shopPerHourCents?.let { Money.format(it, currency) } ?: "غير متاح",
                                style = AppType.Numeral,
                                color = p.ink
                            )
                        }
                        stats.bestDate?.let { bd ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                Text(
                                    "أفضل يوم · ${runCatching { LocalDate.parse(bd).format(day) }.getOrDefault(bd)}",
                                    style = AppType.Label,
                                    color = p.sub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(Money.format(stats.bestCents, currency), style = AppType.Numeral, color = p.ink)
                            }
                        }
                    }
                }
            }
        }

        if (stats.remoteCount > 0 || stats.remoteWagesInRangeCents > 0L) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ملخص عن بعد", style = AppType.Section, color = p.ink)
                    InfoRow("عناصر عن بعد (${stats.remoteCount})", Money.format(stats.remoteTotalCents, currency))
                    if (stats.remoteUncountedCount > 0) {
                        InfoRow("غير محسوبة (بلا أجرة)", ltr("${stats.remoteUncountedCount}"), p.warnInk)
                    }
                    InfoRow("أجور عن بعد في الفترة", Money.format(stats.remoteWagesInRangeCents, currency), p.money)
                }
            }
        }

        val rows = if (breakdownKind == ItemsBreakdownKind.PROBLEM) stats.byProblem else stats.byDevice
        val maxTotal = (rows.maxOfOrNull { it.totalCents } ?: 1L).coerceAtLeast(1L)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("التفصيل", style = AppType.Section, color = p.ink)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ItemsBreakdownKind.entries.forEach { kind ->
                        val selected = breakdownKind == kind
                        Surface(
                            onClick = { onBreakdownKind(kind) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("breakdown_${kind.name.lowercase(Locale.US)}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) p.ink else p.chip,
                            contentColor = if (selected) p.bg else p.ink
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(kind.label, style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }
                if (rows.isEmpty()) {
                    Text("لا توجد بيانات كافية في هذا التصنيف.", style = AppType.Label, color = p.sub)
                } else {
                    rows.forEachIndexed { idx, row ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${Jobs.isoName(row.label)} · ${ltr("×${row.count}")}",
                                    Modifier.weight(1f),
                                    style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                                    color = p.ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(Money.format(row.totalCents, currency), style = AppType.Numeral, color = p.ink)
                                    Text("متوسط ${Money.formatNum(row.avgCents)}", style = AppType.Label.tabular(), color = p.sub)
                                }
                            }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(p.band)
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth((row.totalCents.toFloat() / maxTotal.toFloat()).coerceIn(0.04f, 1f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (idx == 0) p.amber else p.green)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiCard(label: String, value: String, color: Color, modifier: Modifier) {
    val p = LocalPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(AppLayout.CardPad), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = AppType.Label, color = p.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedAmountText(text = value, style = AppType.Section.tabular(), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SummaryWideCard(label: String, value: String, valueColor: Color, highlight: Boolean = false) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (highlight) p.tint else p.card,
        border = BorderStroke(if (highlight) 1.5.dp else 1.dp, if (highlight) p.edge else p.line)
    ) {
        Row(
            Modifier.padding(horizontal = AppLayout.CardHeaderPadX, vertical = AppLayout.CardHeaderPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, Modifier.weight(1f), style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            AnimatedAmountText(text = value, style = AppType.Section.tabular(), color = valueColor)
        }
    }
}

@Composable
private fun CompactStat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = AppType.Label, color = LocalPalette.current.sub)
        Text(value, style = AppType.Numeral, color = LocalPalette.current.ink)
    }
}

@Composable
private fun CompareBarRow(label: String, value: String, fraction: Float, barColor: Color) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
            Text(value, style = AppType.Numeral, color = p.ink)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(p.band)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0.03f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor)
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, color: Color = LocalPalette.current.ink) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = AppType.Label, color = LocalPalette.current.sub)
        Text(value, style = AppType.Numeral, color = color)
    }
}
