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

@Composable
fun TrashScreen(
    modifier: Modifier = Modifier,
    data: Snapshot?,
    shifts: ShiftState,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = data?.currency ?: "DH"
    val trashed = remember(data) {
        data?.records.orEmpty()
            .filter { it.deletedAt > 0L }
            .sortedByDescending { it.deletedAt }
    }
    var deleteTarget by remember { mutableStateOf<RecordRow?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    fun restore(row: RecordRow) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { Store.restore(context, row.n) }
            }.onSuccess {
                onDataChanged()
                shifts.undo = Undo("استُعيد السجل") {
                    scope.launch {
                        withContext(Dispatchers.IO) { Store.put(context, row) }
                        onDataChanged()
                    }
                }
            }.onFailure {
                Toast.makeText(context, "تعذرت الاستعادة: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun deleteForever(row: RecordRow) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { Store.remove(context, row.n) }
            }.onSuccess {
                onDataChanged()
            }.onFailure {
                Toast.makeText(context, "تعذر الحذف النهائي: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun emptyAll() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { Store.clearTrash(context) }
            }.onSuccess {
                onDataChanged()
            }.onFailure {
                Toast.makeText(context, "تعذر إفراغ السلة: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
            ) {
                Glyph(IconPaths.Back, color = p.ink)
            }
            Text("سلة المحذوفات", style = AppType.Title, color = p.ink, modifier = Modifier.weight(1f))
            if (trashed.isNotEmpty()) {
                TextButton(
                    onClick = { confirmEmpty = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("empty_trash_button")
                ) {
                    Text("إفراغ", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.red)
                }
            }
        }

        if (trashed.isEmpty()) {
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
                    Text(
                        "أي سجل تحذفه يظهر هنا لتتمكن من استعادته قبل الحذف النهائي.",
                        style = AppType.Body,
                        color = p.sub
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(trashed, key = { it.n }) { row ->
                    val work = row.type == "work"
                    val label = if (!work) "كريدي" else if (row.remote) "عمل عن بعد" else "عمل بالمحل"
                    val amountText = if (work) "+${Money.formatNum(pay(row))} $currency" else "−${Money.formatNum(row.cents)} $currency"
                    val dateText = runCatching { LocalDate.parse(row.date).format(day) }.getOrDefault(row.date)
                    val deletedDate = runCatching {
                        Instant.ofEpochMilli(row.deletedAt).atZone(ZoneId.systemDefault()).toLocalDate().format(fullDay)
                    }.getOrDefault("")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, style = AppType.Section, color = p.ink, modifier = Modifier.weight(1f))
                                Text(ltr(amountText), style = AppType.Numeral, color = if (work) p.money else p.red)
                            }
                            Text(
                                buildString {
                                    append(dateText)
                                    if (work && row.startTime.isNotEmpty() && row.endTime.isNotEmpty()) {
                                        append(" · ")
                                        append(ltr("${row.startTime}–${row.endTime}"))
                                    }
                                    if (row.note.isNotBlank()) {
                                        append(" · ")
                                        append(row.note)
                                    }
                                },
                                style = AppType.Label,
                                color = p.sub
                            )
                            if (deletedDate.isNotEmpty()) {
                                Text("حُذف في ${ltr(deletedDate)}", style = AppType.Label.tabular(), color = p.sub)
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Tap(
                                    onClick = { restore(row) },
                                    color = p.green,
                                    ink = p.onGreen,
                                    modifier = Modifier.weight(1f).testTag("restore_record_${row.n}")
                                ) {
                                    Glyph(IconPaths.Restore, size = 16.dp, color = p.onGreen)
                                    Text("استعادة", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                                }
                                Tap(
                                    onClick = { deleteTarget = row },
                                    color = p.card,
                                    ink = p.red,
                                    modifier = Modifier.weight(1f).testTag("delete_forever_${row.n}")
                                ) {
                                    Glyph(IconPaths.Trash, size = 16.dp, color = p.red)
                                    Text("حذف نهائي", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("حذف نهائي؟", style = AppType.Section) },
            text = { Text("سيُحذف هذا السجل نهائياً ولن يمكن التراجع عن ذلك.", style = AppType.Body) },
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
            text = { Text("سيُحذف ${trashed.size} سجل نهائياً ولن يمكن استعادتها.", style = AppType.Body) },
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
