package az.pdr.earning

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun WorkSettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    data: Snapshot?,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberLightHaptic()
    val currentCurrency = data?.currency ?: "DH"
    val currentRate = data?.defaultRate ?: 10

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
                    EarningRepository.get(context).updateSettings { it.copy(currency = clean) }
                }
            }.onSuccess {
                haptic()
                errorMsg = ""
                onDataChanged()
            }.onFailure {
                ErrorLog.record(context, "CurrencySave", it)
                errorMsg = "تعذر حفظ العملة: ${it.message}"
            }
        }
    }

    fun saveRate(value: Int) {
        val safe = value.coerceIn(1, 10000)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    EarningRepository.get(context).updateSettings { it.copy(defaultRate = safe) }
                }
            }.onSuccess {
                haptic()
                errorMsg = ""
                onDataChanged()
            }.onFailure {
                ErrorLog.record(context, "RateSave", it)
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
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "العمل", backTag = "work_settings_back", onBack = onBack)

        if (errorMsg.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(14.dp), color = p.warn, contentColor = p.warnInk) {
                Text(errorMsg, Modifier.fillMaxWidth().padding(12.dp), style = AppType.Label)
            }
        }

        SettingsCard("الأجر والعملة") {
            Text("العملة", style = AppType.Label, color = p.sub)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("DH", "MAD", "EUR", "USD").forEach { code ->
                    val selected = currentCurrency == code
                    Surface(
                        onClick = { saveCurrency(code) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("currency_chip_$code"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.accent else p.chip,
                        contentColor = if (selected) p.onAccent else p.ink
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(ltr(code), style = AppType.Numeral, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            TextButton(
                onClick = { currencyDraft = currentCurrency; showCurrencyDialog = true },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("عملة أخرى (الحالية: ${ltr(currentCurrency)})", style = AppType.Label, color = p.accentText)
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

        SettingsCard("تنبيه الوردية") {
            Text("تنبيه نسيان تسجيل الخروج (ساعات)", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(12, 16, 20, 24).forEach { hrs ->
                    val selected = appPrefs.alertHours == hrs
                    Surface(
                        onClick = {
                            haptic()
                            appPrefs.updateAlertHours(hrs)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("alert_hours_$hrs"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.accent else p.chip,
                        contentColor = if (selected) p.onAccent else p.ink
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(ltr("$hrs"), style = AppType.Numeral, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        EmployerWhatsAppCard(appPrefs = appPrefs)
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
fun FeaturesSettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "الميزات", backTag = "features_settings_back", onBack = onBack)

        Surface(shape = RoundedCornerShape(14.dp), color = p.accentSoft, contentColor = p.accentText) {
            Text(
                "إيقاف أي ميزة يخفيها من الواجهة فقط ولا يحذف أي بيانات مسجلة سابقاً.",
                Modifier.fillMaxWidth().padding(12.dp),
                style = AppType.Label.copy(fontWeight = FontWeight.Medium)
            )
        }

        SettingsCard("إظهار وإخفاء الميزات") {
            SettingsToggleRow(
                title = "العناصر",
                subtitle = "أجهزة ومشاكل وثمن كل عمل منفَّذ",
                checked = appPrefs.featureItems,
                tag = "toggle_feature_items",
                onCheckedChange = appPrefs::updateFeatureItems
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "عن بعد",
                subtitle = "خيار تسجيل العمل عن بعد وفلتره",
                checked = appPrefs.featureRemote,
                tag = "toggle_feature_remote",
                onCheckedChange = appPrefs::updateFeatureRemote
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "الكريدي",
                subtitle = "خيار إضافة الكريدي وفلتره في السجلات",
                checked = appPrefs.featureCredit,
                tag = "toggle_feature_credit",
                onCheckedChange = appPrefs::updateFeatureCredit
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "الاستراحة",
                subtitle = "زر الاستراحة أثناء الوردية وحقلها في السجل",
                checked = appPrefs.featureBreak,
                tag = "toggle_feature_break",
                onCheckedChange = appPrefs::updateFeatureBreak
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "البحث والفلتر",
                subtitle = "البحث المحلي وأزرار التصفية داخل الشاشات",
                checked = appPrefs.featureSearch,
                tag = "toggle_feature_search",
                onCheckedChange = appPrefs::updateFeatureSearch
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "السحب بين التبويبات",
                subtitle = "السحب يميناً ويساراً للتنقل بين اليوم والتقويم والملخص والأرشيف",
                checked = appPrefs.featureSwipeTabs,
                tag = "toggle_feature_swipe_tabs",
                onCheckedChange = appPrefs::updateFeatureSwipeTabs
            )
        }
    }
}

@Composable
fun ItemsSettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    onTags: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val haptic = rememberLightHaptic()
    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "العناصر", backTag = "items_settings_back", onBack = onBack)

        SettingsCard("خيارات الإدخال والاقتراحات") {
            SettingsToggleRow(
                title = "البحث في العناصر",
                subtitle = "إظهار العناصر ضمن البحث المحلي والشامل",
                checked = appPrefs.itemsSearchEnabled,
                tag = "toggle_items_search",
                onCheckedChange = appPrefs::updateItemsSearchEnabled
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "اقتراحات الجهاز والمشكلة",
                subtitle = "عرض أشهر الوسوم تلقائياً أثناء الكتابة",
                checked = appPrefs.itemsSuggestionsEnabled,
                tag = "toggle_items_suggestions",
                onCheckedChange = appPrefs::updateItemsSuggestionsEnabled
            )
            if (appPrefs.itemsSuggestionsEnabled) {
                var sliderVal by remember(appPrefs.itemsSuggestionsLimit) {
                    mutableFloatStateOf(appPrefs.itemsSuggestionsLimit.toFloat())
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("عدد الاقتراحات الظاهرة", style = AppType.Label, color = p.sub)
                        Text(ltr("${Math.round(sliderVal)}"), style = AppType.Numeral, color = p.accentText)
                    }
                    Slider(
                        value = sliderVal,
                        onValueChange = { sliderVal = it },
                        onValueChangeFinished = { appPrefs.updateItemsSuggestionsLimit(Math.round(sliderVal)) },
                        valueRange = SuggestionLimitUtils.MIN.toFloat()..SuggestionLimitUtils.MAX.toFloat(),
                        steps = SuggestionLimitUtils.MAX - SuggestionLimitUtils.MIN - 1,
                        colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent),
                        modifier = Modifier.testTag("items_suggestions_limit_slider")
                    )
                }
            }
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "تلميح «آخر مرة»",
                subtitle = "عرض آخر ثمن مسجل لنفس الجهاز والمشكلة",
                checked = appPrefs.itemsLastPriceHint,
                tag = "toggle_items_last_price",
                onCheckedChange = appPrefs::updateItemsLastPriceHint
            )
        }

        SettingsCard("إدارة الوسوم") {
            SettingsRow(
                icon = IconPaths.Edit,
                title = "الأجهزة والمشاكل",
                subtitle = "إعادة تسمية الوسوم أو دمجها أو إخفاؤها",
                badge = null,
                tag = "open_tags_button",
                onClick = {
                    haptic()
                    onTags()
                }
            )
        }
    }
}

@Composable
fun DataSettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    data: Snapshot?,
    onBackup: () -> Unit,
    onDropbox: () -> Unit,
    onTrash: () -> Unit,
    onImport: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dbxState by DropboxSyncManager.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { DropboxSyncManager.refreshState(context) }
    val trashCount = (data?.records?.count { it.deletedAt > 0 } ?: 0) + (data?.jobs?.count { it.deletedAt > 0 } ?: 0)
    val backupOverdue = appPrefs.isManualBackupOverdue(data)
    val hasBackupError = appPrefs.lastBackupError.isNotBlank()
    val dbxAlert = dbxState.status == DropboxSyncStatus.CONFLICT ||
        dbxState.status == DropboxSyncStatus.REMOTE_UPDATE ||
        dbxState.status == DropboxSyncStatus.PASSWORD_MISMATCH ||
        dbxState.status == DropboxSyncStatus.ERROR

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "البيانات", backTag = "data_settings_back", onBack = onBack)

        SettingsCard("النسخ والاستعادة") {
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
                title = "مزامنة Dropbox",
                subtitle = when {
                    dbxState.lastError.isNotBlank() -> dbxState.lastError
                    dbxState.isConnected && dbxState.lastUploadAtMs > 0L ->
                        "${dbxState.status.label} · آخر رفع ${DropboxLogic.formatRelativeTime(dbxState.lastUploadAtMs)}"
                    dbxState.isConnected -> dbxState.status.label
                    else -> "مزامنة مشفرة بين هواتفك عبر حساب Dropbox"
                },
                badge = if (dbxAlert) "!" else null,
                tag = "open_dropbox_button",
                onClick = onDropbox
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Upload,
                title = "استيراد نسخة قديمة",
                subtitle = "يدعم النسخة العادية والمشفرة مع استيراد إعدادات المظهر تلقائياً",
                badge = null,
                tag = "open_import_button",
                onClick = onImport
            )
        }

        SettingsCard("التصدير والسلة") {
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
                                    ErrorLog.record(context, "CsvShare", it)
                                    Toast.makeText(context, "تعذر فتح مشاركة الملف", Toast.LENGTH_SHORT).show()
                                }
                            }.onFailure {
                                ErrorLog.record(context, "CsvExport", it)
                                Toast.makeText(context, "تعذر التصدير: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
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
        }
    }
}

@Composable
fun AboutSettingsScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var lastError by remember { mutableStateOf(ErrorLog.read(context)) }
    val haptic = rememberLightHaptic()

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "حول", backTag = "about_settings_back", onBack = onBack)

        SettingsCard("معلومات النسخة") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("اسم التطبيق", style = AppType.Body, color = p.sub)
                Text(ltr("earning"), style = AppType.Numeral, color = p.ink)
            }
            HorizontalDivider(color = p.line)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("رقم النسخة", style = AppType.Body, color = p.sub)
                Text(ltr("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"), style = AppType.Numeral, color = p.ink)
            }
        }

        SettingsCard("سجل آخر خطأ") {
            if (lastError.isBlank()) {
                Text("لا توجد أخطاء مسجّلة.", style = AppType.Body, color = p.sub)
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.tint,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Text(
                        lastError,
                        Modifier.fillMaxWidth().padding(12.dp),
                        style = AppType.Label.copy(textDirection = TextDirection.Ltr),
                        color = p.ink
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(
                        onClick = {
                            haptic()
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("earning_last_error", lastError))
                            Toast.makeText(context, "نُسخ آخر خطأ", Toast.LENGTH_SHORT).show()
                        },
                        color = p.accent,
                        ink = p.onAccent,
                        modifier = Modifier.weight(1f).testTag("copy_last_error_button")
                    ) {
                        Glyph(IconPaths.Copy, size = 16.dp, color = p.onAccent)
                        Text("نسخ آخر خطأ", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = {
                            haptic()
                            ErrorLog.clear(context)
                            lastError = ""
                        },
                        color = p.chip,
                        modifier = Modifier.testTag("clear_last_error_button")
                    ) {
                        Text("مسح", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
}

@Composable
private fun EmployerWhatsAppCard(appPrefs: AppPrefs) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val haptic = rememberLightHaptic()
    var draft by remember(appPrefs.employerPhone) { mutableStateOf(appPrefs.employerPhone) }
    var errorMsg by remember { mutableStateOf("") }
    val showCountryHint = draft.isNotBlank() && ShareFormatter.needsCountryCodeHint(draft)

    SettingsCard("واتساب صاحب العمل") {
        Text(
            "احفظ رقم صاحب العمل لإرسال الكشف مباشرة من ورقة المشاركة بضغطة واحدة. يُحفظ الرقم على هذا الهاتف فقط.",
            style = AppType.Label,
            color = p.sub
        )
        OutlinedTextField(
            value = draft,
            onValueChange = {
                draft = it.take(24)
                errorMsg = ""
            },
            singleLine = true,
            label = { Text("رقم واتساب (مع رمز الدولة)") },
            placeholder = { Text(ltr("+212600000000")) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            textStyle = AppType.Body.copy(textDirection = TextDirection.Ltr),
            isError = errorMsg.isNotEmpty(),
            supportingText = when {
                errorMsg.isNotEmpty() -> { { Text(errorMsg, color = p.red) } }
                showCountryHint -> { { Text("يُفضَّل إضافة رمز الدولة (مثل +212) ليعمل رابط واتساب مباشرة.", color = p.sub) } }
                else -> null
            },
            modifier = Modifier.fillMaxWidth().testTag("employer_phone_input")
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tap(
                onClick = {
                    haptic()
                    if (draft.trim().isNotEmpty() && !ShareFormatter.isValidWhatsAppPhone(draft)) {
                        errorMsg = "أدخل رقماً صحيحاً (7 إلى 15 رقماً)"
                    } else if (appPrefs.updateEmployerPhone(draft)) {
                        errorMsg = ""
                        draft = appPrefs.employerPhone
                        Toast.makeText(
                            context,
                            if (appPrefs.employerPhone.isEmpty()) "تم مسح الرقم" else "حُفظ رقم صاحب العمل",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        errorMsg = "تعذر حفظ الرقم، تحقق من الصيغة"
                    }
                },
                color = p.accent,
                ink = p.onAccent,
                modifier = Modifier.weight(1f).testTag("employer_phone_save_button")
            ) {
                Text("حفظ الرقم", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
            }
            if (appPrefs.employerPhone.isNotBlank()) {
                Tap(
                    onClick = {
                        haptic()
                        appPrefs.updateEmployerPhone("")
                        draft = ""
                        errorMsg = ""
                        Toast.makeText(context, "تم مسح الرقم", Toast.LENGTH_SHORT).show()
                    },
                    color = p.chip,
                    modifier = Modifier.testTag("employer_phone_clear_button")
                ) {
                    Text("مسح", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

@Composable
internal fun EmployerPhoneQuickDialog(
    initialPhone: String,
    onSave: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    val p = LocalPalette.current
    var draft by remember(initialPhone) { mutableStateOf(initialPhone) }
    var errorMsg by remember { mutableStateOf("") }
    val showCountryHint = draft.isNotBlank() && ShareFormatter.needsCountryCodeHint(draft)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        titleContentColor = p.ink,
        textContentColor = p.ink,
        title = { Text("رقم واتساب صاحب العمل", style = AppType.Section) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "أدخل الرقم مع رمز الدولة (مثل +212) لفتح المحادثة مباشرة عند مشاركة الكشف.",
                    style = AppType.Label,
                    color = p.sub
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it.take(24)
                        errorMsg = ""
                    },
                    singleLine = true,
                    label = { Text("رقم واتساب") },
                    placeholder = { Text(ltr("+212600000000")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    textStyle = AppType.Body.copy(textDirection = TextDirection.Ltr),
                    isError = errorMsg.isNotEmpty(),
                    supportingText = when {
                        errorMsg.isNotEmpty() -> { { Text(errorMsg, color = p.red) } }
                        showCountryHint -> { { Text("يُفضَّل إضافة رمز الدولة (مثل +212).", color = p.sub) } }
                        else -> null
                    },
                    modifier = Modifier.fillMaxWidth().testTag("quick_employer_phone_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (draft.trim().isEmpty()) {
                        errorMsg = "أدخل رقم واتساب صالحاً"
                    } else if (!onSave(draft)) {
                        errorMsg = "أدخل رقماً صحيحاً (7 إلى 15 رقماً)"
                    }
                },
                modifier = Modifier.testTag("quick_employer_phone_save")
            ) { Text("حفظ", color = p.accentText, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء", color = p.sub) }
        }
    )
}

