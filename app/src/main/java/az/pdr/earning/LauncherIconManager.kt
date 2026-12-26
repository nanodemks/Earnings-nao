package az.pdr.earning

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Switches the adaptive Wahaj launcher icon between pre-generated activity-aliases (.Ic_b0 .. .Ic_b11).
 * Uses DONT_KILL_APP and skips redundant calls when the desired alias is already active.
 */
object LauncherIconManager {
    private const val PREF_NAME = "app_prefs"
    private const val PREF_ACTIVE_ICON = "active_launcher_icon_idx"
    private val aliasNames = (0..11).map { "az.pdr.earning.Ic_b$it" }

    fun applyIconIndex(context: Context, targetIndex: Int) {
        val safeIdx = targetIndex.coerceIn(0, 11)
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (prefs.getInt(PREF_ACTIVE_ICON, -1) == safeIdx) return

        val pm = appContext.packageManager
        val pkg = appContext.packageName
        runCatching {
            // Enable the target first so the app is never without a launcher entry
            val targetName = ComponentName(pkg, aliasNames[safeIdx])
            pm.setComponentEnabledSetting(
                targetName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            aliasNames.forEachIndexed { idx, className ->
                if (idx != safeIdx) {
                    val comp = ComponentName(pkg, className)
                    if (pm.getComponentEnabledSetting(comp) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                        pm.setComponentEnabledSetting(
                            comp,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    }
                }
            }
            prefs.edit().putInt(PREF_ACTIVE_ICON, safeIdx).apply()
        }.onFailure {
            ErrorLog.record(appContext, "LauncherIcon", it)
        }
    }
}
