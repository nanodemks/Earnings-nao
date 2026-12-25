package az.pdr.earning

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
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
    val encrypted: Boolean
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

    fun saveLocalBackup(context: Context, snapshot: Snapshot, kind: BackupKind): LocalBackupEntry {
        val dir = backupsDir(context)
        val json = Backup.export(snapshot)
        val now = LocalDateTime.now()
        val fileName = "${kind.prefix}-${now.format(stampFmt)}.json"
        val file = File(dir, fileName)
        file.writeText(json, Charsets.UTF_8)
        rotate(dir, kind)
        val ts = System.currentTimeMillis()
        if (kind == BackupKind.AUTO || kind == BackupKind.DAILY) {
            AppPrefs(context).recordAutoBackup(ts)
        }
        return LocalBackupEntry(fileName, kind, file.lastModified(), file.length(), false)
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
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.mapNotNull { f ->
                val kind = BackupKind.entries.firstOrNull { f.name.startsWith("${it.prefix}-") } ?: return@mapNotNull null
                LocalBackupEntry(
                    fileName = f.name,
                    kind = kind,
                    timestampMs = f.lastModified(),
                    sizeBytes = f.length(),
                    encrypted = false
                )
            }
            ?.sortedByDescending { it.timestampMs }
            .orEmpty()
    }

    fun readBackup(context: Context, entry: LocalBackupEntry): String? {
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
                    val snapshot = Store.load(applicationContext)
                    if (snapshot != null) {
                        BackupManager.saveDailyIfNeeded(applicationContext, snapshot)
                    }
                }
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return false
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
