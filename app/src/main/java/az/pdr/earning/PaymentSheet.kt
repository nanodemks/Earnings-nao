package az.pdr.earning

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

private fun parseAmountCents(text: String): Long? {
    val clean = text.trim().replace(',', '.')
    val value = clean.toDoubleOrNull() ?: return null
    if (value < 0.0) return null
    return Money.cents(value)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceivePaymentSheet(
    data: Snapshot,
    onClose: () -> Unit,
    onCompleted: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentRecords = remember(data) { data.records.filter { it.batch == 0L && it.deletedAt == 0L } }
    val due = remember(data) { Money.dueCents(data.carry, currentRecords) }
    val latestWork = remember(currentRecords) { Batches.latestWorkDate(currentRecords) }
    val migration = remember(data) { Batches.planJobMigration(data.jobs, data.records) }

    var paidDateKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val paidDate = remember(paidDateKey) { runCatching { LocalDate.parse(paidDateKey) }.getOrDefault(LocalDate.now()) }
    var amountText by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(Money.formatNum(due.coerceAtLeast(0L)).replace(",", ""))
    }
    var note by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var warnDate by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }

    val receivedCents = parseAmountCents(amountText)
    val remainCents = receivedCents?.let { due - it }
    val canSubmit = receivedCents != null && !busy

    fun executeClose() {
        val recv = receivedCents ?: return
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    Store.closeBatch(context, paidDate.format(fullDay), recv, note)
                }
            }.onSuccess {
                Toast.makeText(context, "تم الاستلام ونُقلت الفترة إلى الأرشيف", Toast.LENGTH_SHORT).show()
                onCompleted()
            }.onFailure {
                busy = false
                Toast.makeText(context, "تعذر حفظ الدفعة: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun startSubmit() {
        val paidStr = paidDate.format(fullDay)
        if (latestWork != null && paidStr < latestWork) warnDate = true else confirmClose = true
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
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("استلام الدفعة", style = AppType.Title, color = p.ink)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = p.tint,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("المستحق الآن", Modifier.weight(1f), style = AppType.Body, color = p.sub)
                        Text(Money.formatSigned(due, data.currency), style = AppType.Section.tabular(), color = p.ink)
                    }
                }

                Tap(
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> paidDateKey = LocalDate.of(y, m + 1, d).toString() },
                            paidDate.year,
                            paidDate.monthValue - 1,
                            paidDate.dayOfMonth
                        ).show()
                    },
                    color = p.card,
                    modifier = Modifier.fillMaxWidth().testTag("pay_date_button")
                ) {
                    Glyph(IconPaths.Calendar, size = 18.dp, color = p.sub)
                    Text(
                        "تاريخ الاستلام: ${paidDate.format(day)}",
                        style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                    )
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("المبلغ المستلم (${data.currency})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = AppType.Section.tabular(),
                    isError = amountText.isNotBlank() && receivedCents == null,
                    supportingText = {
                        when {
                            receivedCents == null -> Text("أدخل مبلغاً صحيحاً (صفر أو أكثر)", color = p.red)
                            remainCents != null -> Text(
                                Batches.formatRemainMessage(remainCents, data.currency),
                                color = if (remainCents > 0) p.warnInk else p.money
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("pay_amount_input")
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("ملاحظة (اختيارية)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("pay_note_input")
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(onClick = onClose, color = p.chip, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text("إلغاء", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = ::startSubmit,
                        color = p.green,
                        ink = p.onGreen,
                        enabled = canSubmit,
                        modifier = Modifier.weight(1f).testTag("pay_submit_button")
                    ) {
                        Text(if (busy) "جارٍ الحفظ…" else "تأكيد الاستلام", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }

    if (warnDate && latestWork != null) {
        val formattedLast = runCatching { LocalDate.parse(latestWork).format(day) }.getOrDefault(latestWork)
        AlertDialog(
            onDismissRequest = { warnDate = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("تاريخ الاستلام قبل آخر يوم عمل", style = AppType.Section) },
            text = {
                Text("آخر يوم عمل في هذه الدفعة: $formattedLast. هل تاريخ الاستلام صحيح؟", style = AppType.Body)
            },
            confirmButton = {
                TextButton(onClick = { warnDate = false; confirmClose = true }) {
                    Text("نعم، صحيح", color = p.money, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { warnDate = false }) { Text("تعديل", color = p.sub) }
            }
        )
    }

    if (confirmClose && receivedCents != null) {
        val moved = migration.movedJobIds.size
        val staying = migration.stayingRemoteCount
        val extra = buildString {
            if (moved > 0) append(" ومعها $moved عنصر.")
            if (staying > 0) append(" يبقى $staying عنصر «عن بعد» غير محسوب في الفترة الحالية.")
        }
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("تأكيد الاستلام؟", style = AppType.Section) },
            text = {
                Text(
                    "استلام ${Money.format(receivedCents, data.currency)}. ستنتقل ${currentRecords.size} سجل إلى الأرشيف.$extra",
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { confirmClose = false; executeClose() },
                    modifier = Modifier.testTag("confirm_close_batch")
                ) { Text("تأكيد", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubPaySheet(
    batch: PaymentRow,
    existingPays: List<PayRow>,
    editingPay: PayRow?,
    laterBatchCount: Int,
    batchRecords: List<RecordRow>,
    currency: String,
    currentCarryCents: Long,
    onClose: () -> Unit,
    onSaved: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestWork = remember(batchRecords) { Batches.latestWorkDate(batchRecords) }

    var payDate by remember {
        mutableStateOf(
            runCatching { LocalDate.parse(editingPay?.date ?: "") }.getOrDefault(LocalDate.now())
        )
    }
    var amountText by remember {
        mutableStateOf(
            if (editingPay != null) Money.formatNum(editingPay.cents).replace(",", "")
            else Money.formatNum(maxOf(0L, batch.remain)).replace(",", "")
        )
    }
    var note by remember { mutableStateOf(editingPay?.note ?: "") }
    var busy by remember { mutableStateOf(false) }
    var warnDate by remember { mutableStateOf(false) }
    var confirmSaveDelta by remember { mutableStateOf<Long?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val amountCents = parseAmountCents(amountText)
    val baseWithoutEdited = existingPays.sumOf { it.cents } - (editingPay?.cents ?: 0L)
    val previewTotal = amountCents?.let { baseWithoutEdited + it }
    val previewRemain = previewTotal?.let { batch.due - it }

    fun buildNextPays(cents: Long): List<PayRow> {
        val dateStr = payDate.format(fullDay)
        val cleanNote = note.trim()
        return if (editingPay != null) {
            existingPays.map {
                if (it.n == editingPay.n) it.copy(date = dateStr, cents = cents, note = cleanNote) else it
            }
        } else {
            val nextOldId = maxOf(System.currentTimeMillis(), (existingPays.maxOfOrNull { it.oldId } ?: 0L) + 1L)
            existingPays + PayRow(batch = batch.id, oldId = nextOldId, date = dateStr, cents = cents, note = cleanNote)
        }
    }

    fun persist(nextPays: List<PayRow>, toast: String) {
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { Store.updateBatchPays(context, batch.id, nextPays) }
            }.onSuccess {
                Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
                onSaved()
            }.onFailure {
                busy = false
                Toast.makeText(context, "تعذر الحفظ: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun proceedSave() {
        val cents = amountCents ?: return
        val next = buildNextPays(cents)
        val delta = next.sumOf { it.cents } - batch.received
        if (delta == 0L) persist(next, if (editingPay != null) "تم تعديل الدفعة" else "تمت إضافة الدفعة")
        else confirmSaveDelta = delta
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
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (editingPay != null) "تعديل دفعة مستلمة" else "إضافة دفعة مستلمة",
                    style = AppType.Title,
                    color = p.ink
                )
                Text(
                    "المستحق: ${Money.formatSigned(batch.due, currency)} · المستلم حالياً: ${Money.format(batch.received, currency)}",
                    style = AppType.Label.tabular(),
                    color = p.sub
                )
                Surface(shape = RoundedCornerShape(12.dp), color = p.warn, contentColor = p.warnInk) {
                    Text(
                        buildString {
                            append("أي تغيير في مجموع المستلم يغيّر المرحّل إلى الفترة الحالية بالفرق نفسه")
                            if (laterBatchCount > 0) append("، ويظهر في الدفعات اللاحقة كسطر «تسوية من دفعة سابقة» دون تغيير مستحقها.")
                            else append(".")
                        },
                        Modifier.fillMaxWidth().padding(10.dp),
                        style = AppType.Label
                    )
                }

                Tap(
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> payDate = LocalDate.of(y, m + 1, d) },
                            payDate.year,
                            payDate.monthValue - 1,
                            payDate.dayOfMonth
                        ).show()
                    },
                    color = p.card,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Glyph(IconPaths.Calendar, size = 18.dp, color = p.sub)
                    Text("التاريخ: ${payDate.format(day)}", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("المبلغ ($currency)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = AppType.Section.tabular(),
                    isError = amountText.isNotBlank() && amountCents == null,
                    supportingText = {
                        when {
                            amountCents == null -> Text("أدخل مبلغاً صحيحاً (صفر أو أكثر)", color = p.red)
                            previewRemain != null -> Text(
                                Batches.formatRemainMessage(previewRemain, currency, prefix = "بعدها: "),
                                color = if (previewRemain > 0) p.warnInk else p.money
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("subpay_amount_input")
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("ملاحظة (اختيارية)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (editingPay != null) {
                        Tap(
                            onClick = { confirmDelete = true },
                            color = p.card,
                            ink = p.red,
                            enabled = !busy,
                            modifier = Modifier.testTag("subpay_delete_button")
                        ) {
                            Glyph(IconPaths.Trash, size = 16.dp, color = p.red)
                            Text("حذف", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                    Tap(onClick = onClose, color = p.chip, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text("إلغاء", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = {
                            val d = payDate.format(fullDay)
                            val sameDate = editingPay != null && editingPay.date == d
                            if (!sameDate && latestWork != null && d < latestWork) warnDate = true
                            else proceedSave()
                        },
                        color = p.green,
                        ink = p.onGreen,
                        enabled = amountCents != null && !busy,
                        modifier = Modifier.weight(1f).testTag("subpay_save_button")
                    ) {
                        Text("حفظ", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }

    if (warnDate && latestWork != null) {
        val formattedLast = runCatching { LocalDate.parse(latestWork).format(day) }.getOrDefault(latestWork)
        AlertDialog(
            onDismissRequest = { warnDate = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("تاريخ الدفعة قبل آخر يوم عمل", style = AppType.Section) },
            text = { Text("آخر يوم عمل في هذه الدفعة: $formattedLast. هل التاريخ صحيح؟", style = AppType.Body) },
            confirmButton = {
                TextButton(onClick = { warnDate = false; proceedSave() }) {
                    Text("نعم، صحيح", color = p.money, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { warnDate = false }) { Text("تعديل", color = p.sub) }
            }
        )
    }

    confirmSaveDelta?.let { delta ->
        val nextCarry = currentCarryCents - delta
        AlertDialog(
            onDismissRequest = { confirmSaveDelta = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text(if (editingPay != null) "تعديل الدفعة؟" else "إضافة الدفعة؟", style = AppType.Section) },
            text = {
                Text(
                    "مجموع المستلم يتغير بمقدار ${Money.formatSigned(delta, currency)} ويصبح المرحّل إلى الفترة الحالية ${Money.formatSigned(nextCarry, currency)}.",
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = amountCents ?: return@TextButton
                    confirmSaveDelta = null
                    persist(buildNextPays(cents), if (editingPay != null) "تم تعديل الدفعة" else "تمت إضافة الدفعة")
                }) { Text("متابعة", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSaveDelta = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (confirmDelete && editingPay != null) {
        val nextCarry = currentCarryCents + editingPay.cents
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("حذف هذه الدفعة؟", style = AppType.Section) },
            text = {
                Text(
                    "يتغير مجموع المستلم بمقدار ${Money.formatSigned(-editingPay.cents, currency)} ويصبح المرحّل إلى الفترة الحالية ${Money.formatSigned(nextCarry, currency)}.",
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val remaining = existingPays.filter { it.n != editingPay.n }
                    persist(remaining, "تم حذف الدفعة")
                }) { Text("حذف", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}
