package az.pdr.earning

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalSearchSheet(
    data: Snapshot?,
    onClose: () -> Unit,
    onOpenRecord: (RecordRow) -> Unit,
    onOpenJob: (JobRow) -> Unit,
    onOpenArchivedBatch: (Long) -> Unit,
    includeJobs: Boolean = true
) {
    val p = LocalPalette.current
    val currency = data?.currency ?: "DH"
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(GlobalSearchFilter.ALL.name) }
    val filter = remember(filterName, includeJobs) {
        val raw = runCatching { GlobalSearchFilter.valueOf(filterName) }.getOrDefault(GlobalSearchFilter.ALL)
        if (!includeJobs && raw == GlobalSearchFilter.JOBS) GlobalSearchFilter.ALL else raw
    }

    val results = remember(data, query, filter, includeJobs) {
        val raw = GlobalSearch.search(data, query, filter)
        if (includeJobs) raw else raw.filterIsInstance<GlobalSearchResult.Record>()
    }
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val allRecords = remember(data) { data?.records.orEmpty() }
    val liveOldIds = remember(allRecords) { Jobs.liveRecordOldIds(allRecords) }
    val wageParts = remember(allRecords, allJobs) { Jobs.wageParts(allRecords, allJobs) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.bg,
        contentColor = p.ink
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .padding(horizontal = AppLayout.SheetPadX)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "البحث الشامل",
                        Modifier.weight(1f),
                        style = AppType.Title,
                        color = p.ink
                    )
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .semantics { contentDescription = "إغلاق البحث" }
                            .testTag("global_search_close")
                    ) {
                        Glyph(IconPaths.Close, color = p.ink)
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_search_input"),
                    placeholder = {
                        Text(
                            "ابحث عن جهاز، مشكلة، ملاحظة أو تاريخ…",
                            style = AppType.Body
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    leadingIcon = {
                        Glyph(IconPaths.Search, size = 18.dp, color = p.sub)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" },
                                modifier = Modifier
                                    .semantics { contentDescription = "مسح البحث" }
                                    .testTag("global_search_clear")
                            ) {
                                Glyph(IconPaths.Close, size = 18.dp, color = p.sub)
                            }
                        }
                    }
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GlobalSearchFilter.entries
                        .filter { includeJobs || it != GlobalSearchFilter.JOBS }
                        .forEach { item ->
                        val selected = filter == item
                        Surface(
                            onClick = { filterName = item.name },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("global_search_filter_${item.name.lowercase()}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) p.ink else p.card,
                            contentColor = if (selected) p.bg else p.ink,
                            border = if (selected) null else BorderStroke(1.dp, p.line)
                        ) {
                            Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                Text(item.label, style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }

                Text(
                    if (query.isBlank()) "أحدث النتائج (${ltr("${results.size}")})"
                    else "عدد النتائج: ${ltr("${results.size}")}",
                    style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                    color = p.sub
                )

                if (results.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Glyph(IconPaths.Search, size = 28.dp, color = p.sub)
                            Text(
                                if (query.isBlank()) "لا توجد سجلات أو عناصر للبحث فيها"
                                else "لا توجد نتائج مطابقة لـ «${query.trim()}»",
                                style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                                color = p.ink
                            )
                            if (query.isNotBlank() || filter != GlobalSearchFilter.ALL) {
                                TextButton(
                                    onClick = {
                                        query = ""
                                        filterName = GlobalSearchFilter.ALL.name
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("مسح البحث والتصفية", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.money)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(results, key = { it.key }) { result ->
                            val isArchived = result.batchId != 0L
                            val periodBadge = if (isArchived) {
                                "دفعة ${ltr(result.batchPaidAt ?: "")}".trim()
                            } else {
                                "الفترة الحالية"
                            }
                            val dateLabel = runCatching { LocalDate.parse(result.date).format(day) }
                                .getOrDefault(result.date)

                            when (result) {
                                is GlobalSearchResult.Record -> {
                                    val r = result.row
                                    val work = r.type == "work"
                                    val title = when {
                                        !work -> "كريدي"
                                        r.remote -> "عمل عن بعد"
                                        else -> "عمل بالمحل"
                                    }
                                    val amt = if (work) "+${Money.formatNum(pay(r))} $currency" else "−${Money.formatNum(r.cents)} $currency"
                                    SearchResultCard(
                                        title = title,
                                        amount = ltr(amt),
                                        amountColor = if (work) p.money else p.red,
                                        dateLabel = dateLabel,
                                        periodBadge = periodBadge,
                                        isArchived = isArchived,
                                        subtitle = buildString {
                                            if (work && !r.remote && r.mins > 0) append(ltr(clock(r.mins.toInt())))
                                            if (r.note.isNotBlank()) {
                                                if (isNotEmpty()) append(" · ")
                                                append(r.note)
                                            }
                                            if (isArchived) {
                                                if (isNotEmpty()) append(" · ")
                                                append("اضغط لفتح الدفعة")
                                            }
                                        },
                                        onClick = {
                                            onClose()
                                            if (isArchived) onOpenArchivedBatch(result.batchId)
                                            else onOpenRecord(r)
                                        }
                                    )
                                }

                                is GlobalSearchResult.Job -> {
                                    val j = result.row
                                    val remoteWage = Jobs.displayWageForJob(j, wageParts)
                                    val uncounted = j.remote && !Jobs.isSettled(j, liveOldIds)
                                    SearchResultCard(
                                        title = Jobs.isoName(j.dev.ifBlank { j.pr }),
                                        amount = Money.format(j.cents, currency),
                                        amountColor = p.ink,
                                        dateLabel = dateLabel,
                                        periodBadge = periodBadge,
                                        isArchived = isArchived,
                                        subtitle = buildString {
                                            if (j.dev.isNotBlank() && j.pr.isNotBlank()) append(Jobs.isoName(j.pr))
                                            when {
                                                remoteWage != null -> {
                                                    if (isNotEmpty()) append(" · ")
                                                    append("عن بعد (${Money.format(remoteWage, currency)})")
                                                }
                                                uncounted -> {
                                                    if (isNotEmpty()) append(" · ")
                                                    append("عن بعد · غير محسوب")
                                                }
                                                j.remote -> {
                                                    if (isNotEmpty()) append(" · ")
                                                    append("عن بعد")
                                                }
                                            }
                                        },
                                        onClick = {
                                            onClose()
                                            onOpenJob(j)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    title: String,
    amount: String,
    amountColor: androidx.compose.ui.graphics.Color,
    dateLabel: String,
    periodBadge: String,
    isArchived: Boolean,
    subtitle: String,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    title,
                    Modifier.weight(1f),
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                    color = p.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(amount, style = AppType.Numeral, color = amountColor)
            }
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = AppType.Label,
                    color = p.sub,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(dateLabel, style = AppType.Label.tabular(), color = p.sub)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isArchived) p.chip else p.warn
                ) {
                    Text(
                        periodBadge,
                        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                        color = if (isArchived) p.sub else p.warnInk
                    )
                }
            }
        }
    }
}
