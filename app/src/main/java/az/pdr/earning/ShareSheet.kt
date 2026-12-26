package az.pdr.earning

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    request: ShareRequest,
    appPrefs: AppPrefs,
    onClose: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var withDetail by remember(request) { mutableStateOf(appPrefs.shareDetail) }
    var hideCreditNet by remember(request) {
        mutableStateOf(request.scope.allowHideCreditNet && appPrefs.isHideCreditNet(request.scope.prefKey))
    }
    var includeJobs by remember(request) { mutableStateOf(request.hasJobs && appPrefs.shareIncludeJobs) }
    var includeJobPrices by remember(request) { mutableStateOf(appPrefs.shareIncludeJobPrices) }

    var previewOpen by remember(request) { mutableStateOf(false) }
    var previewText by remember(request) { mutableStateOf("") }
    var exportingPdf by remember(request) { mutableStateOf(false) }

    val options = ShareOptions(
        withDetail = withDetail,
        hideCreditNet = request.scope.allowHideCreditNet && hideCreditNet,
        includeJobs = request.hasJobs && includeJobs,
        includeJobPrices = request.hasJobs && includeJobs && includeJobPrices
    )

    // Keep preview live when toggles change while preview is open
    LaunchedEffect(previewOpen, withDetail, hideCreditNet, includeJobs, includeJobPrices) {
        if (previewOpen) {
            previewText = ShareFormatter.buildText(request, options)
        }
    }

    fun persistPrefs() {
        appPrefs.updateSharePrefs(
            detail = withDetail,
            includeJobs = if (request.hasJobs) includeJobs else appPrefs.shareIncludeJobs,
            includeJobPrices = if (request.hasJobs) includeJobPrices else appPrefs.shareIncludeJobPrices,
            hideCreditScopeKey = if (request.scope.allowHideCreditNet) request.scope.prefKey else null,
            hideCreditValue = hideCreditNet
        )
    }

    fun resolveFinalText(): String {
        persistPrefs()
        return if (previewOpen && previewText.isNotEmpty()) previewText
        else ShareFormatter.buildText(request, options)
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = p.card,
        contentColor = p.ink,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppLayout.SheetPadX, vertical = 6.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Glyph(IconPaths.Share, size = 20.dp, color = p.ink)
                Column(Modifier.weight(1f)) {
                    Text(request.scope.dialogTitle, style = AppType.Section, color = p.ink)
                    if (request.subtitle.isNotBlank()) {
                        Text(request.subtitle, style = AppType.Label, color = p.sub)
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .semantics { contentDescription = "إغلاق" }
                        .testTag("share_close_button")
                ) {
                    Glyph(IconPaths.Close, size = 18.dp, color = p.sub)
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.tint,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    ShareToggleRow(
                        label = "إظهار التفاصيل اليومية",
                        subtitle = "عرض كل يوم بسجلاته وملاحظاته",
                        checked = withDetail,
                        tag = "share_toggle_detail",
                        onToggle = { withDetail = it }
                    )
                    if (request.scope.allowHideCreditNet) {
                        HorizontalDivider(color = p.line)
                        ShareToggleRow(
                            label = "إخفاء الكريدي والصافي",
                            subtitle = "مناسب لإرسال ساعات العمل وأجورها فقط",
                            checked = hideCreditNet,
                            tag = "share_toggle_hide_credit",
                            onToggle = { hideCreditNet = it }
                        )
                    }
                    if (request.hasJobs) {
                        HorizontalDivider(color = p.line)
                        ShareToggleRow(
                            label = "تضمين العناصر",
                            subtitle = "إضافة الأجهزة والمشاكل المنفذة لكل يوم",
                            checked = includeJobs,
                            tag = "share_toggle_jobs",
                            onToggle = { includeJobs = it }
                        )
                        HorizontalDivider(color = p.line)
                        ShareToggleRow(
                            label = "إظهار أثمان العناصر",
                            subtitle = "عرض ثمن كل عنصر ومجموع العناصر",
                            checked = includeJobPrices,
                            enabled = includeJobs,
                            tag = "share_toggle_job_prices",
                            onToggle = { includeJobPrices = it }
                        )
                    }
                }
            }

            // Collapsible editable WhatsApp text preview
            Tap(
                onClick = {
                    val next = !previewOpen
                    if (next) previewText = ShareFormatter.buildText(request, options)
                    previewOpen = next
                },
                color = p.card,
                ink = p.ink,
                modifier = Modifier.fillMaxWidth().testTag("share_preview_toggle")
            ) {
                Glyph(IconPaths.Edit, size = 16.dp, color = p.ink)
                Text(
                    if (previewOpen) "إخفاء المعاينة" else "معاينة وتعديل النص",
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                )
            }

            AnimatedVisibility(visible = previewOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = previewText,
                        onValueChange = { previewText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 260.dp)
                            .testTag("share_preview_input"),
                        textStyle = AppType.Label.copy(textDirection = TextDirection.Rtl),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.ink,
                            unfocusedBorderColor = p.edge,
                            focusedContainerColor = p.bg,
                            unfocusedContainerColor = p.bg
                        )
                    )
                    Text(
                        "أي تعديل هنا يُطبّق على مشاركة النص ونسخه. تغيير الخيارات أعلاه يحدّث المعاينة تلقائياً.",
                        style = AppType.Label,
                        color = p.sub
                    )
                }
            }

            // Direct WhatsApp employer send
            val savedPhone = appPrefs.employerPhone
            var showPhoneDialog by remember { mutableStateOf(false) }

            Tap(
                onClick = {
                    if (savedPhone.isBlank()) {
                        showPhoneDialog = true
                    } else {
                        val text = resolveFinalText()
                        val res = PdfExporter.shareToWhatsAppDirect(context, savedPhone, text)
                        res.onSuccess { onClose() }
                            .onFailure { err ->
                                Toast.makeText(context, err.message ?: "تعذر فتح واتساب", Toast.LENGTH_LONG).show()
                            }
                    }
                },
                color = if (savedPhone.isNotBlank()) p.accent else p.tint,
                ink = if (savedPhone.isNotBlank()) p.onAccent else p.ink,
                enabled = !exportingPdf,
                modifier = Modifier.fillMaxWidth().testTag("share_whatsapp_direct_button")
            ) {
                Glyph(
                    IconPaths.Share,
                    size = 17.dp,
                    color = if (savedPhone.isNotBlank()) p.onAccent else p.ink
                )
                Text(
                    if (savedPhone.isNotBlank()) {
                        "إرسال لصاحب العمل (${ltr(savedPhone)})"
                    } else {
                        "حفظ رقم واتساب صاحب العمل للإرسال المباشر"
                    },
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Tap(
                    onClick = {
                        val text = resolveFinalText()
                        onClose()
                        runCatching { PdfExporter.shareText(context, text, request.scope.dialogTitle) }
                            .onFailure { Toast.makeText(context, "تعذر فتح المشاركة", Toast.LENGTH_SHORT).show() }
                    },
                    color = p.green,
                    ink = p.onGreen,
                    enabled = !exportingPdf,
                    modifier = Modifier.weight(1f).testTag("share_text_button")
                ) {
                    Glyph(IconPaths.Share, size = 17.dp, color = p.onGreen)
                    Text("مشاركة النص", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
                Tap(
                    onClick = {
                        val text = resolveFinalText()
                        onClose()
                        runCatching {
                            PdfExporter.copyText(context, text)
                            Toast.makeText(context, "تم نسخ النص", Toast.LENGTH_SHORT).show()
                        }.onFailure { Toast.makeText(context, "تعذر النسخ", Toast.LENGTH_SHORT).show() }
                    },
                    color = p.card,
                    ink = p.ink,
                    enabled = !exportingPdf,
                    modifier = Modifier.weight(1f).testTag("share_copy_button")
                ) {
                    Glyph(IconPaths.Copy, size = 17.dp, color = p.ink)
                    Text("نسخ النص", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
            }

            Tap(
                onClick = {
                    persistPrefs()
                    exportingPdf = true
                    val pdfData = ShareFormatter.buildPdfData(request, options)
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                PdfExporter.generatePdf(context, pdfData, p)
                            }
                        }.onSuccess { file ->
                            exportingPdf = false
                            onClose()
                            runCatching {
                                PdfExporter.shareFile(context, file, "application/pdf", "مشاركة PDF")
                            }.onFailure {
                                Toast.makeText(context, "تعذر فتح مشاركة PDF", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure { err ->
                            exportingPdf = false
                            Toast.makeText(context, "تعذر إنشاء PDF: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                color = p.chip,
                ink = p.ink,
                enabled = !exportingPdf,
                modifier = Modifier.fillMaxWidth().testTag("share_pdf_button")
            ) {
                if (exportingPdf) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = p.ink)
                    Text("جارٍ إنشاء PDF…", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                } else {
                    Glyph(IconPaths.FileDoc, size = 17.dp, color = p.ink)
                    Text("تصدير PDF", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
            }

            if (showPhoneDialog) {
                EmployerPhoneQuickDialog(
                    initialPhone = savedPhone,
                    onSave = { phone ->
                        val ok = appPrefs.updateEmployerPhone(phone)
                        if (ok) {
                            showPhoneDialog = false
                            Toast.makeText(context, "حُفظ رقم صاحب العمل", Toast.LENGTH_SHORT).show()
                        }
                        ok
                    },
                    onDismiss = { showPhoneDialog = false }
                )
            }
        }
    }
}

@Composable
private fun ShareToggleRow(
    label: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    enabled: Boolean = true,
    onToggle: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) { onToggle(!checked) }
            .padding(vertical = 4.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text(subtitle, style = AppType.Label, color = p.sub)
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = { onToggle(it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.onGreen,
                checkedTrackColor = p.green,
                uncheckedThumbColor = p.sub,
                uncheckedTrackColor = p.chip
            )
        )
    }
}
