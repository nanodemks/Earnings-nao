package az.pdr.earning

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiSuggestionsSheet(
    data: Snapshot?,
    onDataChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var armClearAll by remember { mutableStateOf(false) }
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }

    val existingWorkDates = remember(data) {
        data?.records.orEmpty()
            .filter { it.type == "work" && !it.remote && it.deletedAt == 0L }
            .map { it.date }
            .toSet()
    }
    val rate = data?.defaultRate ?: 10

    val suggestions = remember(version, existingWorkDates) {
        val now = System.currentTimeMillis()
        WifiLogic.buildSuggestions(
            sessions = Probe.sessions(context, now),
            workIds = Probe.workIds(context),
            existingWorkDates = existingWorkDates,
            doneKeys = Probe.doneKeys(context),
            skippedKeys = Probe.skippedKeys(context),
            nowMs = now
        )
    }

    val totalPending = remember(suggestions) { suggestions.sumOf { it.sessions.size } }

    fun saveSuggestedRecord(date: String, startMs: Long, endMs: Long, breakMins: Int, keys: List<String>) {
        scope.launch {
            val rec = WifiLogic.recordFromSession(date, startMs, endMs, breakMins, rate)
            runCatching {
                withContext(Dispatchers.IO) {
                    EarningRepository.get(context).putRecord(rec)
                    Probe.markDone(context, keys)
                    WidgetUpdater.syncFromRoomBlocking(context)
                }
            }.onSuccess {
                version++
                onDataChanged()
                Toast.makeText(context, "أُضيف السجل (${WifiLogic.formatHm(startMs)} – ${WifiLogic.formatHm(endMs)})", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "تعذرت الإضافة: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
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
                    .padding(horizontal = 16.dp)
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
                    Probe.count(context) == 0 -> {
                        EmptyWifiHint("لم تُضَف شبكة عمل بعد. افتح إعدادات الواي فاي وأضف شبكتك.")
                    }
                    suggestions.isEmpty() -> {
                        EmptyWifiHint("لا توجد فترات عمل بانتظار المراجعة خلال آخر 14 يوماً.")
                    }
                    else -> {
                        suggestions.forEach { day ->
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
                                                Text(
                                                    ltr(range),
                                                    style = AppType.Numeral.copy(color = p.ink)
                                                )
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
                                            Tap(
                                                onClick = {
                                                    Probe.markSkipped(context, s.keys)
                                                    version++
                                                },
                                                color = p.card,
                                                ink = p.sub,
                                                modifier = Modifier.testTag("wifi_skip_${s.key}")
                                            ) {
                                                Text("تجاهل", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                            Tap(
                                                onClick = {
                                                    saveSuggestedRecord(day.date, s.startMs, endMs, 0, s.keys)
                                                },
                                                color = p.accent,
                                                ink = p.onAccent,
                                                modifier = Modifier.testTag("wifi_add_${s.key}")
                                            ) {
                                                Text("أضف", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                            }
                                        }
                                    }

                                    if (day.canMerge) {
                                        Tap(
                                            onClick = {
                                                saveSuggestedRecord(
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

                        Tap(
                            onClick = {
                                if (!armClearAll) {
                                    armClearAll = true
                                } else {
                                    val allKeys = suggestions.flatMap { d -> d.sessions.flatMap { it.keys } }
                                    Probe.markSkipped(context, allKeys)
                                    armClearAll = false
                                    version++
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
