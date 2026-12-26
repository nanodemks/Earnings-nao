package az.pdr.earning

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class BackupKind(val prefix: String, val label: String, val keepCount: Int) {
    AUTO("auto", "تلقائية", 10),
    DAILY("daily", "يومية", 14),
    SAFETY("safety", "أمان", 10)
}

data class LocalBackupEntry(
    val fileName: String,
    val kind: BackupKind,
    val timestampMs: Long,
    val sizeBytes: Long,
    val encrypted: Boolean,
    val externalUri: String? = null
)

object BackupManager {
    private const val DIR_NAME = "backups"
    private const val DAILY_JOB_ID = 9001
    private const val ONE_DAY_MS = 86_400_000L
    private val stampFmt = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)

    private fun backupsDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun resolveSafeFile(context: Context, fileName: String): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        val base = backupsDir(context)
        val candidate = File(base, fileName)
        val basePath = base.canonicalPath + File.separator
        return if (candidate.canonicalPath.startsWith(basePath)) candidate else null
    }

    fun persistTreePermission(context: Context, uri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        return resolveTreeDisplayName(context, uri)
    }

    fun releaseTreePermission(context: Context, uriString: String) {
        if (uriString.isBlank()) return
        runCatching {
            val uri = Uri.parse(uriString)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(uri, flags)
        }
    }

    fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }?.takeIf { it.isNotBlank() }
                ?: docId.substringAfterLast(':').ifBlank { "مجلد النسخ" }
        }.getOrDefault("مجلد النسخ")
    }

    fun saveLocalBackup(context: Context, snapshot: Snapshot, kind: BackupKind): LocalBackupEntry {
        val appPrefs = AppPrefs(context)
        val dir = backupsDir(context)
        val plainJson = Backup.export(snapshot, WidgetPrefs(context).loadConfig())

        if (!BackupSafety.isValidBackupPayload(plainJson)) {
            appPrefs.recordBackupError("النسخة المولدة غير صالحة أو فارغة")
            error("النسخة المولدة غير صالحة أو فارغة")
        }

        val existingHasData = listBackups(context).isNotEmpty()
        val isEmptySnap = !BackupSafety.hasMeaningfulData(snapshot)
        if (kind != BackupKind.SAFETY && existingHasData && isEmptySnap) {
            appPrefs.recordBackupError("تم منع استبدال نسخة سليمة ببيانات فارغة")
            error("تم منع استبدال نسخة سليمة ببيانات فارغة")
        }

        var encrypted = false
        var encryptionFallback = false
        val payload: String = if (appPrefs.encryptAutoBackups) {
            val pw = BackupCryptoStore.readPassword(context)
            if (!pw.isNullOrEmpty()) {
                encrypted = true
                Backup.encrypt(plainJson, pw)
            } else {
                encryptionFallback = true
                appPrefs.recordBackupError("كلمة سر التشفير غير متاحة، حُفظت النسخة بدون تشفير")
                plainJson
            }
        } else {
            plainJson
        }

        if (!BackupSafety.isValidBackupPayload(payload)) {
            appPrefs.recordBackupError("فشل التحقق من سلامة ملف النسخة قبل الحفظ")
            error("فشل التحقق من سلامة ملف النسخة")
        }

        val now = LocalDateTime.now()
        val ext = if (encrypted) ".enc.json" else ".json"
        val fileName = "${kind.prefix}-${now.format(stampFmt)}$ext"
        val target = File(dir, fileName)
        val tmp = File(dir, "$fileName.tmp")

        // Atomic write + read-back verification in internal storage
        tmp.writeText(payload, Charsets.UTF_8)
        val readBack = tmp.readText(Charsets.UTF_8)
        if (readBack.length != payload.length || !BackupSafety.isValidBackupPayload(readBack)) {
            tmp.delete()
            appPrefs.recordBackupError("فشل التحقق من الملف بعد الكتابة")
            error("فشل التحقق من الملف بعد الكتابة")
        }
        if (!tmp.renameTo(target)) {
            target.writeText(payload, Charsets.UTF_8)
            tmp.delete()
        }
        rotate(dir, kind)

        // Also mirror safely to user-chosen external SAF folder if configured
        var externalUri: String? = null
        val treeStr = appPrefs.backupTreeUri
        if (treeStr.isNotBlank()) {
            val extResult = runCatching {
                writeVerifiedToTree(context, Uri.parse(treeStr), fileName, payload, kind)
            }
            extResult.onSuccess { uri ->
                externalUri = uri.toString()
            }.onFailure { err ->
                appPrefs.recordBackupError("تعذرت الكتابة في المجلد الخارجي: ${err.message ?: "تحقق من الصلاحية"}")
            }
        }

        val ts = System.currentTimeMillis()
        if (!encryptionFallback &&
            (kind == BackupKind.AUTO || kind == BackupKind.DAILY) &&
            (treeStr.isBlank() || externalUri != null)
        ) {
            appPrefs.recordAutoBackup(ts)
        }
        return LocalBackupEntry(fileName, kind, target.lastModified(), target.length(), encrypted, externalUri)
    }

    /**
     * Persists a raw (plain or encrypted) payload directly as a safety backup without modifying Room.
     * Used before resolving Dropbox conflicts so the non-chosen cloud copy is never lost.
     */
    fun saveRawSafetyBackup(context: Context, rawPayload: String, tag: String = "cloud"): LocalBackupEntry? {
        if (!BackupSafety.isValidBackupPayload(rawPayload)) return null
        val dir = backupsDir(context)
        val encrypted = runCatching { Backup.isEncrypted(rawPayload) }.getOrDefault(false)
        val ext = if (encrypted) ".enc.json" else ".json"
        val safeTag = tag.filter { it.isLetterOrDigit() || it == '-' }.ifBlank { "cloud" }.take(16)
        val fileName = "${BackupKind.SAFETY.prefix}-$safeTag-${LocalDateTime.now().format(stampFmt)}$ext"
        val target = File(dir, fileName)
        val tmp = File(dir, "$fileName.tmp")
        tmp.writeText(rawPayload, Charsets.UTF_8)
        if (tmp.readText(Charsets.UTF_8).length != rawPayload.length) {
            tmp.delete()
            return null
        }
        if (!tmp.renameTo(target)) {
            target.writeText(rawPayload, Charsets.UTF_8)
            tmp.delete()
        }
        rotate(dir, BackupKind.SAFETY)
        return LocalBackupEntry(fileName, BackupKind.SAFETY, target.lastModified(), target.length(), encrypted)
    }

    private fun writeVerifiedToTree(
        context: Context,
        treeUri: Uri,
        fileName: String,
        payload: String,
        kind: BackupKind
    ): Uri {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

        // Create temporary document first, write, verify by reading back, then create final and delete temp
        val tmpName = "$fileName.tmp"
        val tmpUri = DocumentsContract.createDocument(resolver, parentDocUri, "application/json", tmpName)
            ?: error("تعذر إنشاء ملف مؤقت في المجلد المختار")
        try {
            resolver.openOutputStream(tmpUri, "wt")?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("تعذر فتح المجلد للكتابة")

            val verified = resolver.openInputStream(tmpUri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("تعذرت قراءة الملف للتحقق")
            if (verified.length != payload.length || !BackupSafety.isValidBackupPayload(verified)) {
                error("فشل التحقق من محتوى النسخة الخارجية")
            }

            val finalUri = DocumentsContract.createDocument(resolver, parentDocUri, "application/json", fileName)
                ?: error("تعذر حفظ النسخة في المجلد المختار")
            resolver.openOutputStream(finalUri, "wt")?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("تعذر إكمال النسخة الخارجية")

            val finalCheck = resolver.openInputStream(finalUri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            if (finalCheck == null || !BackupSafety.isValidBackupPayload(finalCheck)) {
                runCatching { DocumentsContract.deleteDocument(resolver, finalUri) }
                error("فشل التحقق النهائي من النسخة الخارجية")
            }

            rotateExternalTree(context, treeUri, kind)
            return finalUri
        } finally {
            runCatching { DocumentsContract.deleteDocument(resolver, tmpUri) }
        }
    }

    private fun rotateExternalTree(context: Context, treeUri: Uri, kind: BackupKind) {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val found = mutableListOf<Triple<String, String, Long>>()
        runCatching {
            resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null,
                null,
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mod = c.getLong(2)
                    if (name.startsWith("${kind.prefix}-") && name.endsWith(".json")) {
                        found += Triple(id, name, mod)
                    }
                }
            }
        }
        found.sortedByDescending { it.third }
            .drop(kind.keepCount)
            .forEach { (id, _, _) ->
                runCatching {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                    DocumentsContract.deleteDocument(resolver, docUri)
                }
            }
    }

    fun saveDailyIfNeeded(context: Context, snapshot: Snapshot): Boolean {
        val todayStamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US))
        val existsToday = listBackups(context).any {
            it.kind == BackupKind.DAILY && it.fileName.startsWith("daily-$todayStamp")
        }
        if (existsToday) return false
        saveLocalBackup(context, snapshot, BackupKind.DAILY)
        return true
    }

    private fun rotate(dir: File, kind: BackupKind) {
        val matching = dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("${kind.prefix}-") && it.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        matching.drop(kind.keepCount).forEach { it.delete() }
    }

    fun listBackups(context: Context): List<LocalBackupEntry> {
        val dir = backupsDir(context)
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") && !it.name.endsWith(".tmp") }
            ?.mapNotNull { f ->
                val kind = BackupKind.entries.firstOrNull { f.name.startsWith("${it.prefix}-") } ?: return@mapNotNull null
                val encrypted = f.name.endsWith(".enc.json") || runCatching {
                    val head = f.bufferedReader(Charsets.UTF_8).use { r ->
                        val buf = CharArray(256)
                        val n = r.read(buf)
                        if (n > 0) String(buf, 0, n) else ""
                    }
                    head.contains("\"enc\"") && !head.contains("\"enc\":0") && !head.contains("\"enc\": 0")
                }.getOrDefault(false)
                LocalBackupEntry(
                    fileName = f.name,
                    kind = kind,
                    timestampMs = f.lastModified(),
                    sizeBytes = f.length(),
                    encrypted = encrypted
                )
            }
            ?.sortedByDescending { it.timestampMs }
            .orEmpty()
    }

    fun readBackup(context: Context, entry: LocalBackupEntry): String? {
        if (entry.externalUri != null) {
            return runCatching {
                context.contentResolver.openInputStream(Uri.parse(entry.externalUri))
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
        }
        val file = resolveSafeFile(context, entry.fileName) ?: return null
        if (!file.exists() || !file.isFile) return null
        return file.readText(Charsets.UTF_8)
    }

    fun deleteBackup(context: Context, entry: LocalBackupEntry): Boolean {
        val file = resolveSafeFile(context, entry.fileName) ?: return false
        return file.exists() && file.delete()
    }

    fun copyToShareFile(context: Context, content: String, fileName: String): File {
        val shareDir = File(context.cacheDir, "share")
        if (!shareDir.exists()) shareDir.mkdirs()
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val out = File(shareDir, safeName)
        out.writeText(content, Charsets.UTF_8)
        return out
    }

    fun formatTimestamp(ms: Long): String {
        if (ms <= 0L) return "لم تُنشأ بعد"
        val dt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd · HH:mm", Locale.US)
        return ltr(dt.format(fmt))
    }

    fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> ltr("$bytes B")
        bytes < 1_048_576L -> ltr("${String.format(Locale.US, "%.1f", bytes / 1024.0)} KB")
        else -> ltr("${String.format(Locale.US, "%.2f", bytes / 1_048_576.0)} MB")
    }

    fun scheduleDaily(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(context, DailyBackupJobService::class.java)
        val info = JobInfo.Builder(DAILY_JOB_ID, component)
            .setPeriodic(ONE_DAY_MS)
            .setPersisted(true)
            .setRequiresBatteryNotLow(true)
            .build()
        scheduler.schedule(info)
    }

    fun cancelDaily(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(DAILY_JOB_ID)
    }
}

class DailyBackupJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        serviceScope.launch {
            runCatching {
                val appPrefs = AppPrefs(applicationContext)
                if (appPrefs.autoBackupEnabled) {
                    val snapshot = EarningRepository.get(applicationContext).loadSnapshot()
                    if (snapshot != null && BackupSafety.hasMeaningfulData(snapshot)) {
                        BackupManager.saveDailyIfNeeded(applicationContext, snapshot)
                    }
                }
            }.onFailure { err ->
                AppPrefs(applicationContext).recordBackupError("فشلت النسخة اليومية: ${err.message ?: "خطأ غير معروف"}")
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
