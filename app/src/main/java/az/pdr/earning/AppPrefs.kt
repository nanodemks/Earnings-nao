package az.pdr.earning

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AppPrefs(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Device-only UI preferences
    var themeMode by mutableStateOf(ThemeMode.fromKey(prefs.getString("theme", ThemeMode.SYSTEM.key)))
        private set

    var customFontName by mutableStateOf(CustomFontManager.loadDisplayName(appContext))
        private set

    var customFontFamily by mutableStateOf<FontFamily?>(CustomFontManager.loadFontFamily(appContext))
        private set

    var employerPhone by mutableStateOf(prefs.getString("employer_phone", "").orEmpty())
        private set

    // Non-device settings (synced with Room v3 `settings` table and included in backups)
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

    // Phase 9.6 customization
    var accentMode by mutableStateOf(AccentMode.fromKey(prefs.getString("accent_mode", AccentMode.WARM_PAPER.key)))
        private set

    var accentColorHex by mutableStateOf(
        AppColorPalette.parseHexColor(prefs.getString("accent_hex", AppColorPalette.DEFAULT_HEX))
            ?.let(AppColorPalette::formatHexColor)
            ?: AppColorPalette.DEFAULT_HEX
    )
        private set

    var fontScalePct by mutableIntStateOf(FontScaleUtils.clamp(prefs.getInt("font_scale_pct", FontScaleUtils.DEFAULT_PCT)))
        private set

    var motionLevel by mutableStateOf(MotionLevel.fromCode(prefs.getInt("motion_level", MotionLevel.FULL.code)))
        private set

    var hapticsEnabled by mutableStateOf(prefs.getBoolean("haptics_enabled", true))
        private set

    var iconFollowsColor by mutableStateOf(prefs.getBoolean("icon_follows_color", true))
        private set

    // Phase 9.6 feature toggles (hiding only, never deleting data)
    var featureItems by mutableStateOf(prefs.getBoolean("feature_items", true))
        private set

    var featureRemote by mutableStateOf(prefs.getBoolean("feature_remote", true))
        private set

    var featureCredit by mutableStateOf(prefs.getBoolean("feature_credit", true))
        private set

    var featureBreak by mutableStateOf(prefs.getBoolean("feature_break", true))
        private set

    var featureSearch by mutableStateOf(prefs.getBoolean("feature_search", true))
        private set

    var featureSwipeTabs by mutableStateOf(prefs.getBoolean("feature_swipe_tabs", true))
        private set

    // Phase 9.6 items settings
    var itemsSearchEnabled by mutableStateOf(prefs.getBoolean("items_search_enabled", true))
        private set

    var itemsSuggestionsEnabled by mutableStateOf(prefs.getBoolean("items_suggestions_enabled", true))
        private set

    var itemsSuggestionsLimit by mutableIntStateOf(
        SuggestionLimitUtils.clamp(prefs.getInt("items_suggestions_limit", SuggestionLimitUtils.DEFAULT))
    )
        private set

    var itemsLastPriceHint by mutableStateOf(prefs.getBoolean("items_last_price_hint", true))
        private set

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

    fun activeIconIndex(): Int =
        AppColorPalette.resolveIconIndex(accentMode, accentColorHex, iconFollowsColor)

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

        accentMode = AccentMode.fromKey(s.accentMode)
        accentColorHex = AppColorPalette.parseHexColor(s.accentColorHex)
            ?.let(AppColorPalette::formatHexColor)
            ?: AppColorPalette.DEFAULT_HEX
        fontScalePct = FontScaleUtils.clamp(s.fontScalePct)
        motionLevel = MotionLevel.fromCode(s.motionLevel)
        hapticsEnabled = s.hapticsEnabled
        iconFollowsColor = s.iconFollowsColor

        featureItems = s.featureItems
        featureRemote = s.featureRemote
        featureCredit = s.featureCredit
        featureBreak = s.featureBreak
        featureSearch = s.featureSearch
        featureSwipeTabs = s.featureSwipeTabs

        itemsSearchEnabled = s.itemsSearchEnabled
        itemsSuggestionsEnabled = s.itemsSuggestionsEnabled
        itemsSuggestionsLimit = SuggestionLimitUtils.clamp(s.itemsSuggestionsLimit)
        itemsLastPriceHint = s.itemsLastPriceHint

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
            .putString("accent_mode", accentMode.key)
            .putString("accent_hex", accentColorHex)
            .putInt("font_scale_pct", fontScalePct)
            .putInt("motion_level", motionLevel.code)
            .putBoolean("haptics_enabled", hapticsEnabled)
            .putBoolean("icon_follows_color", iconFollowsColor)
            .putBoolean("feature_items", featureItems)
            .putBoolean("feature_remote", featureRemote)
            .putBoolean("feature_credit", featureCredit)
            .putBoolean("feature_break", featureBreak)
            .putBoolean("feature_search", featureSearch)
            .putBoolean("feature_swipe_tabs", featureSwipeTabs)
            .putBoolean("items_search_enabled", itemsSearchEnabled)
            .putBoolean("items_suggestions_enabled", itemsSuggestionsEnabled)
            .putInt("items_suggestions_limit", itemsSuggestionsLimit)
            .putBoolean("items_last_price_hint", itemsLastPriceHint)
            .apply()
    }

    private val syncMutex = Mutex()

    private fun syncToDb(transform: (SettingsData) -> SettingsData) {
        ioScope.launch {
            syncMutex.withLock {
                runCatching { EarningRepository.get(appContext).updateSettings(transform) }
                    .onFailure { ErrorLog.record(appContext, "SettingsSync", it) }
            }
        }
    }

    fun updateTheme(mode: ThemeMode) {
        themeMode = mode
        prefs.edit().putString("theme", mode.key).apply()
    }

    fun updateEmployerPhone(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            employerPhone = ""
            prefs.edit().remove("employer_phone").apply()
            return true
        }
        val normalized = ShareFormatter.normalizeWhatsAppPhone(trimmed) ?: return false
        employerPhone = "+$normalized"
        prefs.edit().putString("employer_phone", employerPhone).apply()
        return true
    }

    fun updateAccent(mode: AccentMode, hex: String = accentColorHex) {
        val cleanHex = AppColorPalette.parseHexColor(hex)?.let(AppColorPalette::formatHexColor)
            ?: AppColorPalette.DEFAULT_HEX
        accentMode = mode
        accentColorHex = cleanHex
        prefs.edit()
            .putString("accent_mode", mode.key)
            .putString("accent_hex", cleanHex)
            .apply()
        syncToDb { it.copy(accentMode = mode.key, accentColorHex = cleanHex) }
    }

    fun updateFontScale(pct: Int) {
        val clamped = FontScaleUtils.clamp(pct)
        fontScalePct = clamped
        prefs.edit().putInt("font_scale_pct", clamped).apply()
        syncToDb { it.copy(fontScalePct = clamped) }
    }

    fun updateMotionLevel(level: MotionLevel) {
        motionLevel = level
        prefs.edit().putInt("motion_level", level.code).apply()
        syncToDb { it.copy(motionLevel = level.code) }
    }

    fun updateHapticsEnabled(enabled: Boolean) {
        hapticsEnabled = enabled
        prefs.edit().putBoolean("haptics_enabled", enabled).apply()
        syncToDb { it.copy(hapticsEnabled = enabled) }
    }

    fun updateIconFollowsColor(enabled: Boolean) {
        iconFollowsColor = enabled
        prefs.edit().putBoolean("icon_follows_color", enabled).apply()
        syncToDb { it.copy(iconFollowsColor = enabled) }
    }

    fun importCustomFont(uri: Uri): Result<String> {
        val result = CustomFontManager.importFont(appContext, uri)
        result.onSuccess { name ->
            customFontName = name
            customFontFamily = CustomFontManager.loadFontFamily(appContext)
        }
        return result
    }

    fun clearCustomFont() {
        CustomFontManager.clearFont(appContext)
        customFontName = ""
        customFontFamily = null
    }

    fun updateFeatureItems(enabled: Boolean) {
        featureItems = enabled
        prefs.edit().putBoolean("feature_items", enabled).apply()
        syncToDb { it.copy(featureItems = enabled) }
    }

    fun updateFeatureRemote(enabled: Boolean) {
        featureRemote = enabled
        prefs.edit().putBoolean("feature_remote", enabled).apply()
        syncToDb { it.copy(featureRemote = enabled) }
    }

    fun updateFeatureCredit(enabled: Boolean) {
        featureCredit = enabled
        prefs.edit().putBoolean("feature_credit", enabled).apply()
        syncToDb { it.copy(featureCredit = enabled) }
    }

    fun updateFeatureBreak(enabled: Boolean) {
        featureBreak = enabled
        prefs.edit().putBoolean("feature_break", enabled).apply()
        syncToDb { it.copy(featureBreak = enabled) }
    }

    fun updateFeatureSearch(enabled: Boolean) {
        featureSearch = enabled
        prefs.edit().putBoolean("feature_search", enabled).apply()
        syncToDb { it.copy(featureSearch = enabled) }
    }

    fun updateFeatureSwipeTabs(enabled: Boolean) {
        featureSwipeTabs = enabled
        prefs.edit().putBoolean("feature_swipe_tabs", enabled).apply()
        syncToDb { it.copy(featureSwipeTabs = enabled) }
    }

    fun updateItemsSearchEnabled(enabled: Boolean) {
        itemsSearchEnabled = enabled
        prefs.edit().putBoolean("items_search_enabled", enabled).apply()
        syncToDb { it.copy(itemsSearchEnabled = enabled) }
    }

    fun updateItemsSuggestionsEnabled(enabled: Boolean) {
        itemsSuggestionsEnabled = enabled
        prefs.edit().putBoolean("items_suggestions_enabled", enabled).apply()
        syncToDb { it.copy(itemsSuggestionsEnabled = enabled) }
    }

    fun updateItemsSuggestionsLimit(limit: Int) {
        val clamped = SuggestionLimitUtils.clamp(limit)
        itemsSuggestionsLimit = clamped
        prefs.edit().putInt("items_suggestions_limit", clamped).apply()
        syncToDb { it.copy(itemsSuggestionsLimit = clamped) }
    }

    fun updateItemsLastPriceHint(enabled: Boolean) {
        itemsLastPriceHint = enabled
        prefs.edit().putBoolean("items_last_price_hint", enabled).apply()
        syncToDb { it.copy(itemsLastPriceHint = enabled) }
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
        ErrorLog.recordMessage(appContext, "Backup", lastBackupError)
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

    fun enabledFeaturesCount(): Int =
        listOf(featureItems, featureRemote, featureCredit, featureBreak, featureSearch, featureSwipeTabs).count { it }
}
