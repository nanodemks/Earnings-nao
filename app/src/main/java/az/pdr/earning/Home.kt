package az.pdr.earning

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.Locale

private enum class RecordFilter(val label: String) {
    ALL("الكل"),
    WORK("عمل"),
    REMOTE("عن بعد"),
    CREDIT("كريدي")
}

enum class NavTab { TODAY, CALENDAR, SUMMARY, ARCHIVE }

@Composable
fun Home(
    data: Snapshot?,
    loadMessage: String,
    appPrefs: AppPrefs,
    shifts: ShiftState,
    onDataChanged: () -> Unit,
    onSettings: () -> Unit,
    onImport: () -> Unit,
    onSelectTab: (NavTab) -> Unit,
    onOpenDropbox: () -> Unit = {},
    onOpenArchivedBatch: (Long) -> Unit = {},
    pendingAction: String = "",
    onConsumePendingAction: () -> Unit = {}
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dbxState by DropboxSyncManager.uiState.collectAsStateWithLifecycle()

    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RecordRow?>(null) }
    var addingJob by rememberSaveable { mutableStateOf(false) }
    var editingJob by remember { mutableStateOf<JobRow?>(null) }
    var convertingRemote by rememberSaveable { mutableStateOf(false) }
    var paying by rememberSaveable { mutableStateOf(false) }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }
    var showGlobalSearch by rememberSaveable { mutableStateOf(false) }
    var showWifiSuggestions by rememberSaveable { mutableStateOf(false) }
    var wifiBadgeTick by remember { mutableIntStateOf(0) }
    var wifiOpenPrompt by remember { mutableStateOf<WifiOpenCheckPrompt?>(null) }
    var wifiExitPrefillEnd by remember { mutableStateOf<String?>(null) }
    var wifiExitPrefillBreak by remember { mutableStateOf<Int?>(null) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf(RecordFilter.ALL) }

    val wifiPendingCount = remember(data, showWifiSuggestions, wifiBadgeTick) {
        if (!Probe.isTrackingEnabled(context)) 0
        else {
            val ids = Probe.workIds(context)
            if (ids.isEmpty()) 0
            else {
                val now = System.currentTimeMillis()
                WifiLogic.pendingCount(
                    sessions = Probe.sessions(context, now),
                    workIds = ids,
                    doneKeys = Probe.doneKeys(context),
                    skippedKeys = Probe.skippedKeys(context),
                    nowMs = now
                )
            }
        }
    }

    val currentOpenShift = shifts.shift
    LaunchedEffect(currentOpenShift?.date, currentOpenShift?.start) {
        val openShift = currentOpenShift ?: return@LaunchedEffect
        if (!Probe.isTrackingEnabled(context)) return@LaunchedEffect
        val ids = Probe.workIds(context)
        if (ids.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(900L)
        val noModalOpen = !adding && editing == null && !shifts.sheet &&
            !addingJob && editingJob == null && !convertingRemote &&
            !paying && shareRequest == null && !showGlobalSearch &&
            !showWifiSuggestions && wifiOpenPrompt == null
        if (!noModalOpen) return@LaunchedEffect
        val now = System.currentTimeMillis()
        val prompt = WifiLogic.checkOpenShift(
            shift = openShift,
            sessions = Probe.sessions(context, now),
            workIds = ids,
            askedInKeys = Probe.askedInKeys(context),
            askedOutKeys = Probe.askedOutKeys(context),
            nowMs = now
        )
        if (prompt != null) {
            when (prompt) {
                is WifiOpenCheckPrompt.LateArrival -> Probe.markAskedIn(context, prompt.askKey)
                is WifiOpenCheckPrompt.ForgotCheckout -> Probe.markAskedOut(context, prompt.askKey)
            }
            wifiOpenPrompt = prompt
        }
    }

    LaunchedEffect(pendingAction) {
        if (pendingAction.isBlank()) return@LaunchedEffect
        when (pendingAction) {
            ShortcutKind.CLOCK_IN.key -> {
                if (shifts.shift == null) {
                    shifts.clockIn()
                } else {
                    Toast.makeText(context, "لديك وردية جارية بالفعل منذ ${shifts.shift?.start}", Toast.LENGTH_SHORT).show()
                }
            }
            ShortcutKind.CLOCK_OUT.key -> {
                if (shifts.shift != null) {
                    shifts.sheet = true
                } else {
                    Toast.makeText(context, "لا توجد وردية جارية لتسجيل الخروج", Toast.LENGTH_SHORT).show()
                }
            }
            ShortcutKind.NEW_ITEM.key -> {
                if (appPrefs.featureItems) {
                    addingJob = true
                } else {
                    Toast.makeText(context, "ميزة العناصر متوقفة من الإعدادات", Toast.LENGTH_SHORT).show()
                }
            }
            "wifi_sug" -> {
                showWifiSuggestions = true
            }
        }
        onConsumePendingAction()
    }

    val activeFilter = query.isNotBlank() || filter != RecordFilter.ALL
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    val summary = remember(data) { data?.let(Backup::summarize) }
    val allRecords = remember(data) { data?.records.orEmpty() }
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val liveOldIds = remember(allRecords) { Jobs.liveRecordOldIds(allRecords) }
    val wageParts = remember(allRecords, allJobs) { Jobs.wageParts(allRecords, allJobs) }
    val uncountedRemote = remember(allJobs, allRecords) { Jobs.uncountedRemote(allJobs, allRecords) }
    val allCurrentRecords = remember(allRecords) {
        allRecords.filter { it.batch == 0L && it.deletedAt == 0L }
    }
    val allCurrentJobs = remember(allJobs) {
        allJobs.filter { it.batch == 0L && it.deletedAt == 0L }
    }
    val filteredRecords = remember(allCurrentRecords, filter, normalizedQuery) {
        allCurrentRecords.filter { r ->
            val typeOk = when (filter) {
                RecordFilter.ALL -> true
                RecordFilter.WORK -> r.type == "work" && !r.remote
                RecordFilter.REMOTE -> r.type == "work" && r.remote
                RecordFilter.CREDIT -> r.type != "work"
            }
            if (!typeOk) return@filter false
            if (normalizedQuery.isEmpty()) return@filter true
            val label = if (r.type != "work") "كريدي" else if (r.remote) "عمل عن بعد" else "عمل بالمحل"
            r.note.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                r.date.contains(normalizedQuery) ||
                label.contains(normalizedQuery)
        }
    }
    val filteredJobs = remember(allCurrentJobs, filter, normalizedQuery) {
        when {
            filter == RecordFilter.REMOTE -> allCurrentJobs.filter { j ->
                j.remote && (normalizedQuery.isEmpty() ||
                    j.dev.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    j.pr.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    j.date.contains(normalizedQuery) ||
                    "عن بعد".contains(normalizedQuery))
            }
            filter != RecordFilter.ALL && normalizedQuery.isEmpty() -> emptyList()
            else -> allCurrentJobs.filter { j ->
                if (normalizedQuery.isEmpty()) filter == RecordFilter.ALL
                else j.dev.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    j.pr.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    j.date.contains(normalizedQuery) ||
                    (j.remote && "عن بعد".contains(normalizedQuery))
            }
        }
    }
    val recordsByDay = remember(filteredRecords) { filteredRecords.groupBy { it.date } }
    val jobsByDay = remember(filteredJobs) { filteredJobs.groupBy { it.date } }
    val days = remember(recordsByDay, jobsByDay) { (recordsByDay.keys + jobsByDay.keys).sortedDescending() }

    Scaffold(
        containerColor = p.bg,
        contentColor = p.ink,
        bottomBar = {
            Dock(
                shifts = shifts,
                alertHours = appPrefs.alertHours,
                showItems = appPrefs.featureItems,
                showBreak = appPrefs.featureBreak,
                onAdd = { adding = true },
                onAddJob = { addingJob = true },
                onSelectTab = onSelectTab
            )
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("العمل", Modifier.weight(1f), style = AppType.Title, color = p.ink)
                    if (data != null) {
                        if (appPrefs.featureSearch) {
                            val searchSrc = remember { MutableInteractionSource() }
                            Surface(
                                onClick = { showGlobalSearch = true },
                                interactionSource = searchSrc,
                                modifier = Modifier
                                    .size(48.dp)
                                    .pressScale(searchSrc, pressedScale = 0.92f)
                                    .semantics { contentDescription = "البحث الشامل في كل الفترات" }
                                    .testTag("search_toggle_button"),
                                shape = CircleShape,
                                color = if (showGlobalSearch || activeFilter) p.accent else p.card,
                                contentColor = if (showGlobalSearch || activeFilter) p.onAccent else p.ink,
                                border = BorderStroke(1.dp, p.edge)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Glyph(IconPaths.Search)
                                }
                            }
                        }
                        val shareSrc = remember { MutableInteractionSource() }
                        Surface(
                            onClick = {
                                if (allCurrentRecords.isEmpty() && allCurrentJobs.isEmpty()) {
                                    Toast.makeText(context, "لا توجد سجلات في الفترة الحالية", Toast.LENGTH_SHORT).show()
                                } else {
                                    shareRequest = ShareRequest(
                                        scope = ShareScope.CURRENT,
                                        title = "الفترة الحالية (غير مدفوعة)",
                                        subtitle = "سجلات الفترة الحالية",
                                        currency = data.currency,
                                        records = allCurrentRecords,
                                        jobs = allCurrentJobs,
                                        liveOldIds = liveOldIds,
                                        carryCents = data.carry,
                                        fileName = "work-current-${LocalDate.now()}.pdf"
                                    )
                                }
                            },
                            interactionSource = shareSrc,
                            modifier = Modifier
                                .size(48.dp)
                                .pressScale(shareSrc, pressedScale = 0.92f)
                                .semantics { contentDescription = "مشاركة الفترة الحالية" }
                                .testTag("home_share_button"),
                            shape = CircleShape,
                            color = p.card,
                            contentColor = p.ink,
                            border = BorderStroke(1.dp, p.edge)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Glyph(IconPaths.Share)
                            }
                        }
                    }
                    val settingsSrc = remember { MutableInteractionSource() }
                    Surface(
                        onClick = onSettings,
                        interactionSource = settingsSrc,
                        modifier = Modifier
                            .size(48.dp)
                            .pressScale(settingsSrc, pressedScale = 0.92f)
                            .semantics { contentDescription = "الإعدادات" }
                            .testTag("settings_button"),
                        shape = CircleShape,
                        color = p.card,
                        contentColor = p.ink,
                        border = BorderStroke(1.dp, p.edge)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Glyph(IconPaths.Settings)
                        }
                    }
                }
            }

            if (data != null && appPrefs.featureSearch) {
                item {
                    val motion = LocalMotionLevel.current
                    AnimatedVisibility(
                        visible = showSearch,
                        enter = AppMotion.sectionEnter(motion),
                        exit = AppMotion.sectionExit(motion)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("search_input"),
                                placeholder = { Text("ابحث في الملاحظات أو التاريخ أو العناصر", style = AppType.Body) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                trailingIcon = {
                                    if (query.isNotEmpty()) {
                                        IconButton(
                                            onClick = { query = "" },
                                            modifier = Modifier.semantics { contentDescription = "مسح البحث" }
                                        ) {
                                            Glyph(IconPaths.Close, size = 18.dp, color = p.sub)
                                        }
                                    }
                                }
                            )
                            val visibleFilters = RecordFilter.entries.filter {
                                when (it) {
                                    RecordFilter.REMOTE -> appPrefs.featureRemote
                                    RecordFilter.CREDIT -> appPrefs.featureCredit
                                    else -> true
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                visibleFilters.forEach { item ->
                                    val selected = filter == item
                                    Surface(
                                        onClick = { filter = item },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("filter_${item.name.lowercase(Locale.US)}"),
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) p.accent else p.chip,
                                        contentColor = if (selected) p.onAccent else p.ink
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(item.label, style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val s = data
            if (s == null) {
                item {
                    EmptyStateCard(
                        title = "لا توجد بيانات بعد",
                        message = loadMessage.ifEmpty { "استورد نسختك من التطبيق القديم أو أضف أول سجل الآن." },
                        primaryLabel = "استيراد نسخة قديمة",
                        onPrimary = onImport,
                        secondaryLabel = "إضافة أول سجل",
                        onSecondary = { adding = true }
                    )
                }
            } else if (summary != null) {
                item {
                    Due(
                        s = summary,
                        canPay = allCurrentRecords.isNotEmpty() || kotlin.math.abs(summary.due) > 0L,
                        hidden = appPrefs.hideDueAmount,
                        onToggleHidden = { appPrefs.toggleHideDueAmount() },
                        onPay = { paying = true }
                    )
                }

                if ((dbxState.pendingReview != null || dbxState.needsPasswordRetry) && !dbxState.deferred && !activeFilter) {
                    item {
                        DropboxAlertBanner(
                            uiState = dbxState,
                            onOpenReview = onOpenDropbox,
                            onDefer = { DropboxSyncManager.deferReview(context) }
                        )
                    }
                }

                if (wifiPendingCount > 0 && !activeFilter) {
                    item {
                        Surface(
                            onClick = { showWifiSuggestions = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("home_wifi_suggestions_banner"),
                            shape = RoundedCornerShape(16.dp),
                            color = p.accentSoft,
                            contentColor = p.accentText,
                            border = BorderStroke(1.dp, p.accent.copy(alpha = 0.25f))
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Glyph(IconPaths.Wifi, size = 18.dp, color = p.accentText)
                                Text(
                                    "فترات واي فاي بانتظار المراجعة: $wifiPendingCount",
                                    Modifier.weight(1f),
                                    style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                                )
                                Glyph(IconPaths.ChevronStart, size = 18.dp, color = p.accentText)
                            }
                        }
                    }
                }

                if (appPrefs.featureItems && appPrefs.featureRemote && uncountedRemote.isNotEmpty() && !activeFilter) {
                    item {
                        UncountedRemoteBanner(
                            count = uncountedRemote.size,
                            totalCents = uncountedRemote.sumOf { it.cents },
                            currency = s.currency,
                            onConvert = { convertingRemote = true }
                        )
                    }
                }

                if (days.isEmpty()) {
                    item {
                        if (activeFilter) {
                            EmptyStateCard(
                                title = "لا توجد نتائج مطابقة",
                                message = "جرّب كلمات بحث أخرى أو ألغِ التصفية لعرض جميع السجلات.",
                                primaryLabel = "إلغاء البحث والفلترة",
                                onPrimary = {
                                    query = ""
                                    filter = RecordFilter.ALL
                                }
                            )
                        } else {
                            EmptyStateCard(
                                title = "لا سجلات في الفترة الحالية",
                                message = "اضغط على زر الإضافة أو ابدأ وردية جديدة لتسجيل عملك.",
                                primaryLabel = "إضافة سجل جديد",
                                onPrimary = { adding = true }
                            )
                        }
                    }
                } else {
                    items(days, key = { it }) { dateKey ->
                        Day(
                            date = dateKey,
                            records = recordsByDay[dateKey].orEmpty(),
                            jobs = if (appPrefs.featureItems) jobsByDay[dateKey].orEmpty() else emptyList(),
                            showItems = appPrefs.featureItems,
                            currency = s.currency,
                            wageParts = wageParts,
                            liveOldIds = liveOldIds,
                            onEdit = { row -> editing = row },
                            onEditJob = { job -> editingJob = job }
                        )
                    }
                }
            }
        }
    }

    val open = shifts.shift
    if (adding || editing != null || (shifts.sheet && open != null)) {
        val rate = data?.defaultRate ?: 10
        RecordSheet(
            shifts = shifts,
            edit = editing,
            shift = if (shifts.sheet) open else null,
            data = data,
            rate = rate,
            scope = scope,
            onClose = {
                adding = false
                editing = null
                shifts.sheet = false
                wifiExitPrefillEnd = null
                wifiExitPrefillBreak = null
            },
            onChanged = onDataChanged,
            initialEnd = if (shifts.sheet) wifiExitPrefillEnd else null,
            initialBreakMins = if (shifts.sheet) wifiExitPrefillBreak else null,
            showRemote = appPrefs.featureRemote,
            showCredit = appPrefs.featureCredit,
            showBreak = appPrefs.featureBreak
        )
    }

    if (paying && data != null) {
        ReceivePaymentSheet(
            data = data,
            onClose = { paying = false },
            onCompleted = {
                paying = false
                onDataChanged()
                onSelectTab(NavTab.ARCHIVE)
            }
        )
    }

    if (addingJob || editingJob != null) {
        JobSheet(
            data = data,
            appPrefs = appPrefs,
            shifts = shifts,
            edit = editingJob,
            onClose = {
                addingJob = false
                editingJob = null
            },
            onChanged = onDataChanged
        )
    }

    if (convertingRemote && data != null && uncountedRemote.isNotEmpty()) {
        RemoteConvertSheet(
            pending = uncountedRemote,
            currency = data.currency,
            onClose = { convertingRemote = false },
            onConverted = {
                convertingRemote = false
                onDataChanged()
            }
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
            onOpenRecord = { r -> editing = r },
            onOpenJob = { j -> editingJob = j },
            onOpenArchivedBatch = onOpenArchivedBatch,
            includeJobs = appPrefs.featureItems && appPrefs.itemsSearchEnabled
        )
    }

    if (showWifiSuggestions) {
        WifiSuggestionsSheet(
            data = data,
            shifts = shifts,
            showRemote = appPrefs.featureRemote,
            showCredit = appPrefs.featureCredit,
            showBreak = appPrefs.featureBreak,
            onDataChanged = {
                wifiBadgeTick++
                onDataChanged()
            },
            onDismiss = {
                showWifiSuggestions = false
                wifiBadgeTick++
            }
        )
    }

    wifiOpenPrompt?.let { prompt ->
        when (prompt) {
            is WifiOpenCheckPrompt.LateArrival -> {
                AlertDialog(
                    onDismissRequest = { wifiOpenPrompt = null },
                    containerColor = p.card,
                    titleContentColor = p.ink,
                    textContentColor = p.ink,
                    title = {
                        Text(
                            "وصلتَ إلى شبكة العمل قبل ${WifiLogic.formatDuration(prompt.diffMins)}",
                            style = AppType.Section
                        )
                    },
                    text = {
                        Text(
                            "سُجّل الدخول ${ltr(prompt.shift.start)}. هل يبدأ الحساب من ${ltr(prompt.wifiHm)}؟",
                            style = AppType.Body
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                wifiOpenPrompt = null
                                if (shifts.shift != null) {
                                    shifts.put(shifts.shift!!.copy(date = prompt.wifiDate, start = prompt.wifiHm))
                                    Probe.markAskedIn(context, "${prompt.wifiDate} ${prompt.wifiHm}")
                                    Toast.makeText(context, "تم تعديل وقت الدخول", Toast.LENGTH_SHORT).show()
                                    wifiBadgeTick++
                                }
                            }
                        ) {
                            Text("ابدأ من ${ltr(prompt.wifiHm)}", color = p.accentText, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { wifiOpenPrompt = null }) {
                            Text("أبقِ ${ltr(prompt.shift.start)}", color = p.sub)
                        }
                    }
                )
            }
            is WifiOpenCheckPrompt.ForgotCheckout -> {
                AlertDialog(
                    onDismissRequest = { wifiOpenPrompt = null },
                    containerColor = p.card,
                    titleContentColor = p.ink,
                    textContentColor = p.ink,
                    title = {
                        Text("خرجتَ من شبكة العمل الساعة ${ltr(prompt.wifiHm)}", style = AppType.Section)
                    },
                    text = {
                        Text(
                            "ما زلتَ مسجّل دخول. هل تسجّل الخروج عند ${ltr(prompt.wifiHm)}؟",
                            style = AppType.Body
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                wifiOpenPrompt = null
                                if (shifts.shift != null) {
                                    wifiExitPrefillEnd = prompt.wifiHm
                                    wifiExitPrefillBreak = prompt.breakMinsAtExit
                                    shifts.sheet = true
                                }
                            }
                        ) {
                            Text("سجّل الخروج ${ltr(prompt.wifiHm)}", color = p.accentText, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { wifiOpenPrompt = null }) {
                            Text("ما زلت في العمل", color = p.sub)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun UncountedRemoteBanner(
    count: Int,
    totalCents: Long,
    currency: String,
    onConvert: () -> Unit
) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = p.warn,
        contentColor = p.warnInk,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).background(p.amber, CircleShape))
                Text(
                    "عن بعد · غير محسوبة",
                    Modifier.weight(1f),
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                    color = p.warnInk
                )
                Text(
                    ltr("$count · ${Money.format(totalCents, currency)}"),
                    style = AppType.Numeral,
                    color = p.warnInk
                )
            }
            Text(
                "هذه العناصر لم تُربط بعد بسجل أجرة عن بعد، ولا تدخل في نسبة الأيام الحالية.",
                style = AppType.Label,
                color = p.warnInk
            )
            Tap(
                onClick = onConvert,
                color = p.card,
                ink = p.ink,
                modifier = Modifier.fillMaxWidth().testTag("convert_remote_button")
            ) {
                Text("حوّل إلى أجرة عن بعد", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    val p = LocalPalette.current
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Glyph(IconPaths.EmptyBox, size = 32.dp, color = p.sub)
            Text(title, style = AppType.Section, color = p.ink)
            Text(message, style = AppType.Body, color = p.sub)
            Tap(onPrimary, p.green, ink = p.onGreen, modifier = Modifier.fillMaxWidth()) {
                Text(primaryLabel, style = AppType.Body.copy(fontWeight = FontWeight.Bold))
            }
            if (secondaryLabel != null && onSecondary != null) {
                TextButton(onClick = onSecondary, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(secondaryLabel, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                }
            }
        }
    }
}

@Composable
private fun Due(
    s: Summary,
    canPay: Boolean,
    hidden: Boolean,
    onToggleHidden: () -> Unit,
    onPay: () -> Unit
) {
    val p = LocalPalette.current
    Panel {
        Column(
            Modifier.padding(AppLayout.HeroCardPad).appAnimateContentSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(p.green, CircleShape))
                Text("المستحق الآن", Modifier.weight(1f).padding(start = 8.dp), style = AppType.Label, color = p.sub)
                val eyeSrc = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onToggleHidden,
                    interactionSource = eyeSrc,
                    modifier = Modifier
                        .pressScale(eyeSrc, pressedScale = 0.90f)
                        .semantics { contentDescription = if (hidden) "إظهار المبلغ المستحق" else "إخفاء المبلغ المستحق" }
                        .testTag("toggle_hide_due_button")
                ) {
                    Glyph(
                        if (hidden) IconPaths.Eye else IconPaths.EyeOff,
                        size = 19.dp,
                        color = p.sub
                    )
                }
                Tap(
                    onClick = onPay,
                    color = p.card,
                    ink = p.ink,
                    enabled = canPay,
                    modifier = Modifier
                        .semantics { contentDescription = "استلمت الدفعة" }
                        .testTag("payment_received_button")
                ) {
                    Glyph(IconPaths.Check, size = 15.dp, color = if (canPay) p.money else p.disabledInk)
                    Text(
                        "استلمت الدفعة",
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                        color = if (canPay) p.ink else p.disabledInk
                    )
                }
            }
            AnimatedAmountText(
                text = if (hidden) ltr("•••••• ${s.currency}") else Money.format(s.due, s.currency),
                style = AppType.Display,
                color = p.ink
            )
            if (s.carry != 0L) {
                AnimatedAmountText(
                    text = if (hidden) "منها مرحّل ••••" else "منها مرحّل ${Money.format(s.carry, s.currency)}",
                    style = AppType.Label.tabular(),
                    color = p.sub
                )
            }
            HorizontalDivider(color = p.line)
            Row(Modifier.height(IntrinsicSize.Min)) {
                Stat("الأجور", "${Money.formatNum(s.current.work)} ${s.currency}", p.ink, Modifier.weight(1f))
                VerticalDivider(color = p.line)
                Stat("الكريدي", "−${Money.formatNum(s.current.advances)} ${s.currency}", p.red, Modifier.weight(1f).padding(start = AppLayout.CardPad))
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) = Column(modifier) {
    Text(label, color = LocalPalette.current.sub, style = AppType.Label)
    AnimatedAmountText(text = ltr(value), style = AppType.Section.tabular(), color = color)
}

@Composable
private fun Day(
    date: String,
    records: List<RecordRow>,
    jobs: List<JobRow>,
    showItems: Boolean,
    currency: String,
    wageParts: WageParts,
    liveOldIds: Set<Long>,
    onEdit: (RecordRow) -> Unit,
    onEditJob: (JobRow) -> Unit
) {
    val p = LocalPalette.current
    val wage = Money.workTotalCents(records)
    val total = jobs.sumOf { it.cents }
    val ratioInfo = Jobs.dayRatio(date, jobs, wageParts, liveOldIds)
    val ratio = ratioInfo.ratio
    Panel {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = AppLayout.CardHeaderPadX, vertical = AppLayout.CardHeaderPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                runCatching { LocalDate.parse(date).format(day) }.getOrDefault(date),
                Modifier.weight(1f),
                style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                color = p.ink
            )
            if (ratio != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (ratio > 1) p.warn else p.chip,
                    contentColor = if (ratio > 1) p.warnInk else p.ink
                ) {
                    Text(
                        ltr("${if (ratio > 1) "▲" else "▼"} ${"%.1f".format(Locale.US, ratio)}×"),
                        Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                        style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
        HorizontalDivider(color = p.line)
        Row(Modifier.height(IntrinsicSize.Min)) {
            Side("السجل", p.green, "${Money.formatNum(wage)} $currency", p.card, Modifier.weight(1f)) {
                if (records.isEmpty()) {
                    Text("لا سجلات", Modifier.padding(vertical = 12.dp), color = p.sub, style = AppType.Label)
                }
                records.forEachIndexed { i, r ->
                    val work = r.type == "work"
                    Entry(
                        index = i,
                        name = if (!work) "كريدي" else if (r.remote) "عمل عن بعد" else "عمل بالمحل",
                        amount = if (work) "+${Money.formatNum(pay(r))}" else "−${Money.formatNum(r.cents)}",
                        color = if (work) p.money else p.red,
                        sub = if (work && r.startTime.isNotEmpty() && r.endTime.isNotEmpty()) ltr("${r.startTime}–${r.endTime}") else r.note,
                        onClick = { onEdit(r) }
                    )
                }
            }
            if (showItems) {
                VerticalDivider(color = p.line)
                Side("العناصر", p.amber, "${Money.formatNum(total)} $currency", p.tint, Modifier.weight(1f)) {
                    if (jobs.isEmpty()) {
                        Text("لا توجد عناصر", Modifier.padding(vertical = 12.dp), color = p.sub, style = AppType.Label)
                    }
                    jobs.forEachIndexed { i, j ->
                        val isUncounted = j.remote && !Jobs.isSettled(j, liveOldIds)
                        val remoteWage = Jobs.displayWageForJob(j, wageParts)
                        val prText = if (j.dev.isBlank()) "" else Jobs.isoName(j.pr)
                        val extra = when {
                            remoteWage != null -> "أجرة ${Money.format(remoteWage, currency)}"
                            j.remote && !isUncounted -> "عن بعد"
                            else -> ""
                        }
                        val subText = listOf(prText, extra).filter { it.isNotBlank() }.joinToString(" · ")
                        Entry(
                            index = i,
                            name = Jobs.isoName(j.dev.ifBlank { j.pr }),
                            amount = Money.formatNum(j.cents),
                            color = p.ink,
                            sub = subText,
                            badge = if (isUncounted) "غير محسوب" else null,
                            onClick = { onEditJob(j) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Side(
    title: String,
    dot: Color,
    total: String,
    back: Color,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val p = LocalPalette.current
    Column(modifier.fillMaxHeight().background(back)) {
        Row(
            Modifier.fillMaxWidth().background(p.band).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).background(dot, CircleShape))
            Text(title, Modifier.weight(1f).padding(start = 5.dp), color = p.sub, style = AppType.Label.copy(fontWeight = FontWeight.Bold))
            Text(ltr(total), color = p.sub, style = AppType.Label.tabular().copy(fontSize = 11.sp))
        }
        HorizontalDivider(color = p.line)
        Column(Modifier.padding(horizontal = 10.dp), content = content)
    }
}

@Composable
private fun Entry(
    index: Int,
    name: String,
    amount: String,
    color: Color,
    sub: String,
    badge: String? = null,
    onClick: (() -> Unit)? = null
) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .drawBehind {
                if (index > 0) drawLine(
                    p.edge,
                    Offset.Zero,
                    Offset(size.width, 0f),
                    1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                )
            }
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                Modifier.weight(1f),
                style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                color = p.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                ltr(amount),
                color = color,
                style = AppType.Numeral.copy(fontSize = 13.sp)
            )
        }
        if (sub.isNotBlank()) {
            Text(sub, color = p.sub, style = AppType.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!badge.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = p.warn,
                contentColor = p.warnInk
            ) {
                Text(
                    badge,
                    Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    style = AppType.Label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun Dock(
    shifts: ShiftState,
    alertHours: Int,
    showItems: Boolean,
    showBreak: Boolean,
    onAdd: () -> Unit,
    onAddJob: () -> Unit,
    onSelectTab: (NavTab) -> Unit
) {
    val p = LocalPalette.current
    val haptic = rememberLightHaptic()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(shifts.shift) {
        while (true) {
            now = System.currentTimeMillis()
            delay(5000)
        }
    }
    Column(
        Modifier.navigationBarsPadding().padding(horizontal = AppLayout.DockPadX, vertical = AppLayout.DockPadY),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ShiftBar(shifts, now, alertHours, showBreak = showBreak)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val s = shifts.shift
            Tap(
                onClick = {
                    haptic()
                    if (s == null) shifts.clockIn() else shifts.sheet = true
                },
                color = p.card,
                modifier = Modifier.weight(1f).testTag("shift_button"),
                radius = 50,
                shadow = 2
            ) {
                Box(
                    Modifier.size(22.dp).border(2.5.dp, p.ink, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (s == null) Box(Modifier.size(10.dp).border(1.5.dp, p.sub, CircleShape))
                    else Box(Modifier.size(10.dp).background(p.amber, CircleShape))
                }
                Text(
                    if (s == null) "دخول العمل" else "${ltr(clock(s.netMins(now)))} · ${if (s.breakAt > 0) "استراحة" else "في العمل"}",
                    style = AppType.Numeral
                )
            }
            Tap(
                onClick = {
                    haptic()
                    onAdd()
                },
                color = if (showItems) p.card else p.green,
                ink = if (showItems) p.ink else p.onGreen,
                modifier = Modifier
                    .semantics { contentDescription = "إضافة سجل" }
                    .testTag("add_record_button"),
                shadow = 3
            ) {
                Glyph(IconPaths.More, size = 20.dp, color = if (showItems) p.ink else p.onGreen)
            }
            if (showItems) {
                Tap(
                    onClick = {
                        haptic()
                        onAddJob()
                    },
                    color = p.green,
                    ink = p.onGreen,
                    modifier = Modifier
                        .semantics { contentDescription = "إضافة عنصر" }
                        .testTag("add_item_button"),
                    shadow = 3
                ) {
                    Text("+ عنصر", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
        BottomNavBar(activeTab = NavTab.TODAY, onSelect = onSelectTab)
    }
}

@Composable
internal fun BottomNavBar(activeTab: NavTab, onSelect: (NavTab) -> Unit) {
    val p = LocalPalette.current
    val motion = LocalMotionLevel.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = p.card,
        contentColor = p.ink,
        border = BorderStroke(1.dp, p.edge),
        shadowElevation = 5.dp
    ) {
        Row(Modifier.padding(4.dp)) {
            listOf(
                Triple(NavTab.TODAY, "اليوم", IconPaths.Today),
                Triple(NavTab.CALENDAR, "التقويم", IconPaths.Calendar),
                Triple(NavTab.SUMMARY, "الملخص", IconPaths.Chart),
                Triple(NavTab.ARCHIVE, "الأرشيف", IconPaths.Archive)
            ).forEach { (tab, title, icon) ->
                val active = tab == activeTab
                val pillColor by animateColorAsState(
                    targetValue = if (active) p.chip else Color.Transparent,
                    animationSpec = AppMotion.colorSpec(motion),
                    label = "nav_pill_${tab.name}"
                )
                val fgColor by animateColorAsState(
                    targetValue = if (active) p.ink else p.sub,
                    animationSpec = AppMotion.colorSpec(motion),
                    label = "nav_fg_${tab.name}"
                )
                val src = remember { MutableInteractionSource() }
                Surface(
                    onClick = { if (!active) onSelect(tab) },
                    interactionSource = src,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .pressScale(src, pressedScale = 0.94f)
                        .semantics { contentDescription = title }
                        .testTag("nav_${tab.name.lowercase(Locale.US)}"),
                    shape = RoundedCornerShape(18.dp),
                    color = pillColor,
                    contentColor = fgColor
                ) {
                    Column(
                        Modifier.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Glyph(icon, size = 19.dp, color = fgColor)
                        Text(
                            title,
                            style = AppType.Label.copy(fontWeight = if (active) FontWeight.Bold else FontWeight.Medium),
                            color = fgColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppLayout.CardRadius),
        color = p.card,
        contentColor = p.ink,
        border = BorderStroke(1.dp, p.line)
    ) { Column(content = content) }
}

@Composable
internal fun Tap(
    onClick: () -> Unit,
    color: Color,
    modifier: Modifier = Modifier,
    ink: Color = LocalPalette.current.ink,
    radius: Int = 14,
    shadow: Int = 0,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val p = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    val bg = if (enabled) color else p.disabledBg
    val fg = if (enabled) ink else p.disabledInk
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = src,
        modifier = modifier.pressScale(src, enabled = enabled),
        shape = RoundedCornerShape(radius.dp),
        color = bg,
        contentColor = fg,
        shadowElevation = if (enabled) shadow.dp else 0.dp,
        border = BorderStroke(1.dp, if (!enabled) p.line else if (color == p.green) p.green else p.edge)
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}
