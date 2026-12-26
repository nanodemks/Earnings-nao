package az.pdr.earning

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
fun DropboxScreen(
    modifier: Modifier = Modifier,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val haptic = rememberLightHaptic()
    val uiState by DropboxSyncManager.uiState.collectAsStateWithLifecycle()

    var hasAutoBackupPw by remember { mutableStateOf(BackupCryptoStore.hasPassword(context)) }
    var appKeyDraft by remember(uiState.effectiveAppKey, uiState.usingBuildKey) {
        mutableStateOf(if (uiState.usingBuildKey) "" else uiState.effectiveAppKey)
    }
    var appKeyError by remember { mutableStateOf("") }
    var pwDraft by remember { mutableStateOf("") }
    var pwConfirm by remember { mutableStateOf("") }
    var pwVisible by remember { mutableStateOf(false) }
    var pwError by remember { mutableStateOf("") }
    var showDisconnectDialog by remember { mutableStateOf(false) }
    var showForceUploadDialog by remember { mutableStateOf(false) }
    var showPasswordRetryDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        DropboxSyncManager.refreshState(context)
        hasAutoBackupPw = BackupCryptoStore.hasPassword(context)
    }

    LaunchedEffect(uiState.message) {
        if (uiState.message.isNotBlank()) {
            Toast.makeText(context, uiState.message, Toast.LENGTH_LONG).show()
            DropboxSyncManager.clearMessage()
        }
    }

    BackHandler(onBack = onBack)

    val statusColor = when (uiState.status) {
        DropboxSyncStatus.SYNCED -> p.money
        DropboxSyncStatus.CONFLICT, DropboxSyncStatus.REMOTE_UPDATE, DropboxSyncStatus.PASSWORD_MISMATCH -> p.amber
        DropboxSyncStatus.ERROR -> p.red
        else -> p.accentText
    }
    val statusBg = when (uiState.status) {
        DropboxSyncStatus.CONFLICT, DropboxSyncStatus.REMOTE_UPDATE, DropboxSyncStatus.PASSWORD_MISMATCH -> p.warn
        DropboxSyncStatus.ERROR -> p.warn
        else -> p.accentSoft
    }

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "مزامنة Dropbox", backTag = "dropbox_back", onBack = onBack)

        // Status Card
        SettingsCard("الحالة") {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = statusBg,
                    contentColor = statusColor
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(8.dp).background(statusColor, CircleShape))
                        Text(
                            uiState.status.label,
                            style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                            color = statusColor
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (uiState.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = p.accent
                    )
                }
            }

            HorizontalDivider(color = p.line)

            InfoKVRow("آخر فحص", DropboxLogic.formatRelativeTime(uiState.lastCheckAtMs))
            InfoKVRow("آخر رفع", DropboxLogic.formatRelativeTime(uiState.lastUploadAtMs))
            if (uiState.lastRemoteDevice.isNotBlank()) {
                InfoKVRow("آخر جهاز", uiState.lastRemoteDevice)
            }
            InfoKVRow("الملف السحابي", ltr(DropboxLogic.SYNC_PATH))

            if (uiState.lastError.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.warn,
                    contentColor = p.warnInk,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Glyph(IconPaths.Warning, size = 18.dp, color = p.warnInk)
                        Text(
                            uiState.lastError,
                            Modifier.weight(1f),
                            style = AppType.Label.copy(fontWeight = FontWeight.Medium),
                            color = p.warnInk
                        )
                    }
                }
            }

            if (uiState.needsPasswordRetry) {
                Tap(
                    onClick = { showPasswordRetryDialog = true },
                    color = p.accent,
                    ink = p.onAccent,
                    modifier = Modifier.fillMaxWidth().testTag("dbx_retry_password_button")
                ) {
                    Glyph(IconPaths.Lock, size = 18.dp, color = p.onAccent)
                    Text("إدخال كلمة سر الملف السحابي", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
            }
        }

        // Inline Pending Review Card (when user is already on Dropbox screen)
        uiState.pendingReview?.let { review ->
            SettingsCard(if (review.isConflict) "تعارض بين نسختين" else "نسخة سحابية أحدث") {
                ConflictComparisonBody(review = review)
                Text(
                    "النسخة التي لا تختارها تُحفظ تلقائياً كنسخة أمان على هاتفك قبل أي استبدال.",
                    style = AppType.Label,
                    color = p.sub
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(
                        onClick = {
                            haptic()
                            DropboxSyncManager.resolveKeepLocal(context)
                        },
                        color = p.chip,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).testTag("dbx_inline_keep_local")
                    ) {
                        Text("اعتماد هذا الهاتف", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = {
                            haptic()
                            DropboxSyncManager.resolveKeepCloud(context, onApplied = {})
                        },
                        color = p.accent,
                        ink = p.onAccent,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).testTag("dbx_inline_keep_cloud")
                    ) {
                        Text("اعتماد السحابة", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        // App Key Card
        SettingsCard("مفتاح تطبيق Dropbox") {
            if (uiState.usingBuildKey) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.accentSoft,
                    contentColor = p.accentText
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Glyph(IconPaths.Check, size = 18.dp, color = p.accentText)
                        Text(
                            "مُعدّ تلقائياً من البناء. يمكنك ترك الحقل فارغاً أو إدخال مفتاح خاص لاستبداله.",
                            style = AppType.Label.copy(fontWeight = FontWeight.Medium)
                        )
                    }
                }
            } else {
                Text(
                    "أدخل App key من لوحة مطوّري Dropbox وأضف رابط العودة أدناه ضمن Redirect URIs.",
                    style = AppType.Label,
                    color = p.sub
                )
            }

            OutlinedTextField(
                value = appKeyDraft,
                onValueChange = {
                    appKeyDraft = it.trim()
                    appKeyError = ""
                },
                singleLine = true,
                label = { Text(if (uiState.usingBuildKey) "مفتاح بديل (اختياري)" else "Dropbox App key") },
                isError = appKeyError.isNotEmpty(),
                supportingText = if (appKeyError.isNotEmpty()) {
                    { Text(appKeyError, color = p.red) }
                } else null,
                textStyle = AppType.Body.copy(textDirection = TextDirection.Ltr),
                modifier = Modifier.fillMaxWidth().testTag("dbx_app_key_input")
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = {
                        haptic()
                        val ok = DropboxSyncManager.saveCustomAppKey(context, appKeyDraft)
                        if (ok) {
                            appKeyError = ""
                            val msg = if (appKeyDraft.isBlank()) "أُعيد استخدام إعداد البناء" else "حُفظ مفتاح Dropbox بأمان"
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        } else {
                            appKeyError = "أدخل مفتاحاً صحيحاً (أحرف وأرقام إنجليزية، 8 إلى 64 خانة)"
                        }
                    },
                    color = p.chip,
                    modifier = Modifier.weight(1f).testTag("dbx_save_app_key_button")
                ) {
                    Text("حفظ المفتاح", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
                Tap(
                    onClick = {
                        haptic()
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("dropbox_redirect_uri", DropboxLogic.REDIRECT_URI))
                        Toast.makeText(context, "نُسخ رابط العودة", Toast.LENGTH_SHORT).show()
                    },
                    color = p.tint,
                    modifier = Modifier.testTag("dbx_copy_redirect_button")
                ) {
                    Glyph(IconPaths.Copy, size = 16.dp, color = p.ink)
                    Text(ltr(DropboxLogic.REDIRECT_URI), style = AppType.Label)
                }
            }
        }

        // Account Card
        SettingsCard("الحساب") {
            if (!uiState.isConnected) {
                Text(
                    "يتم تسجيل الدخول عبر المتصفح الرسمي لحسابك في Dropbox باستخدام PKCE دون حفظ كلمة مرور Dropbox داخل التطبيق.",
                    style = AppType.Label,
                    color = p.sub
                )
                Tap(
                    onClick = {
                        haptic()
                        val res = DropboxSyncManager.startOAuth(context)
                        res.onFailure { err ->
                            Toast.makeText(context, err.message ?: "تعذر فتح صفحة الربط", Toast.LENGTH_LONG).show()
                        }
                    },
                    color = p.accent,
                    ink = p.onAccent,
                    enabled = !uiState.busy,
                    modifier = Modifier.fillMaxWidth().testTag("dbx_link_button")
                ) {
                    Glyph(IconPaths.Upload, size = 18.dp, color = p.onAccent)
                    Text("ربط حساب Dropbox", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
            } else {
                SettingsToggleRow(
                    title = "المزامنة التلقائية",
                    subtitle = "فحص عند فتح التطبيق ورفع تلقائي بعد التعديلات عند توفر الإنترنت",
                    checked = uiState.enabled,
                    tag = "dbx_auto_sync_toggle",
                    onCheckedChange = { DropboxSyncManager.setEnabled(context, it) }
                )
                HorizontalDivider(color = p.line)
                Tap(
                    onClick = {
                        haptic()
                        showDisconnectDialog = true
                    },
                    color = p.chip,
                    ink = p.red,
                    modifier = Modifier.fillMaxWidth().testTag("dbx_disconnect_button")
                ) {
                    Text("فصل حساب Dropbox", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.red)
                }
            }
        }

        // Encryption Password Card
        SettingsCard("تشفير المزامنة") {
            Text(
                if (uiState.hasPassword) {
                    "كلمة سر المزامنة محفوظة ومُشفرة داخل الهاتف. تُستخدم لتشفير ملفك بـ AES-256 قبل رفعه إلى Dropbox — استخدم نفس الكلمة في أي هاتف آخر."
                } else {
                    "اختر كلمة سر لمرة واحدة لحماية بياناتك قبل رفعها. ستُحفظ بأمان داخل الهاتف ولن نطلبها مجدداً هنا."
                },
                style = AppType.Label,
                color = p.sub
            )

            if (hasAutoBackupPw) {
                Tap(
                    onClick = {
                        haptic()
                        val existing = BackupCryptoStore.readPassword(context)
                        if (existing != null && existing.length >= 4) {
                            DropboxSyncManager.updateSyncPassword(context, existing)
                            pwDraft = ""
                            pwConfirm = ""
                            pwError = ""
                        } else {
                            Toast.makeText(context, "تعذرت قراءة كلمة سر النسخ التلقائي", Toast.LENGTH_SHORT).show()
                        }
                    },
                    color = p.accentSoft,
                    ink = p.accentText,
                    modifier = Modifier.fillMaxWidth().testTag("dbx_reuse_backup_pw_button")
                ) {
                    Glyph(IconPaths.Shield, size = 18.dp, color = p.accentText)
                    Text("استخدام كلمة سر النسخ التلقائي", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
            }

            OutlinedTextField(
                value = pwDraft,
                onValueChange = {
                    pwDraft = it
                    pwError = ""
                },
                singleLine = true,
                label = { Text(if (uiState.hasPassword) "كلمة سر جديدة للمزامنة" else "كلمة سر المزامنة") },
                visualTransformation = if (pwVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(
                        onClick = { pwVisible = !pwVisible },
                        modifier = Modifier.semantics { contentDescription = if (pwVisible) "إخفاء" else "إظهار" }
                    ) {
                        Glyph(if (pwVisible) IconPaths.EyeOff else IconPaths.Eye, size = 18.dp, color = p.sub)
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("dbx_password_input")
            )
            OutlinedTextField(
                value = pwConfirm,
                onValueChange = {
                    pwConfirm = it
                    pwError = ""
                },
                singleLine = true,
                label = { Text("تأكيد كلمة السر") },
                visualTransformation = if (pwVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = pwError.isNotEmpty(),
                supportingText = if (pwError.isNotEmpty()) {
                    { Text(pwError, color = p.red) }
                } else null,
                modifier = Modifier.fillMaxWidth().testTag("dbx_password_confirm_input")
            )
            Tap(
                onClick = {
                    haptic()
                    when {
                        pwDraft.trim().length < 4 -> pwError = "أدخل 4 أحرف أو أرقام على الأقل"
                        pwDraft.trim() != pwConfirm.trim() -> pwError = "كلمتا السر غير متطابقتين"
                        else -> {
                            DropboxSyncManager.updateSyncPassword(context, pwDraft.trim())
                            pwDraft = ""
                            pwConfirm = ""
                            pwError = ""
                        }
                    }
                },
                color = p.chip,
                modifier = Modifier.fillMaxWidth().testTag("dbx_save_password_button")
            ) {
                Glyph(IconPaths.Lock, size = 17.dp, color = p.ink)
                Text(
                    if (uiState.hasPassword) "تحديث كلمة سر المزامنة" else "حفظ كلمة سر المزامنة",
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                )
            }
        }

        // Manual Actions Card
        if (uiState.isConnected && uiState.hasPassword) {
            SettingsCard("إجراءات يدوية") {
                Tap(
                    onClick = {
                        haptic()
                        DropboxSyncManager.syncNow(context)
                    },
                    color = p.green,
                    ink = p.onGreen,
                    enabled = !uiState.busy,
                    modifier = Modifier.fillMaxWidth().testTag("dbx_sync_now_button")
                ) {
                    Glyph(IconPaths.Restore, size = 18.dp, color = p.onGreen)
                    Text("مزامنة الآن", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(
                        onClick = {
                            haptic()
                            showForceUploadDialog = true
                        },
                        color = p.chip,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).testTag("dbx_force_upload_button")
                    ) {
                        Text("رفع إجباري", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = {
                            haptic()
                            DropboxSyncManager.requestManualDownload(context)
                        },
                        color = p.chip,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).testTag("dbx_manual_download_button")
                    ) {
                        Text("استعادة من السحابة", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }

    if (showDisconnectDialog) {
        AlertDialog(
            onDismissRequest = { showDisconnectDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("فصل حساب Dropbox؟", style = AppType.Section) },
            text = {
                Text(
                    "ستُزال بيانات الربط من هذا الهاتف فقط. ستبقى بيانات عملك المحلية والنسخة الموجودة في Dropbox كما هي.",
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisconnectDialog = false
                        DropboxSyncManager.disconnect(context)
                    }
                ) { Text("فصل الحساب", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (showForceUploadDialog) {
        AlertDialog(
            onDismissRequest = { showForceUploadDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("رفع إجباري للسحابة؟", style = AppType.Section) },
            text = {
                Text(
                    "ستُستبدل النسخة السحابية بنسخة هذا الهاتف. إذا وُجدت نسخة سابقة على Dropbox فستُحفظ أولاً كنسخة أمان محلية.",
                    style = AppType.Body
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showForceUploadDialog = false
                        DropboxSyncManager.requestForceUpload(context)
                    }
                ) { Text("متابعة الرفع", color = p.accentText, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showForceUploadDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (showPasswordRetryDialog) {
        DropboxPasswordRetryDialog(
            onSubmit = { candidate ->
                val err = DropboxSyncManager.retryDecryptWithPassword(context, candidate)
                if (err == null) showPasswordRetryDialog = false
                err
            },
            onDismiss = { showPasswordRetryDialog = false }
        )
    }
}

@Composable
private fun InfoKVRow(label: String, value: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = AppType.Label, color = p.sub)
        Text(value, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ConflictComparisonBody(review: DropboxConflictData) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 340.dp) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SummaryCompareCard(
                    title = "هذا الهاتف",
                    summary = review.localSummary,
                    highlighted = false,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                SummaryCompareCard(
                    title = "السحابة",
                    summary = review.remoteSummary,
                    highlighted = true,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryCompareCard(
                    title = "هذا الهاتف",
                    summary = review.localSummary,
                    highlighted = false,
                    modifier = Modifier.fillMaxWidth()
                )
                SummaryCompareCard(
                    title = "السحابة",
                    summary = review.remoteSummary,
                    highlighted = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SummaryCompareCard(
    title: String,
    summary: SyncSnapshotSummary,
    highlighted: Boolean,
    modifier: Modifier = Modifier
) {
    val p = LocalPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) p.accentSoft else p.tint,
        border = BorderStroke(1.dp, if (highlighted) p.accent.copy(alpha = 0.35f) else p.line)
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                title,
                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                color = if (highlighted) p.accentText else p.ink
            )
            Text(
                summary.deviceName,
                style = AppType.Label.copy(fontSize = 11.sp),
                color = p.sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                DropboxLogic.formatRelativeTime(summary.savedAtMs),
                style = AppType.Label.copy(fontSize = 11.sp),
                color = p.sub
            )
            HorizontalDivider(color = p.line)
            Text(
                Money.format(summary.dueCents, summary.currency),
                style = AppType.Numeral.copy(fontWeight = FontWeight.Bold),
                color = p.ink
            )
            Text(
                "سجلات: ${summary.recordsCount} · عناصر: ${summary.jobsCount}",
                style = AppType.Label.copy(fontSize = 11.sp),
                color = p.sub
            )
            Text(
                "دفعات: ${summary.paymentsCount}",
                style = AppType.Label.copy(fontSize = 11.sp),
                color = p.sub
            )
        }
    }
}

@Composable
fun DropboxConflictDialog(
    review: DropboxConflictData,
    busy: Boolean,
    onKeepLocal: () -> Unit,
    onKeepCloud: () -> Unit,
    onDefer: () -> Unit
) {
    val p = LocalPalette.current
    Dialog(
        onDismissRequest = onDefer,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppLayout.SheetPadX)
                .widthIn(max = 520.dp),
            shape = RoundedCornerShape(24.dp),
            color = p.card,
            contentColor = p.ink,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(
                Modifier.padding(AppLayout.HeroCardPad).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Glyph(IconPaths.Warning, size = 20.dp, color = p.amber)
                    Text(
                        if (review.isConflict) "تعارض بين نسختين" else "توفرت نسخة أحدث على Dropbox",
                        style = AppType.Section,
                        color = p.ink
                    )
                }
                Text(
                    "قارن بين النسختين واختر أيّهما تعتمد. لا يُجرى دمج تلقائي، وتُحفظ النسخة غير المختارة كنسخة أمان محلية.",
                    style = AppType.Label,
                    color = p.sub
                )
                ConflictComparisonBody(review = review)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(
                        onClick = onKeepLocal,
                        color = p.chip,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).testTag("dbx_dialog_keep_local")
                    ) {
                        Text("اعتماد الهاتف", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                    Tap(
                        onClick = onKeepCloud,
                        color = p.accent,
                        ink = p.onAccent,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).testTag("dbx_dialog_keep_cloud")
                    ) {
                        Text("اعتماد السحابة", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                }
                TextButton(
                    onClick = onDefer,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dbx_dialog_defer")
                ) {
                    Text("تأجيل والقرار لاحقاً", color = p.sub, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun DropboxPasswordRetryDialog(
    onSubmit: suspend (String) -> String?,
    onDismiss: () -> Unit
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = p.card,
        titleContentColor = p.ink,
        textContentColor = p.ink,
        title = { Text("كلمة سر الملف السحابي", style = AppType.Section) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "كلمة السر الحالية لا تطابق الملف الموجود على Dropbox. أدخل كلمة السر التي شُفّر بها الملف.",
                    style = AppType.Label,
                    color = p.sub
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        error = ""
                    },
                    enabled = !busy,
                    singleLine = true,
                    label = { Text("كلمة السر") },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = error.isNotEmpty(),
                    supportingText = if (error.isNotEmpty()) {
                        { Text(error, color = p.red) }
                    } else null,
                    trailingIcon = {
                        IconButton(
                            onClick = { visible = !visible },
                            enabled = !busy,
                            modifier = Modifier.semantics { contentDescription = if (visible) "إخفاء" else "إظهار" }
                        ) {
                            Glyph(if (visible) IconPaths.EyeOff else IconPaths.Eye, size = 18.dp, color = p.sub)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("dbx_retry_pw_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    error = ""
                    val candidate = draft
                    scope.launch {
                        val err = onSubmit(candidate)
                        busy = false
                        if (err != null) error = err
                    }
                },
                modifier = Modifier.testTag("dbx_retry_pw_confirm")
            ) { Text(if (busy) "جارٍ التحقق…" else "فتح الملف", color = p.accentText, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("لاحقاً", color = p.sub) }
        }
    )
}

@Composable
fun DropboxAlertBanner(
    uiState: DropboxUiState,
    onOpenReview: () -> Unit,
    onDefer: () -> Unit
) {
    val p = LocalPalette.current
    val title = when {
        uiState.needsPasswordRetry -> "مزامنة Dropbox تحتاج كلمة السر"
        uiState.pendingReview?.isConflict == true -> "تعارض في مزامنة Dropbox يحتاج قرارك"
        else -> "توفرت نسخة أحدث على Dropbox"
    }
    Surface(
        onClick = onOpenReview,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag("home_dropbox_alert_banner"),
        shape = RoundedCornerShape(16.dp),
        color = p.warn,
        contentColor = p.warnInk,
        border = BorderStroke(1.dp, p.amber.copy(alpha = 0.4f))
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Glyph(IconPaths.Warning, size = 18.dp, color = p.warnInk)
            Text(
                title,
                Modifier.weight(1f),
                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                color = p.warnInk
            )
            TextButton(
                onClick = onDefer,
                modifier = Modifier.heightIn(min = 48.dp).testTag("home_dropbox_defer_button")
            ) {
                Text("تأجيل", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.warnInk)
            }
        }
    }
}
