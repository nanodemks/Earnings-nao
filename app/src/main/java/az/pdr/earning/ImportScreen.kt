package az.pdr.earning

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

@Composable
fun ImportScreen(modifier: Modifier, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<Pair<String, Snapshot>?>(null) }
    var saved by remember { mutableStateOf<Summary?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var locked by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { Store.load(context)?.let(Backup::summarize) } }
            .onSuccess { saved = it }
            .onFailure { message = "تعذرت قراءة المحفوظ: ${it.message}" }
    }

    fun load(text: String, key: String?) {
        scope.launch {
            message = "جارٍ القراءة…"
            val result = withContext(Dispatchers.Default) {
                runCatching { Backup.parse(if (key == null) text else Backup.decrypt(text, key)) }
            }
            file = result.getOrNull()?.let { text to it }
            message = when {
                result.isSuccess -> ""
                key != null -> "تعذر فتح الملف. تأكد من كلمة السر وأعد اختياره."
                else -> "هذا ليس ملف نسخة من تطبيق العمل. اختر ملف earnings-backup."
            }
        }
    }

    fun save(text: String, snapshot: Snapshot) {
        scope.launch {
            message = "جارٍ الحفظ…"
            withContext(Dispatchers.IO) {
                runCatching {
                    Store.save(context, snapshot, text)
                    Backup.summarize(Store.load(context)!!)
                }
            }.onSuccess {
                saved = it
                file = null
                message = if (it == Backup.summarize(snapshot)) "✓ حُفظ، والمحفوظ يطابق الملف."
                else "تنبيه: المحفوظ لا يطابق الملف."
            }.onFailure { message = "تعذر الحفظ: ${it.message}" }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        file = null
        message = ""
        runCatching {
            val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            if (Backup.isEncrypted(text)) locked = text else load(text, null)
        }.onFailure { message = "تعذرت قراءة الملف. اختر ملف earnings-backup." }
    }

    BackHandler(onBack = onBack)

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("مطابقة الاستيراد", style = MaterialTheme.typography.titleLarge)
        Text("اختر ملفًا وطابق أرقامه، ثم احفظه.")
        Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("اختيار ملف النسخة")
        }
        if (message.isNotEmpty()) Text(message)
        val chosen = file
        if (chosen != null) {
            val (text, snapshot) = chosen
            Text("من الملف (لم يُحفظ بعد)", style = MaterialTheme.typography.titleMedium)
            Button(
                onClick = { confirm = true },
                enabled = snapshot.oddRates == 0,
                modifier = Modifier.fillMaxWidth()
            ) { Text("حفظ في التطبيق") }
            Report(Backup.summarize(snapshot))
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("حفظ البيانات؟") },
                text = { Text("ستستبدل ${snapshot.records.size} سجلًا من الملف البيانات المحفوظة في التطبيق الجديد.") },
                confirmButton = { TextButton(onClick = { confirm = false; save(text, snapshot) }) { Text("حفظ") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("إلغاء") } }
            )
        } else saved?.let {
            Text("المحفوظ في التطبيق", style = MaterialTheme.typography.titleMedium)
            Report(it)
        }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("رجوع") }
    }

    locked?.let { text ->
        AlertDialog(
            onDismissRequest = { locked = null; password = "" },
            title = { Text("الملف مشفر") },
            text = {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("كلمة السر") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = { load(text, password); locked = null; password = "" }) { Text("فتح") }
            },
            dismissButton = { TextButton(onClick = { locked = null; password = "" }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun Report(s: Summary) {
    val format = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
    fun money(cents: Long) = "\u2066${format.format(cents / 100.0)} ${s.currency}\u2069"
    val minutes = Math.round(s.current.minutes)

    Text("الفترة الحالية", style = MaterialTheme.typography.titleMedium)
    Text("السجلات: ${s.current.records}")
    Text("أيام العمل: ${s.current.days}")
    Text("الساعات: \u2066${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}\u2069")
    Text("أجر العمل: ${money(s.current.work)}")
    Text("الكريدي: ${money(s.current.advances)}")
    Text("المرحَّل: ${money(s.carry)}")
    Text("المستحق: ${money(s.due)}", style = MaterialTheme.typography.titleMedium)
    Text("العناصر: ${s.items}")
    HorizontalDivider()
    Text("الأرشيف", style = MaterialTheme.typography.titleMedium)
    Text("الدفعات: ${s.payments.size}")
    Text("سجلات الأرشيف: ${s.archivedRecords}")
    Text("عناصر الأرشيف: ${s.archivedItems}")
    Text("سلة المحذوفات: ${s.trash}")
    if (s.oddRates > 0) Text("تنبيه: ${s.oddRates} سجل بسعر ساعة غير صحيح.", color = MaterialTheme.colorScheme.error)
    s.payments.forEachIndexed { index, p ->
        HorizontalDivider()
        Text("الدفعة ${index + 1} · \u2066${p.date}\u2069")
        Text("المستحق ${money(p.due)} · المستلم ${money(p.received)}")
    }
}
