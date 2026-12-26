package az.pdr.earning

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ImportScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs? = null,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<Pair<String, Snapshot>?>(null) }
    var saved by remember { mutableStateOf<Summary?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var messageIsError by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { Store.load(context)?.let(Backup::summarize) } }
            .onSuccess { saved = it }
            .onFailure {
                message = "تعذرت قراءة البيانات المحفوظة: ${it.message}"
                messageIsError = true
            }
    }

    fun load(text: String, key: String?) {
        scope.launch {
            busy = true
            message = "جارٍ القراءة…"
            messageIsError = false
            val result = withContext(Dispatchers.Default) {
                runCatching { Backup.parse(if (key == null) text else Backup.decrypt(text, key)) }
            }
            busy = false
            if (result.isSuccess) {
                file = text to result.getOrThrow()
                locked = null
                password = ""
                passwordError = ""
                message = ""
                messageIsError = false
            } else {
                file = null
                if (key != null) {
                    passwordError = "كلمة السر غير صحيحة. حاول مرة أخرى."
                    message = ""
                } else {
                    message = "هذا ليس ملف نسخة من تطبيق العمل. اختر ملف earnings-backup."
                    messageIsError = true
                }
            }
        }
    }

    fun save(text: String, snapshot: Snapshot) {
        scope.launch {
            busy = true
            message = "جارٍ الحفظ…"
            messageIsError = false
            val importedPatch = snapshot.settings
            var legacyFields: List<String> = emptyList()
            withContext(Dispatchers.IO) {
                runCatching {
                    val repo = EarningRepository.get(context)
                    val existing = repo.loadSnapshot()
                    if (BackupSafety.hasMeaningfulData(existing)) {
                        BackupManager.saveLocalBackup(context, existing!!, BackupKind.SAFETY)
                    }
                    val patch = LegacyAppearanceImport.parseFromBackupJson(snapshot.header)
                    legacyFields = patch.appliedFields
                    val finalSettings = when {
                        patch.hasAnySetting -> patch.applyTo(importedPatch ?: repo.readSettings())
                        importedPatch != null -> importedPatch
                        else -> repo.readSettings()
                    }
                    val adjustedSnapshot = snapshot.copy(
                        header = finalSettings.applyToHeader(snapshot.header),
                        settings = finalSettings
                    )
                    repo.replaceAll(adjustedSnapshot, text)
                    repo.updateSettings { finalSettings }
                    finalSettings to Backup.summarize(repo.loadSnapshot()!!)
                }
                }.onSuccess { (finalSettings, summary) ->
                saved = summary
                file = null
                appPrefs?.applyFromSettings(finalSettings)
                val wgRestored = WidgetConfig.parseFromBackupJson(snapshot.header, WidgetPrefs(context).loadConfig())
                if (wgRestored != null) {
                    WidgetPrefs(context).saveConfig(wgRestored)
                }
                WidgetUpdater.syncFromRoom(context)
                onDataChanged()
                val matches = summary == Backup.summarize(snapshot)
                val appearanceNote = if (legacyFields.isNotEmpty()) {
                    " واستُوردت إعدادات المظهر تلقائياً (${legacyFields.joinToString("، ")})."
                } else ""
                val widgetNote = if (wgRestored != null) " وإعدادات الودجت." else ""
                message = if (matches) "حُفظت البيانات (مع نسخة أمان قبل الاستبدال)، والمحفوظ يطابق الملف.$appearanceNote$widgetNote"
                else "تنبيه: المحفوظ لا يطابق الملف. راجع الأرقام."
                messageIsError = !matches
            }.onFailure {
                ErrorLog.record(context, "ImportSave", it)
                message = "تعذر الحفظ: ${it.message}"
                messageIsError = true
            }
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        file = null
        message = ""
        passwordError = ""
        busy = true
        scope.launch {
            val readRes = withContext(Dispatchers.IO) {
                runCatching {
                    val maxBytes = 25L * 1024L * 1024L
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("تعذر فتح الملف")
                    stream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw IllegalArgumentException("حجم الملف كبير جداً (الحد الأقصى 25 ميجابايت)")
                            out.write(buf, 0, n)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                }
            }
            busy = false
            readRes.onSuccess { text ->
                if (Backup.isEncrypted(text)) locked = text else load(text, null)
            }.onFailure { err ->
                message = err.message?.takeIf { it.contains("25 ميجابايت") }
                    ?: "تعذرت قراءة الملف. اختر ملف earnings-backup."
                messageIsError = true
            }
        }
    }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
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
                    .testTag("import_back_button")
            ) {
                Glyph(IconPaths.Back, color = p.ink)
            }
            Text("مطابقة الاستيراد", style = AppType.Title, color = p.ink)
        }

        Text(
            "اختر ملف النسخة وطابق أرقامه قبل الحفظ. لن يُستبدل المحفوظ إلا بعد التأكيد.",
            style = AppType.Body,
            color = p.sub
        )

        Tap(
            onClick = { picker.launch(arrayOf("*/*")) },
            color = p.card,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("pick_backup_button")
        ) {
            Glyph(IconPaths.Upload, size = 18.dp, color = p.ink)
            Text("اختيار ملف النسخة", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
        }

        if (message.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (messageIsError) p.warn else p.card,
                contentColor = if (messageIsError) p.warnInk else p.money,
                border = BorderStroke(1.dp, if (messageIsError) p.warnInk.copy(alpha = 0.25f) else p.line)
            ) {
                Text(message, Modifier.fillMaxWidth().padding(12.dp), style = AppType.Body.copy(fontWeight = FontWeight.Medium))
            }
        }

        val chosen = file
        if (chosen != null) {
            val (text, snapshot) = chosen
            val incomingSummary = Backup.summarize(snapshot)
            Text("من الملف (لم يُحفظ بعد)", style = AppType.Section, color = p.ink)
            if (snapshot.oddRates > 0) {
                Surface(shape = RoundedCornerShape(12.dp), color = p.warn, contentColor = p.warnInk) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Glyph(IconPaths.Warning, size = 18.dp, color = p.warnInk)
                        Text(
                            "الحفظ معطّل لأن ${snapshot.oddRates} سجل يحتوي سعر ساعة غير صحيح (كسري أو صفر).",
                            style = AppType.Label
                        )
                    }
                }
            }
            Tap(
                onClick = { confirm = true },
                color = p.green,
                ink = p.onGreen,
                enabled = snapshot.oddRates == 0 && !busy,
                modifier = Modifier.fillMaxWidth().testTag("save_import_button")
            ) {
                Text("حفظ في التطبيق", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
            }
            ReportCard(incomingSummary)

            if (confirm) {
                val existingCount = saved?.current?.records?.plus(saved?.archivedRecords ?: 0) ?: 0
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = p.card,
                    titleContentColor = p.ink,
                    textContentColor = p.ink,
                    title = { Text("استبدال البيانات المحفوظة؟", style = AppType.Section) },
                    text = {
                        Text(
                            if (existingCount > 0) {
                                "سيُستبدل $existingCount سجل محفوظ حالياً بـ ${snapshot.records.size} سجل من الملف المختار. ستُحفظ نسخة أمان تلقائياً قبل الاستبدال."
                            } else {
                                "سيُحفظ ${snapshot.records.size} سجل من الملف المختار داخل التطبيق."
                            },
                            style = AppType.Body
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { confirm = false; save(text, snapshot) },
                            modifier = Modifier.testTag("confirm_import_button")
                        ) { Text("استبدال وحفظ", color = p.money, fontWeight = FontWeight.Bold) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text("إلغاء", color = p.sub) }
                    }
                )
            }
        } else {
            saved?.let {
                Text("المحفوظ في التطبيق", style = AppType.Section, color = p.ink)
                ReportCard(it)
            }
        }
    }

    locked?.let { text ->
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    locked = null
                    password = ""
                    passwordError = ""
                }
            },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("الملف مشفر", style = AppType.Section) },
            text = {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; passwordError = "" },
                    label = { Text("كلمة السر") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = passwordError.isNotEmpty(),
                    supportingText = if (passwordError.isNotEmpty()) {
                        { Text(passwordError, color = p.red) }
                    } else null,
                    modifier = Modifier.fillMaxWidth().testTag("backup_password_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { load(text, password) },
                    enabled = password.isNotEmpty() && !busy,
                    modifier = Modifier.testTag("unlock_backup_button")
                ) { Text(if (busy) "جارٍ الفتح…" else "فتح", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(
                    onClick = { locked = null; password = ""; passwordError = "" },
                    enabled = !busy
                ) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@Composable
private fun ReportCard(s: Summary) {
    val p = LocalPalette.current
    val minutes = Math.round(s.current.minutes)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("الفترة الحالية", style = AppType.Section, color = p.ink)
            ReportRow("السجلات", "${s.current.records}")
            ReportRow("أيام العمل", "${s.current.days}")
            ReportRow("الساعات", ltr("${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"))
            ReportRow("أجر العمل", Money.format(s.current.work, s.currency), p.money)
            ReportRow("الكريدي", Money.format(s.current.advances, s.currency), p.red)
            ReportRow("المرحّل", Money.format(s.carry, s.currency))
            HorizontalDivider(color = p.line)
            ReportRow("المستحق", Money.format(s.due, s.currency), p.ink, bold = true)
            ReportRow("العناصر", "${s.items}")
            HorizontalDivider(color = p.line)
            Text("الأرشيف", style = AppType.Section, color = p.ink)
            ReportRow("الدفعات", "${s.payments.size}")
            ReportRow("سجلات الأرشيف", "${s.archivedRecords}")
            ReportRow("عناصر الأرشيف", "${s.archivedItems}")
            ReportRow("سلة المحذوفات", "${s.trash}")
            if (s.oddRates > 0) {
                Text("تنبيه: ${s.oddRates} سجل بسعر ساعة غير صحيح.", color = p.red, style = AppType.Label)
            }
            s.payments.forEachIndexed { index, payment ->
                HorizontalDivider(color = p.line)
                Text("الدفعة ${index + 1} · ${ltr(payment.date)}", style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold), color = p.ink)
                ReportRow("المستحق", Money.format(payment.due, s.currency))
                ReportRow("المستلم", Money.format(payment.received, s.currency))
            }
        }
    }
}

@Composable
private fun ReportRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color = LocalPalette.current.ink, bold: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = if (bold) AppType.Body.copy(fontWeight = FontWeight.Bold) else AppType.Body, color = if (bold) p.ink else p.sub)
        Text(value, style = if (bold) AppType.Section.tabular() else AppType.Numeral, color = valueColor)
    }
}
