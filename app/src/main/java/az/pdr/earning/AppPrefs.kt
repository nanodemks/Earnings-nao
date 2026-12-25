package az.pdr.earning

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class AppPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    var themeMode by mutableStateOf(ThemeMode.fromKey(prefs.getString("theme", ThemeMode.SYSTEM.key)))
        private set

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

    var autoBackupEnabled by mutableStateOf(prefs.getBoolean("auto_backup_enabled", true))
        private set

    var lastManualBackupMs by mutableLongStateOf(prefs.getLong("last_manual_backup_ms", 0L))
        private set

    var lastAutoBackupMs by mutableLongStateOf(prefs.getLong("last_auto_backup_ms", 0L))
        private set

    private var hideCreditScopes by mutableStateOf(prefs.getStringSet("share_hide_credit", emptySet())?.toSet() ?: emptySet())

    fun updateTheme(mode: ThemeMode) {
        themeMode = mode
        prefs.edit().putString("theme", mode.key).apply()
    }

    fun updateAlertHours(hours: Int) {
        val clamped = hours.coerceIn(8, 24)
        alertHours = clamped
        prefs.edit().putInt("alert_hours", clamped).apply()
    }

    fun hideSuggestion(kind: TagKind, key: String) {
        if (kind == TagKind.DEVICE) {
            hiddenDevices = hiddenDevices + key
            prefs.edit().putStringSet("hidden_dev", hiddenDevices).apply()
        } else {
            hiddenProblems = hiddenProblems + key
            prefs.edit().putStringSet("hidden_pr", hiddenProblems).apply()
        }
    }

    fun resetHiddenSuggestions() {
        hiddenDevices = emptySet()
        hiddenProblems = emptySet()
        prefs.edit().remove("hidden_dev").remove("hidden_pr").apply()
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
    }

    fun toggleHideDueAmount() {
        hideDueAmount = !hideDueAmount
        prefs.edit().putBoolean("hide_due_amount", hideDueAmount).apply()
    }

    fun updateAutoBackupEnabled(enabled: Boolean) {
        autoBackupEnabled = enabled
        prefs.edit().putBoolean("auto_backup_enabled", enabled).apply()
    }

    fun recordManualBackup(timestampMs: Long = System.currentTimeMillis()) {
        lastManualBackupMs = timestampMs
        prefs.edit().putLong("last_manual_backup_ms", timestampMs).apply()
    }

    fun recordAutoBackup(timestampMs: Long = System.currentTimeMillis()) {
        lastAutoBackupMs = timestampMs
        prefs.edit().putLong("last_auto_backup_ms", timestampMs).apply()
    }

    fun isManualBackupOverdue(nowMs: Long = System.currentTimeMillis(), days: Int = 7): Boolean =
        lastManualBackupMs > 0L && (nowMs - lastManualBackupMs) >= days * 86_400_000L
}
