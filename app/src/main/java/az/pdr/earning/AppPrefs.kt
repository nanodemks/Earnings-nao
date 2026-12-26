package az.pdr.earning

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppPrefs(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Device-only UI preference
    var themeMode by mutableStateOf(ThemeMode.fromKey(prefs.getString("theme", ThemeMode.SYSTEM.key)))
        private set

    // Non-device settings (synced with Room v2 `settings` table and included in backups)
    var alertHours by mutableIntStateOf(prefs.getInt("alert_hours", 16).coerceIn(8, 24))
        private set

    var hiddenDevices by mutableStateOf(prefs.getStringSet("hidden_dev", emptySet())?.toSet() ?: emptySet())
        private set

    var hiddenProblems by mutableStateOf(prefs.getStringSet("hidden_pr", emptySet())?.toSet() ?: emptySet())
        private set

    var shareDetail by mutableStateOf(prefs.getBoolean("share_detail", true))
        private set

    var shareIncludeJobs by mutableStateOf(prefs.getBoolean("share_jobs", true))
        private set

    var shareIncludeJobPrices by mutableStateOf(prefs.getBoolean("share_job_prices", true))
        private set

    var hideDueAmount by mutableStateOf(prefs.getBoolean("hide_due_amount", false))
        private set

    var trashAutoClean by mutableStateOf(prefs.getBoolean("trash_auto_clean", true))
        private set

    private var hideCreditScopes by mutableStateOf(prefs.getStringSet("share_hide_credit", emptySet())?.toSet() ?: emptySet())

    // Backup status & device-local SAF folder config
    var autoBackupEnabled by mutableStateOf(prefs.getBoolean("auto_backup_enabled", true))
        private set

    var encryptAutoBackups by mutableStateOf(prefs.getBoolean("encrypt_auto_backups", false))
        private set

    var backupTreeUri by mutableStateOf(prefs.getString("backup_tree_uri", "").orEmpty())
        private set

    var backupTreeName by mutableStateOf(prefs.getString("backup_tree_name", "").orEmpty())
        private set

    var lastManualBackupMs by mutableLongStateOf(prefs.getLong("last_manual_backup_ms", 0L))
        private set

    var lastAutoBackupMs by mutableLongStateOf(prefs.getLong("last_auto_backup_ms", 0L))
        private set

    var lastBackupError by mutableStateOf(prefs.getString("last_backup_error", "").orEmpty())
        private set

    var lastBackupErrorMs by mutableLongStateOf(prefs.getLong("last_backup_error_ms", 0L))
        private set

    fun hideCreditScopesSnapshot(): Set<String> = hideCreditScopes

    fun applyFromSettings(s: SettingsData) {
        alertHours = s.alertHours.coerceIn(8, 24)
        hiddenDevices = s.hiddenDevices
        hiddenProblems = s.hiddenProblems
        shareDetail = s.shareDetail
        shareIncludeJobs = s.shareIncludeJobs
        shareIncludeJobPrices = s.shareIncludeJobPrices
        hideCreditScopes = s.shareHideCreditScopes
        hideDueAmount = s.hideDueAmount
        trashAutoClean = s.trashAutoClean
        prefs.edit()
            .putInt("alert_hours", alertHours)
            .putStringSet("hidden_dev", hiddenDevices)
            .putStringSet("hidden_pr", hiddenProblems)
            .putBoolean("share_detail", shareDetail)
            .putBoolean("share_jobs", shareIncludeJobs)
            .putBoolean("share_job_prices", shareIncludeJobPrices)
            .putStringSet("share_hide_credit", hideCreditScopes)
            .putBoolean("hide_due_amount", hideDueAmount)
            .putBoolean("trash_auto_clean", trashAutoClean)
            .apply()
    }

    private fun syncToDb(transform: (SettingsData) -> SettingsData) {
        ioScope.launch {
            runCatching { EarningRepository.get(appContext).updateSettings(transform) }
        }
    }

    fun updateTheme(mode: ThemeMode) {
        themeMode = mode
        prefs.edit().putString("theme", mode.key).apply()
    }

    fun updateAlertHours(hours: Int) {
        val clamped = hours.coerceIn(8, 24)
        alertHours = clamped
        prefs.edit().putInt("alert_hours", clamped).apply()
        syncToDb { it.copy(alertHours = clamped) }
    }

    fun hideSuggestion(kind: TagKind, key: String) {
        if (kind == TagKind.DEVICE) {
            hiddenDevices = hiddenDevices + key
            prefs.edit().putStringSet("hidden_dev", hiddenDevices).apply()
            val next = hiddenDevices
            syncToDb { it.copy(hiddenDevices = next) }
        } else {
            hiddenProblems = hiddenProblems + key
            prefs.edit().putStringSet("hidden_pr", hiddenProblems).apply()
            val next = hiddenProblems
            syncToDb { it.copy(hiddenProblems = next) }
        }
    }

    fun resetHiddenSuggestions() {
        hiddenDevices = emptySet()
        hiddenProblems = emptySet()
        prefs.edit().remove("hidden_dev").remove("hidden_pr").apply()
        syncToDb { it.copy(hiddenDevices = emptySet(), hiddenProblems = emptySet()) }
    }

    fun isHideCreditNet(scopeKey: String): Boolean = scopeKey in hideCreditScopes

    fun updateSharePrefs(
        detail: Boolean,
        includeJobs: Boolean,
        includeJobPrices: Boolean,
        hideCreditScopeKey: String?,
        hideCreditValue: Boolean
    ) {
        shareDetail = detail
        shareIncludeJobs = includeJobs
        shareIncludeJobPrices = includeJobPrices
        val editor = prefs.edit()
            .putBoolean("share_detail", detail)
            .putBoolean("share_jobs", includeJobs)
            .putBoolean("share_job_prices", includeJobPrices)
        if (hideCreditScopeKey != null) {
            hideCreditScopes = if (hideCreditValue) hideCreditScopes + hideCreditScopeKey else hideCreditScopes - hideCreditScopeKey
            editor.putStringSet("share_hide_credit", hideCreditScopes)
        }
        editor.apply()
        val scopesCopy = hideCreditScopes
        syncToDb {
            it.copy(
                shareDetail = detail,
                shareIncludeJobs = includeJobs,
                shareIncludeJobPrices = includeJobPrices,
                shareHideCreditScopes = scopesCopy
            )
        }
    }

    fun toggleHideDueAmount() {
        hideDueAmount = !hideDueAmount
        prefs.edit().putBoolean("hide_due_amount", hideDueAmount).apply()
        val next = hideDueAmount
        syncToDb { it.copy(hideDueAmount = next) }
    }

    fun updateTrashAutoClean(enabled: Boolean) {
        trashAutoClean = enabled
        prefs.edit().putBoolean("trash_auto_clean", enabled).apply()
        syncToDb { it.copy(trashAutoClean = enabled) }
    }

    fun updateAutoBackupEnabled(enabled: Boolean) {
        autoBackupEnabled = enabled
        prefs.edit().putBoolean("auto_backup_enabled", enabled).apply()
    }

    fun updateEncryptAutoBackups(enabled: Boolean) {
        encryptAutoBackups = enabled
        prefs.edit().putBoolean("encrypt_auto_backups", enabled).apply()
    }

    fun updateBackupFolder(uri: Uri?, displayName: String) {
        backupTreeUri = uri?.toString().orEmpty()
        backupTreeName = displayName
        prefs.edit()
            .putString("backup_tree_uri", backupTreeUri)
            .putString("backup_tree_name", backupTreeName)
            .apply()
    }

    fun recordManualBackup(timestampMs: Long = System.currentTimeMillis()) {
        lastManualBackupMs = timestampMs
        lastBackupError = ""
        lastBackupErrorMs = 0L
        prefs.edit()
            .putLong("last_manual_backup_ms", timestampMs)
            .remove("last_backup_error")
            .putLong("last_backup_error_ms", 0L)
            .apply()
    }

    fun recordAutoBackup(timestampMs: Long = System.currentTimeMillis()) {
        lastAutoBackupMs = timestampMs
        lastBackupError = ""
        lastBackupErrorMs = 0L
        prefs.edit()
            .putLong("last_auto_backup_ms", timestampMs)
            .remove("last_backup_error")
            .putLong("last_backup_error_ms", 0L)
            .apply()
    }

    fun recordBackupError(message: String, timestampMs: Long = System.currentTimeMillis()) {
        lastBackupError = message.take(240)
        lastBackupErrorMs = timestampMs
        prefs.edit()
            .putString("last_backup_error", lastBackupError)
            .putLong("last_backup_error_ms", timestampMs)
            .apply()
    }

    fun isManualBackupOverdue(
        snapshot: Snapshot? = null,
        nowMs: Long = System.currentTimeMillis(),
        days: Int = 7
    ): Boolean {
        val hasData = BackupSafety.hasMeaningfulData(snapshot)
        if (snapshot != null) {
            val firstMs = BackupReminder.earliestDataTimestampMs(snapshot.records, snapshot.jobs)
            return BackupReminder.isManualBackupOverdue(lastManualBackupMs, firstMs, hasData, nowMs, days)
        }
        return lastManualBackupMs > 0L && (nowMs - lastManualBackupMs) >= days * 86_400_000L
    }
}
