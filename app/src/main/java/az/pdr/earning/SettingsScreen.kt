package az.pdr.earning

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    data: Snapshot?,
    onDataChanged: () -> Unit,
    onTags: () -> Unit,
    onTrash: () -> Unit,
    onBackup: () -> Unit,
    onSecurity: () -> Unit,
    onImport: () -> Unit,
    onDiagnostics: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentCurrency = data?.currency ?: "DH"
    val currentRate = data?.defaultRate ?: 10
    val trashCount = (data?.records?.count { it.deletedAt > 0 } ?: 0) + (data?.jobs?.count { it.deletedAt > 0 } ?: 0)

    var showCurrencyDialog by remember { mutableStateOf(false) }
    var currencyDraft by remember(currentCurrency) { mutableStateOf(currentCurrency) }
    var showRateDialog by remember { mutableStateOf(false) }
    var rateDraft by remember(currentRate) { mutableStateOf(currentRate.toString()) }
    var errorMsg by remember { mutableStateOf("") }

    fun saveCurrency(value: String) {
        val clean = value.trim().take(8)
        if (clean.isEmpty()) return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    Store.updateHeader(context) { put("currency", clean) }
                }
            }.onSuccess {
                errorMsg = ""
                onDataChanged()
            }.onFailure {
                errorMsg = "تعذر حفظ العملة: ${it.message}"
            }
        }
    }

    fun saveRate(value: Int) {
        val safe = value.coerceIn(1, 10000)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    Store.updateHeader(context) { put("rate", safe) }
                }
            }.onSuccess {
                errorMsg = ""
                onDataChanged()
            }.onFailure {
                errorMsg = "تعذر حفظ سعر الساعة: ${it.message}"
            }
        }
    }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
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
                    .testTag("settings_back_button")
            ) {
                Glyph(IconPaths.Back, color = p.ink)
            }
            Text("الإعدادات", style = AppType.Title, color = p.ink)
        }

        if (errorMsg.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(14.dp), color = p.warn, contentColor = p.warnInk) {
                Text(errorMsg, Modifier.fillMaxWidth().padding(12.dp), style = AppType.Label)
            }
        }

        SettingsCard("الحساب") {
            Text("العملة", style = AppType.Label, color = p.sub)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("DH", "MAD", "EUR", "USD").forEach { code ->
                    val selected = currentCurrency == code
                    Surface(
                        onClick = { saveCurrency(code) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("currency_chip_$code"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.ink else p.chip,
                        contentColor = if (selected) p.bg else p.ink
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(ltr(code), style = AppType.Numeral)
                        }
                    }
                }
            }
            TextButton(
                onClick = { currencyDraft = currentCurrency; showCurrencyDialog = true },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("عملة أخرى (الحالية: ${ltr(currentCurrency)})", style = AppType.Label, color = p.ink)
            }

            HorizontalDivider(color = p.line)

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("سعر الساعة الافتراضي", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                    Text("عدد صحيح بالعملة الحالية للسجلات الجديدة", style = AppType.Label, color = p.sub)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Tap(
                        onClick = { if (currentRate > 1) saveRate(currentRate - 1) },
                        color = p.chip,
                        modifier = Modifier
                            .semantics { contentDescription = "إنقاص سعر الساعة" }
                            .testTag("rate_minus_button")
                    ) {
                        Text("−", style = AppType.Section)
                    }
                    Surface(
                        onClick = { rateDraft = currentRate.toString(); showRateDialog = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 64.dp)
                            .testTag("rate_value_button"),
                        shape = RoundedCornerShape(12.dp),
                        color = p.tint,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text(ltr("$currentRate"), style = AppType.Section.tabular(), color = p.ink)
                        }
                    }
                    Tap(
                        onClick = { saveRate(currentRate + 1) },
                        color = p.chip,
                        modifier = Modifier
                            .semantics { contentDescription = "زيادة سعر الساعة" }
                            .testTag("rate_plus_button")
                    ) {
                        Text("+", style = AppType.Section)
                    }
                }
            }
        }

        SettingsCard("المظهر والتنبيه") {
            Text("وضع العرض", style = AppType.Label, color = p.sub)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    val selected = appPrefs.themeMode == mode
                    Surface(
                        onClick = { appPrefs.updateTheme(mode) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("theme_${mode.key}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.ink else p.chip,
                        contentColor = if (selected) p.bg else p.ink
                    ) {
                        Box(Modifier.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                            Text(mode.label, style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }

            HorizontalDivider(color = p.line)

            Text("تنبيه نسيان تسجيل الخروج (ساعات)", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(12, 16, 20, 24).forEach { hrs ->
                    val selected = appPrefs.alertHours == hrs
                    Surface(
                        onClick = { appPrefs.updateAlertHours(hrs) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("alert_hours_$hrs"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.ink else p.chip,
                        contentColor = if (selected) p.bg else p.ink
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(ltr("$hrs"), style = AppType.Numeral)
                        }
                    }
                }
            }
        }

        SettingsCard("البيانات والأدوات") {
            val backupOverdue = appPrefs.isManualBackupOverdue(data)
            val hasBackupError = appPrefs.lastBackupError.isNotBlank()
            SettingsRow(
                icon = IconPaths.Save,
                title = "النسخ الاحتياطي",
                subtitle = when {
                    hasBackupError -> "فشلت آخر نسخة: ${appPrefs.lastBackupError}"
                    backupOverdue && appPrefs.lastManualBackupMs == 0L -> "مرّ أكثر من 7 أيام على بياناتك دون نسخة يدوية"
                    backupOverdue -> "مرّ أكثر من 7 أيام على آخر نسخة يدوية"
                    appPrefs.backupTreeName.isNotBlank() -> "مجلد خارجي: ${appPrefs.backupTreeName}"
                    else -> "نسخ تلقائي ويومي ويدوي عادي أو مشفر"
                },
                badge = if (backupOverdue || hasBackupError) "!" else null,
                tag = "open_backup_button",
                onClick = onBackup
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Shield,
                title = "الأمان والخصوصية",
                subtitle = "رمز PIN وبصمة الجهاز وإخفاء شاشة التطبيقات الأخيرة",
                badge = null,
                tag = "open_security_button",
                onClick = onSecurity
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Edit,
                title = "الأجهزة والمشاكل",
                subtitle = "إعادة تسمية الوسوم أو دمجها وإدارة الاقتراحات",
                badge = null,
                tag = "open_tags_button",
                onClick = onTags
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Trash,
                title = "سلة المحذوفات",
                subtitle = when {
                    trashCount > 0 && appPrefs.trashAutoClean -> "$trashCount في السلة · تفريغ تلقائي بعد 30 يوماً"
                    trashCount > 0 -> "$trashCount عنصر أو سجل في السلة"
                    appPrefs.trashAutoClean -> "فارغة · تفريغ تلقائي بعد 30 يوماً"
                    else -> "السلة فارغة · التفريغ التلقائي متوقف"
                },
                badge = if (trashCount > 0) trashCount.toString() else null,
                tag = "open_trash_button",
                onClick = onTrash
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.FileDoc,
                title = "تصدير كل البيانات (CSV)",
                subtitle = "السجلات والدفعات والعناصر في ملف واحد متوافق مع Excel",
                badge = null,
                tag = "export_csv_button",
                onClick = {
                    val snapshot = data
                    if (!ShareFormatter.hasCsvContent(snapshot) || snapshot == null) {
                        Toast.makeText(context, "لا توجد بيانات للتصدير", Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val csv = ShareFormatter.buildCsv(snapshot)
                                    PdfExporter.writeCsvFile(context, csv, "earnings-${LocalDate.now()}.csv")
                                }
                            }.onSuccess { file ->
                                runCatching {
                                    PdfExporter.shareFile(context, file, "text/csv", "تصدير CSV")
                                }.onFailure {
                                    Toast.makeText(context, "تعذر فتح مشاركة الملف", Toast.LENGTH_SHORT).show()
                                }
                            }.onFailure {
                                Toast.makeText(context, "تعذر التصدير: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Upload,
                title = "استيراد نسخة قديمة",
                subtitle = "يدعم النسخة العادية والمشفرة مع مطابقة الأرقام",
                badge = null,
                tag = "open_import_button",
                onClick = onImport
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Wifi,
                title = "تشخيص الواي فاي والإشعارات",
                subtitle = "إدارة شبكات العمل وأذونات البطارية والإشعارات",
                badge = null,
                tag = "open_diagnostics_button",
                onClick = onDiagnostics
            )
        }

        Text(
            "earning · ${ltr("v${BuildConfig.VERSION_NAME}")}",
            style = AppType.Label.tabular(),
            color = p.sub,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp)
        )
    }

    if (showCurrencyDialog) {
        AlertDialog(
            onDismissRequest = { showCurrencyDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("تعديل العملة", style = AppType.Section) },
            text = {
                OutlinedTextField(
                    value = currencyDraft,
                    onValueChange = { currencyDraft = it.take(8) },
                    singleLine = true,
                    label = { Text("رمز العملة") },
                    modifier = Modifier.fillMaxWidth().testTag("currency_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { saveCurrency(currencyDraft); showCurrencyDialog = false },
                    enabled = currencyDraft.isNotBlank()
                ) { Text("حفظ", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showCurrencyDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (showRateDialog) {
        val parsed = rateDraft.toIntOrNull()
        AlertDialog(
            onDismissRequest = { showRateDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("سعر الساعة الافتراضي", style = AppType.Section) },
            text = {
                OutlinedTextField(
                    value = rateDraft,
                    onValueChange = { rateDraft = it.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("المبلغ ($currentCurrency)") },
                    supportingText = if (parsed == null || parsed <= 0) {
                        { Text("أدخل رقماً صحيحاً أكبر من صفر", color = p.red) }
                    } else null,
                    modifier = Modifier.fillMaxWidth().testTag("rate_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { parsed?.let(::saveRate); showRateDialog = false },
                    enabled = parsed != null && parsed > 0
                ) { Text("حفظ", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showRateDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub, modifier = Modifier.padding(horizontal = 4.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            contentColor = p.ink,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
private fun SettingsRow(
    icon: String,
    title: String,
    subtitle: String,
    badge: String?,
    tag: String,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(p.chip, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Glyph(icon, size = 20.dp, color = p.ink)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text(subtitle, style = AppType.Label, color = p.sub)
        }
        if (badge != null) {
            Surface(shape = RoundedCornerShape(10.dp), color = p.warn, contentColor = p.warnInk) {
                Text(ltr(badge), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = AppType.Numeral.copy(fontSize = AppType.Label.fontSize))
            }
        }
        Glyph(IconPaths.ChevronStart, size = 18.dp, color = p.sub)
    }
}
