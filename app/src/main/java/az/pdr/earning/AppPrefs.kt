package az.pdr.earning

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
}
