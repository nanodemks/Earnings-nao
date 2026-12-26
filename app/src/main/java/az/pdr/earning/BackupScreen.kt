package az.pdr.earning

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private data class RestorePreview(
    val entry: LocalBackupEntry,
    val rawJson: String,
    val snapshot: Snapshot,
    val summary: Summary
)

@Composable
fun BackupScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    data: Snapshot?,
    onDataChanged: () -> Unit,
    onImportFile: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var backups by remember { mutableStateOf(emptyList<LocalBackupEntry>()) }
    var busy by remember { mutableStateOf(false) }
    var showEncryptDialog by remember { mutableStateOf(false) }
    var showAutoEncDialog by remember { mutableStateOf(false) }
    var autoPw by remember { mutableStateOf("") }
    var autoPwConfirm by remember { mutableStateOf("") }
    var autoPwError by remember { mutableStateOf("") }
    var hasAutoPw by remember { mutableStateOf(BackupCryptoStore.hasPassword(context)) }
    var password by remember { mutableStateOf("") }
    var passwordConfirm by remember { mutableStateOf("") }
    var encError by remember { mutableStateOf("") }
    var restorePreview by remember { mutableStateOf<RestorePreview?>(null) }
    var unlockRestoreEntry by remember { mutableStateOf<Pair<LocalBackupEntry, String>?>(null) }
    var unlockRestorePw by remember { mutableStateOf("") }
    var unlockRestoreErr by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<LocalBackupEntry?>(null) }

    fun reloadList() {
        backups = BackupManager.listBackups(context)
    }

    LaunchedEffect(Unit) { reloadList() }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val prev = appPrefs.backupTreeUri
            val name = BackupManager.persistTreePermission(context, uri)
            if (prev.isNotBlank() && prev != uri.toString()) {
                BackupManager.releaseTreePermission(context, prev)
            }
            appPrefs.updateBackupFolder(uri, name)
            name
        }.onSuccess { name ->
            Toast.makeText(context, "تم اختيار مجلد النسخ: $name", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(context, "تعذر حفظ صلاحية المجلد: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    val overdue = appPrefs.isManualBackupOverdue(data)
    val backupError = appPrefs.lastBackupError

    BackHandler(onBack = onBack)

    LazyColumn(
        modifier
            .fillMaxSize()
            .background(p.bg),
        contentPadding = PaddingValues(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .semantics { contentDescription = "رجوع" }
                        .testTag("backup_back_button")
                ) {
                    Glyph(IconPaths.Back, color = p.ink)
                }
                Text("النسخ الاحتياطي", style = AppType.Title, color = p.ink)
            }
        }

        if (backupError.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.warn,
                    contentColor = p.red,
                    border = BorderStroke(1.dp, p.red.copy(alpha = 0.35f))
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Glyph(IconPaths.Warning, size = 20.dp, color = p.red)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("فشلت آخر نسخة احتياطية", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.red)
                            Text(backupError, style = AppType.Label, color = p.ink)
                            if (appPrefs.lastBackupErrorMs > 0L) {
                                Text(BackupManager.formatTimestamp(appPrefs.lastBackupErrorMs), style = AppType.Label.tabular(), color = p.sub)
                            }
                        }
                    }
                }
            }
        }

        if (overdue) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.warn,
                    contentColor = p.warnInk,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Glyph(IconPaths.Warning, size = 20.dp, color = p.warnInk)
                        Text(
                            if (appPrefs.lastManualBackupMs == 0L) {
                                "لديك بيانات منذ أكثر من 7 أيام دون أي نسخة يدوية. يُنصح بتصدير نسخة خارجية الآن."
                            } else {
                                "مرّ أكثر من 7 أيام على آخر نسخة يدوية. يُنصح بتصدير نسخة جديدة الآن."
                            },
                            style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                            color = p.warnInk
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("حالة النسخ", style = AppType.Section, color = p.ink)
                    StatusPair("آخر نسخة يدوية", BackupManager.formatTimestamp(appPrefs.lastManualBackupMs))
                    StatusPair("آخر نسخة تلقائية", BackupManager.formatTimestamp(appPrefs.lastAutoBackupMs))
                    StatusPair(
                        "المجلد الخارجي",
                        if (appPrefs.backupTreeName.isNotBlank()) appPrefs.backupTreeName else "غير محدد (داخلي فقط)"
                    )
                    HorizontalDivider(color = p.line)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .clickable {
                                val next = !appPrefs.autoBackupEnabled
                                appPrefs.updateAutoBackupEnabled(next)
                                if (next) BackupManager.scheduleDaily(context) else BackupManager.cancelDaily(context)
                            }
                            .testTag("toggle_auto_backup"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("نسخ تلقائي ويومي", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            Text("يحفظ نسخة موثّقة عند التغيير ومرة يومياً", style = AppType.Label, color = p.sub)
                        }
                        Switch(
                            checked = appPrefs.autoBackupEnabled,
                            onCheckedChange = { next ->
                                appPrefs.updateAutoBackupEnabled(next)
                                if (next) BackupManager.scheduleDaily(context) else BackupManager.cancelDaily(context)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = p.onGreen,
                                checkedTrackColor = p.green,
                                uncheckedThumbColor = p.sub,
                                uncheckedTrackColor = p.chip
                            )
                        )
                    }

                    HorizontalDivider(color = p.line)

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .clickable {
                                if (!appPrefs.encryptAutoBackups) {
                                    autoPw = ""
                                    autoPwConfirm = ""
                                    autoPwError = ""
                                    showAutoEncDialog = true
                                } else {
                                    appPrefs.updateEncryptAutoBackups(false)
                                }
                            }
                            .testTag("toggle_encrypt_auto_backup"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("تشفير النسخ التلقائية", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            Text(
                                if (appPrefs.encryptAutoBackups && hasAutoPw) "مفعّل · كلمة السر محمية بمخزن مفاتيح الجهاز"
                                else "اختياري · يحمي النسخ التلقائية واليومية بكلمة سر",
                                style = AppType.Label,
                                color = p.sub
                            )
                        }
                        Switch(
                            checked = appPrefs.encryptAutoBackups,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    autoPw = ""
                                    autoPwConfirm = ""
                                    autoPwError = ""
                                    showAutoEncDialog = true
                                } else {
                                    appPrefs.updateEncryptAutoBackups(false)
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = p.onGreen,
                                checkedTrackColor = p.green,
                                uncheckedThumbColor = p.sub,
                                uncheckedTrackColor = p.chip
                            )
                        )
                    }

                    if (appPrefs.encryptAutoBackups && hasAutoPw) {
                        TextButton(
                            onClick = {
                                autoPw = ""
                                autoPwConfirm = ""
                                autoPwError = ""
                                showAutoEncDialog = true
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("تغيير كلمة سر النسخ التلقائية", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.money)
                        }
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("مجلد النسخ الخارجي", style = AppType.Section, color = p.ink)
                    Text(
                        "اختر مجلداً خارج التطبيق مرة واحدة لتبقى النسخ محفوظة حتى لو حُذف التطبيق. لا يحتاج صلاحية «كل الملفات».",
                        style = AppType.Label,
                        color = p.sub
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tap(
                            onClick = { folderPicker.launch(null) },
                            color = p.tint,
                            ink = p.ink,
                            modifier = Modifier.weight(1f).testTag("pick_backup_folder_button")
                        ) {
                            Glyph(IconPaths.Save, size = 16.dp, color = p.ink)
                            Text(
                                if (appPrefs.backupTreeName.isNotBlank()) "تغيير المجلد" else "اختيار مجلد النسخ",
                                style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                        if (appPrefs.backupTreeUri.isNotBlank()) {
                            Tap(
                                onClick = {
                                    BackupManager.releaseTreePermission(context, appPrefs.backupTreeUri)
                                    appPrefs.updateBackupFolder(null, "")
                                },
                                color = p.card,
                                ink = p.red,
                                modifier = Modifier.semantics { contentDescription = "إزالة المجلد الخارجي" }
                            ) {
                                Glyph(IconPaths.Trash, size = 16.dp, color = p.red)
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("تصدير واستيراد يدوي", style = AppType.Section, color = p.ink)
                    Tap(
                        onClick = {
                            val snap = data
                            if (snap == null) {
                                Toast.makeText(context, "لا توجد بيانات للتصدير", Toast.LENGTH_SHORT).show()
                            } else {
                                busy = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val json = Backup.export(snap, WidgetPrefs(context).loadConfig())
                                            BackupManager.copyToShareFile(context, json, "earning-backup-${LocalDate.now()}.json")
                                        }
                                    }.onSuccess { file ->
                                        busy = false
                                        appPrefs.recordManualBackup()
                                        runCatching {
                                            PdfExporter.shareFile(context, file, "application/json", "تصدير نسخة احتياطية")
                                        }.onFailure {
                                            Toast.makeText(context, "تعذر فتح المشاركة", Toast.LENGTH_SHORT).show()
                                        }
                                    }.onFailure {
                                        busy = false
                                        Toast.makeText(context, "تعذر التصدير: ${it.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        color = p.green,
                        ink = p.onGreen,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("export_plain_backup_button")
                    ) {
                        Glyph(IconPaths.Save, size = 18.dp, color = p.onGreen)
                        Text("تصدير نسخة عادية (JSON)", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }

                    Tap(
                        onClick = {
                            if (data == null) {
                                Toast.makeText(context, "لا توجد بيانات للتصدير", Toast.LENGTH_SHORT).show()
                            } else {
                                password = ""
                                passwordConfirm = ""
                                encError = ""
                                showEncryptDialog = true
                            }
                        },
                        color = p.card,
                        ink = p.ink,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("export_encrypted_backup_button")
                    ) {
                        Glyph(IconPaths.Lock, size = 18.dp, color = p.ink)
                        Text("تصدير نسخة مشفرة بكلمة سر", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }

                    Tap(
                        onClick = onImportFile,
                        color = p.chip,
                        ink = p.ink,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("backup_import_file_button")
                    ) {
                        Glyph(IconPaths.Upload, size = 18.dp, color = p.ink)
                        Text("استيراد نسخة من ملف", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("النسخ المحلية المحفوظة (${ltr("${backups.size}")})", Modifier.weight(1f), style = AppType.Section, color = p.ink)
                TextButton(
                    onClick = {
                        val snap = data ?: return@TextButton
                        busy = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    BackupManager.saveLocalBackup(context, snap, BackupKind.SAFETY)
                                }
                            }.onSuccess {
                                busy = false
                                reloadList()
                                Toast.makeText(context, "تم حفظ نسخة أمان الآن", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                busy = false
                                Toast.makeText(context, "تعذر الحفظ: ${it.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !busy && data != null,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("+ نسخة أمان", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.money)
                }
            }
        }

        if (backups.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Glyph(IconPaths.EmptyBox, size = 28.dp, color = p.sub)
                        Text("لا توجد نسخ محلية محفوظة بعد", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                        Text("ستظهر هنا النسخ التلقائية واليومية ونسخ الأمان.", style = AppType.Label, color = p.sub)
                    }
                }
            }
        } else {
            items(backups, key = { it.fileName }) { entry ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (entry.kind == BackupKind.SAFETY) p.warn else p.chip
                            ) {
                                Text(
                                    entry.kind.label,
                                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                    color = if (entry.kind == BackupKind.SAFETY) p.warnInk else p.ink
                                )
                            }
                            if (entry.encrypted) {
                                Surface(shape = RoundedCornerShape(8.dp), color = p.tint) {
                                    Row(
                                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Glyph(IconPaths.Lock, size = 12.dp, color = p.money)
                                        Text("مشفّرة", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.money)
                                    }
                                }
                            }
                            Text(
                                BackupManager.formatTimestamp(entry.timestampMs),
                                Modifier.weight(1f),
                                style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold),
                                color = p.ink
                            )
                            Text(BackupManager.formatSize(entry.sizeBytes), style = AppType.Label.tabular(), color = p.sub)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Tap(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                val raw = BackupManager.readBackup(context, entry)
                                                    ?: error("تعذرت قراءة الملف")
                                                if (Backup.isEncrypted(raw)) {
                                                    val savedPw = BackupCryptoStore.readPassword(context)
                                                    val decrypted = savedPw?.let { pw ->
                                                        runCatching { Backup.decrypt(raw, pw) }.getOrNull()
                                                    }
                                                    if (decrypted != null) {
                                                        val snap = Backup.parse(decrypted)
                                                        RestorePreview(entry, decrypted, snap, Backup.summarize(snap))
                                                    } else {
                                                        null to raw
                                                    }
                                                } else {
                                                    val snap = Backup.parse(raw)
                                                    RestorePreview(entry, raw, snap, Backup.summarize(snap))
                                                }
                                            }
                                        }.onSuccess { result ->
                                            busy = false
                                            when (result) {
                                                is RestorePreview -> restorePreview = result
                                                is Pair<*, *> -> {
                                                    unlockRestorePw = ""
                                                    unlockRestoreErr = ""
                                                    unlockRestoreEntry = entry to (result.second as String)
                                                }
                                            }
                                        }.onFailure {
                                            busy = false
                                            Toast.makeText(context, "الملف غير صالح: ${it.message}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                color = p.tint,
                                enabled = !busy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Glyph(IconPaths.Restore, size = 16.dp, color = p.ink)
                                Text("استعادة", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                            }
                            Tap(
                                onClick = {
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                val raw = BackupManager.readBackup(context, entry) ?: error("تعذرت القراءة")
                                                BackupManager.copyToShareFile(context, raw, entry.fileName)
                                            }
                                        }.onSuccess { file ->
                                            runCatching {
                                                PdfExporter.shareFile(context, file, "application/json", "مشاركة النسخة")
                                            }
                                        }
                                    }
                                },
                                color = p.card,
                                enabled = !busy,
                                modifier = Modifier.semantics { contentDescription = "مشاركة النسخة" }
                            ) {
                                Glyph(IconPaths.Share, size = 16.dp, color = p.ink)
                            }
                            Tap(
                                onClick = { pendingDelete = entry },
                                color = p.card,
                                ink = p.red,
                                enabled = !busy,
                                modifier = Modifier.semantics { contentDescription = "حذف النسخة" }
                            ) {
                                Glyph(IconPaths.Trash, size = 16.dp, color = p.red)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAutoEncDialog) {
        AlertDialog(
            onDismissRequest = { showAutoEncDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("كلمة سر النسخ التلقائية", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "تُحفظ كلمة السر مشفرة بمخزن مفاتيح الجهاز لاستخدامها تلقائياً عند النسخ اليومي والتلقائي.",
                        style = AppType.Label,
                        color = p.sub
                    )
                    OutlinedTextField(
                        value = autoPw,
                        onValueChange = { autoPw = it; autoPwError = "" },
                        label = { Text("كلمة السر") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("auto_enc_password")
                    )
                    OutlinedTextField(
                        value = autoPwConfirm,
                        onValueChange = { autoPwConfirm = it; autoPwError = "" },
                        label = { Text("تأكيد كلمة السر") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("auto_enc_confirm")
                    )
                    if (autoPwError.isNotEmpty()) {
                        Text(autoPwError, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.red)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when {
                            autoPw.length < 4 -> autoPwError = "أدخل كلمة سر من 4 أحرف على الأقل"
                            autoPw != autoPwConfirm -> autoPwError = "كلمتا السر غير متطابقتين"
                            else -> {
                                runCatching {
                                    BackupCryptoStore.savePassword(context, autoPw)
                                }.onSuccess {
                                    hasAutoPw = true
                                    appPrefs.updateEncryptAutoBackups(true)
                                    showAutoEncDialog = false
                                    Toast.makeText(context, "فُعّل تشفير النسخ التلقائية", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    autoPwError = "تعذر الحفظ الآمن: ${err.message}"
                                }
                            }
                        }
                    }
                ) { Text("حفظ وتفعيل", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showAutoEncDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    unlockRestoreEntry?.let { (entry, rawEncrypted) ->
        AlertDialog(
            onDismissRequest = { if (!busy) unlockRestoreEntry = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("النسخة مشفرة", style = AppType.Section) },
            text = {
                OutlinedTextField(
                    value = unlockRestorePw,
                    onValueChange = { unlockRestorePw = it; unlockRestoreErr = "" },
                    label = { Text("كلمة السر") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    isError = unlockRestoreErr.isNotEmpty(),
                    supportingText = if (unlockRestoreErr.isNotEmpty()) {
                        { Text(unlockRestoreErr, color = p.red) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && unlockRestorePw.isNotEmpty(),
                    onClick = {
                        busy = true
                        val pw = unlockRestorePw
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.Default) {
                                    val dec = Backup.decrypt(rawEncrypted, pw)
                                    val snap = Backup.parse(dec)
                                    RestorePreview(entry, dec, snap, Backup.summarize(snap))
                                }
                            }.onSuccess { preview ->
                                busy = false
                                unlockRestoreEntry = null
                                restorePreview = preview
                            }.onFailure {
                                busy = false
                                unlockRestoreErr = "كلمة السر غير صحيحة"
                            }
                        }
                    }
                ) { Text(if (busy) "جارٍ الفتح…" else "فتح", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { unlockRestoreEntry = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (showEncryptDialog && data != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) showEncryptDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("تصدير نسخة مشفرة", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "تُشفّر النسخة بتشفير AES-256-GCM المتوافق مع الاستيراد. احفظ كلمة السر لأن فقدانها يمنع استعادة الملف.",
                        style = AppType.Label,
                        color = p.sub
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; encError = "" },
                        label = { Text("كلمة السر") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("backup_enc_password")
                    )
                    OutlinedTextField(
                        value = passwordConfirm,
                        onValueChange = { passwordConfirm = it; encError = "" },
                        label = { Text("تأكيد كلمة السر") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("backup_enc_confirm")
                    )
                    if (encError.isNotEmpty()) {
                        Text(encError, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.red)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        when {
                            password.length < 4 -> encError = "أدخل كلمة سر من 4 أحرف على الأقل"
                            password != passwordConfirm -> encError = "كلمتا السر غير متطابقتين"
                            else -> {
                                busy = true
                                val pw = password
                                val snap = data
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val json = Backup.export(snap, WidgetPrefs(context).loadConfig())
                                            val encrypted = Backup.encrypt(json, pw)
                                            BackupManager.copyToShareFile(
                                                context,
                                                encrypted,
                                                "earning-encrypted-${LocalDate.now()}.json"
                                            )
                                        }
                                    }.onSuccess { file ->
                                        busy = false
                                        showEncryptDialog = false
                                        appPrefs.recordManualBackup()
                                        runCatching {
                                            PdfExporter.shareFile(context, file, "application/json", "مشاركة النسخة المشفرة")
                                        }.onFailure {
                                            Toast.makeText(context, "تعذر فتح المشاركة", Toast.LENGTH_SHORT).show()
                                        }
                                    }.onFailure {
                                        busy = false
                                        encError = "تعذر التشفير: ${it.message}"
                                    }
                                }
                            }
                        }
                    }
                ) { Text(if (busy) "جارٍ التشفير…" else "تشفير ومشاركة", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showEncryptDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    restorePreview?.let { preview ->
        val curCount = data?.records?.count { it.deletedAt == 0L } ?: 0
        val curJobs = data?.jobs?.count { it.deletedAt == 0L } ?: 0
        val inRecs = preview.snapshot.records.count { it.deletedAt == 0L }
        val inJobs = preview.snapshot.jobs.count { it.deletedAt == 0L }
        AlertDialog(
            onDismissRequest = { restorePreview = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("استعادة هذه النسخة؟", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ستُحفظ نسخة أمان من بياناتك الحالية تلقائياً قبل الاستبدال.", style = AppType.Label, color = p.sub)
                    Text("البيانات الحالية: ${ltr("$curCount")} سجل · ${ltr("$curJobs")} عنصر", style = AppType.Body)
                    Text(
                        "في النسخة المختارة: ${ltr("$inRecs")} سجل · ${ltr("${preview.snapshot.payments.size}")} دفعة · ${ltr("$inJobs")} عنصر",
                        style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        "المستحق في النسخة: ${Money.format(preview.summary.due, preview.summary.currency)}",
                        style = AppType.Numeral,
                        color = p.money
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        restorePreview = null
                        busy = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val repo = EarningRepository.get(context)
                                    data?.let { BackupManager.saveLocalBackup(context, it, BackupKind.SAFETY) }
                                    repo.replaceAll(preview.snapshot, preview.rawJson)
                                    repo.readSettings()
                                }
                            }.onSuccess { restoredSettings ->
                                appPrefs.applyFromSettings(restoredSettings)
                                busy = false
                                val wgRestored = WidgetConfig.parseFromBackupJson(preview.rawJson, WidgetPrefs(context).loadConfig())
                                if (wgRestored != null) {
                                    WidgetPrefs(context).saveConfig(wgRestored)
                                }
                                WidgetUpdater.syncFromRoom(context)
                                reloadList()
                                onDataChanged()
                                Toast.makeText(context, "تمت استعادة النسخة بنجاح", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                busy = false
                                Toast.makeText(context, "تعذرت الاستعادة: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) { Text("استعادة البيانات", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { restorePreview = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("حذف النسخة المحلية؟", style = AppType.Section) },
            text = { Text("سيُحذف الملف ${ltr(target.fileName)} نهائياً من ذاكرة التطبيق.", style = AppType.Body) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        BackupManager.deleteBackup(context, target)
                        reloadList()
                    }
                ) { Text("حذف النسخة", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

@Composable
private fun StatusPair(label: String, value: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = AppType.Label, color = p.sub)
        Text(value, style = AppType.Label.tabular().copy(fontWeight = FontWeight.Bold), color = p.ink)
    }
}
