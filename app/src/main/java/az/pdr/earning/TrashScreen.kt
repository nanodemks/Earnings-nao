package az.pdr.earning

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private sealed interface TrashDeleteTarget {
    data class Record(val row: RecordRow) : TrashDeleteTarget
    data class Job(val row: JobRow) : TrashDeleteTarget
}

@Composable
fun TrashScreen(
    modifier: Modifier = Modifier,
    data: Snapshot?,
    appPrefs: AppPrefs,
    shifts: ShiftState,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = data?.currency ?: "DH"
    val trashedRecords = remember(data) {
        data?.records.orEmpty().filter { it.deletedAt > 0L }.sortedByDescending { it.deletedAt }
    }
    val trashedJobs = remember(data) {
        data?.jobs.orEmpty().filter { it.deletedAt > 0L }.sortedByDescending { it.deletedAt }
    }
    val totalCount = trashedRecords.size + trashedJobs.size
    var deleteTarget by remember { mutableStateOf<TrashDeleteTarget?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    fun restoreRecord(row: RecordRow) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Store.restore(context, row.n) } }
                .onSuccess {
                    onDataChanged()
                    shifts.undo = Undo("استُعيد السجل") {
                        scope.launch {
                            withContext(Dispatchers.IO) { Store.put(context, row) }
                            onDataChanged()
                        }
                    }
                }
                .onFailure { Toast.makeText(context, "تعذرت الاستعادة: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    fun restoreJob(row: JobRow) {
        scope.launch {
            val prevLinked = if (row.remote && row.rid != 0L && row.batch == 0L) {
                data?.records?.firstOrNull { it.oldId == row.rid }
            } else {
                null
            }
            runCatching { withContext(Dispatchers.IO) { Store.restoreJob(context, row.n) } }
                .onSuccess {
                    onDataChanged()
                    shifts.undo = Undo("استُعيد العنصر") {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                Store.putJob(context, row)
                                if (prevLinked != null) {
                                    Store.put(context, prevLinked)
                                }
                            }
                            onDataChanged()
                        }
                    }
                }
                .onFailure { Toast.makeText(context, "تعذرت الاستعادة: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    fun deleteForever(target: TrashDeleteTarget) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    when (target) {
                        is TrashDeleteTarget.Record -> Store.remove(context, target.row.n)
                        is TrashDeleteTarget.Job -> Store.removeJob(context, target.row.n)
                    }
                }
            }.onSuccess { onDataChanged() }
                .onFailure { Toast.makeText(context, "تعذر الحذف النهائي: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    fun emptyAll() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    data?.let { snap ->
                        if (BackupSafety.hasMeaningfulData(snap)) {
                            BackupManager.saveLocalBackup(context, snap, BackupKind.SAFETY)
                        }
                    }
                    EarningRepository.get(context).clearAllTrash()
                }
            }.onSuccess {
                onDataChanged()
                Toast.makeText(context, "أُفرغت السلة (حُفظت نسخة أمان أولاً)", Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, "تعذر إفراغ السلة: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .semantics { contentDescription = "رجوع" }
                    .testTag("trash_back_button")
            ) { Glyph(IconPaths.Back, color = p.ink) }
            Text("سلة المحذوفات", style = AppType.Title, color = p.ink, modifier = Modifier.weight(1f))
            if (totalCount > 0) {
                TextButton(
                    onClick = { confirmEmpty = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("empty_trash_button")
                ) { Text("إفراغ", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.red) }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("تفريغ تلقائي بعد 30 يوماً", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                    Text("تُحذف العناصر والسجلات تلقائياً بعد مرور شهر على حذفها", style = AppType.Label, color = p.sub)
                }
                Switch(
                    checked = appPrefs.trashAutoClean,
                    onCheckedChange = { appPrefs.updateTrashAutoClean(it) },
                    modifier = Modifier.testTag("toggle_trash_auto_clean"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = p.onGreen,
                        checkedTrackColor = p.green,
                        uncheckedThumbColor = p.sub,
                        uncheckedTrackColor = p.chip
                    )
                )
            }
        }

        val nowMs = remember { System.currentTimeMillis() }

        if (totalCount == 0) {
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
                    Glyph(IconPaths.EmptyBox, size = 36.dp, color = p.sub)
                    Text("سلة المحذوفات فارغة", style = AppType.Section, color = p.ink)
                    Text("أي سجل أو عنصر تحذفه يظهر هنا لتتمكن من استعادته قبل الحذف النهائي.", style = AppType.Body, color = p.sub)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                if (trashedRecords.isNotEmpty()) {
                    item {
                        Text("السجلات المحذوفة (${trashedRecords.size})", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                    }
                    items(trashedRecords, key = { "rec_${it.n}" }) { row ->
                        val work = row.type == "work"
                        val label = if (!work) "كريدي" else if (row.remote) "عمل عن بعد" else "عمل بالمحل"
                        val amountText = if (work) "+${Money.formatNum(pay(row))} $currency" else "−${Money.formatNum(row.cents)} $currency"
                        val dateText = runCatching { LocalDate.parse(row.date).format(day) }.getOrDefault(row.date)
                        val deletedDate = formatMillisDate(row.deletedAt)
                        val daysLeft = if (appPrefs.trashAutoClean) TrashRetention.remainingDays(row.deletedAt, nowMs) else null
                        TrashItemCard(
                            title = label,
                            amount = ltr(amountText),
                            amountColor = if (work) p.money else p.red,
                            subtitle = buildString {
                                append(dateText)
                                if (work && row.startTime.isNotEmpty() && row.endTime.isNotEmpty()) {
                                    append(" · ")
                                    append(ltr("${row.startTime}–${row.endTime}"))
                                }
                                if (row.note.isNotBlank()) append(" · ${row.note}")
                            },
                            deletedDate = deletedDate,
                            daysLeft = daysLeft,
                            restoreTag = "restore_record_${row.n}",
                            deleteTag = "delete_forever_${row.n}",
                            onRestore = { restoreRecord(row) },
                            onDelete = { deleteTarget = TrashDeleteTarget.Record(row) }
                        )
                    }
                }

                if (trashedJobs.isNotEmpty()) {
                    item {
                        Text("العناصر المحذوفة (${trashedJobs.size})", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                    }
                    items(trashedJobs, key = { "job_${it.n}" }) { row ->
                        val dateText = runCatching { LocalDate.parse(row.date).format(day) }.getOrDefault(row.date)
                        val daysLeft = if (appPrefs.trashAutoClean) TrashRetention.remainingDays(row.deletedAt, nowMs) else null
                        TrashItemCard(
                            title = Jobs.isoName(row.dev.ifBlank { row.pr }),
                            amount = Money.format(row.cents, currency),
                            amountColor = p.ink,
                            subtitle = buildString {
                                append(dateText)
                                if (row.dev.isNotBlank() && row.pr.isNotBlank()) append(" · ${Jobs.isoName(row.pr)}")
                                if (row.remote) append(" · عن بعد")
                                if (row.ab != 0L) append(" · يعود لدفعته المؤرشفة")
                            },
                            deletedDate = formatMillisDate(row.deletedAt),
                            daysLeft = daysLeft,
                            restoreTag = "restore_job_${row.n}",
                            deleteTag = "delete_job_forever_${row.n}",
                            onRestore = { restoreJob(row) },
                            onDelete = { deleteTarget = TrashDeleteTarget.Job(row) }
                        )
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        val kindName = if (target is TrashDeleteTarget.Record) "هذا السجل" else "هذا العنصر"
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("حذف نهائي؟", style = AppType.Section) },
            text = { Text("سيُحذف $kindName نهائياً ولن يمكن التراجع عن ذلك.", style = AppType.Body) },
            confirmButton = {
                TextButton(
                    onClick = { deleteForever(target); deleteTarget = null },
                    modifier = Modifier.testTag("confirm_delete_forever")
                ) { Text("حذف نهائي", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("إفراغ سلة المحذوفات؟", style = AppType.Section) },
            text = {
                Text(
                    "سيُحذف ${trashedRecords.size} سجل و${trashedJobs.size} عنصر نهائياً ولن يمكن استعادتها.",
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { emptyAll(); confirmEmpty = false },
                    modifier = Modifier.testTag("confirm_empty_trash")
                ) { Text("إفراغ السلة", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

private fun formatMillisDate(ms: Long): String = runCatching {
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().format(fullDay)
}.getOrDefault("")

@Composable
private fun TrashItemCard(
    title: String,
    amount: String,
    amountColor: androidx.compose.ui.graphics.Color,
    subtitle: String,
    deletedDate: String,
    daysLeft: Int?,
    restoreTag: String,
    deleteTag: String,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    val p = LocalPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = AppType.Section, color = p.ink, modifier = Modifier.weight(1f))
                Text(amount, style = AppType.Numeral, color = amountColor)
            }
            Text(subtitle, style = AppType.Label, color = p.sub)
            if (deletedDate.isNotEmpty() || daysLeft != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (deletedDate.isNotEmpty()) {
                        Text("حُذف في ${ltr(deletedDate)}", style = AppType.Label.tabular(), color = p.sub, modifier = Modifier.weight(1f))
                    }
                    if (daysLeft != null) {
                        val remainText = when {
                            daysLeft <= 0 -> "يُحذف اليوم"
                            daysLeft == 1 -> "متبقٍ يوم واحد"
                            daysLeft == 2 -> "متبقٍ يومان"
                            daysLeft in 3..10 -> "متبقٍ ${ltr("$daysLeft")} أيام"
                            else -> "متبقٍ ${ltr("$daysLeft")} يوماً"
                        }
                        Text(
                            remainText,
                            style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                            color = if (daysLeft <= 5) p.red else p.sub
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = onRestore,
                    color = p.green,
                    ink = p.onGreen,
                    modifier = Modifier.weight(1f).testTag(restoreTag)
                ) {
                    Glyph(IconPaths.Restore, size = 16.dp, color = p.onGreen)
                    Text("استعادة", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
                Tap(
                    onClick = onDelete,
                    color = p.card,
                    ink = p.red,
                    modifier = Modifier.weight(1f).testTag(deleteTag)
                ) {
                    Glyph(IconPaths.Trash, size = 16.dp, color = p.red)
                    Text("حذف نهائي", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}
