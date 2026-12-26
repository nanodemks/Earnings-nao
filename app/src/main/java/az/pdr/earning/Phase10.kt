package az.pdr.earning

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

enum class WidgetBgStyle(val code: Int, val label: String) {
    AUTO(0, "تلقائي"),
    GLASS(1, "شفاف"),
    NONE(2, "بلا خلفية"),
    DARK(3, "داكن");

    companion object {
        fun fromCode(code: Int): WidgetBgStyle = entries.firstOrNull { it.code == code } ?: AUTO
    }
}

enum class WidgetFgStyle(val code: Int, val label: String) {
    AUTO(0, "تلقائي"),
    WHITE(1, "أبيض"),
    BLACK(2, "أسود");

    companion object {
        fun fromCode(code: Int): WidgetFgStyle = entries.firstOrNull { it.code == code } ?: AUTO
    }
}

enum class WidgetIconStyle(val code: Int, val label: String) {
    OUTLINE(0, "مفرّغ"),
    SOLID(1, "صلب"),
    ROUNDED(2, "دائري");

    companion object {
        fun fromCode(code: Int): WidgetIconStyle = entries.firstOrNull { it.code == code } ?: OUTLINE
    }
}

data class WidgetConfig(
    val workEnabled: Boolean = true,
    val totalEnabled: Boolean = true,
    val showLabels: Boolean = true,
    val bgStyle: WidgetBgStyle = WidgetBgStyle.AUTO,
    val fgStyle: WidgetFgStyle = WidgetFgStyle.AUTO,
    val iconStyle: WidgetIconStyle = WidgetIconStyle.OUTLINE,
    val liveNotificationEnabled: Boolean = true,
    val overdueAlertEnabled: Boolean = true
) {
    fun toLegacyJson(): JSONObject = JSONObject().apply {
        put("bg", bgStyle.code)
        put("fg", fgStyle.code)
        put("ic", iconStyle.code)
        put("label", showLabels)
        put("on", workEnabled)
        put("total", totalEnabled)
        put("liveNotif", liveNotificationEnabled)
        put("overdueAlert", overdueAlertEnabled)
    }

    companion object {
        fun fromLegacyJson(obj: JSONObject?, fallback: WidgetConfig = WidgetConfig()): WidgetConfig? {
            if (obj == null) return null
            val hasAny = obj.has("bg") || obj.has("fg") || obj.has("ic") ||
                obj.has("label") || obj.has("on") || obj.has("total") ||
                obj.has("liveNotif") || obj.has("overdueAlert")
            if (!hasAny) return null
            return fallback.copy(
                bgStyle = if (obj.has("bg")) WidgetBgStyle.fromCode(obj.optInt("bg", fallback.bgStyle.code)) else fallback.bgStyle,
                fgStyle = if (obj.has("fg")) WidgetFgStyle.fromCode(obj.optInt("fg", fallback.fgStyle.code)) else fallback.fgStyle,
                iconStyle = if (obj.has("ic")) WidgetIconStyle.fromCode(obj.optInt("ic", fallback.iconStyle.code)) else fallback.iconStyle,
                showLabels = if (obj.has("label")) obj.optBoolean("label", fallback.showLabels) else fallback.showLabels,
                workEnabled = if (obj.has("on")) obj.optBoolean("on", fallback.workEnabled) else fallback.workEnabled,
                totalEnabled = if (obj.has("total")) obj.optBoolean("total", fallback.totalEnabled) else fallback.totalEnabled,
                liveNotificationEnabled = if (obj.has("liveNotif")) obj.optBoolean("liveNotif", fallback.liveNotificationEnabled) else fallback.liveNotificationEnabled,
                overdueAlertEnabled = if (obj.has("overdueAlert")) obj.optBoolean("overdueAlert", fallback.overdueAlertEnabled) else fallback.overdueAlertEnabled
            )
        }

        fun parseFromBackupJson(plainJson: String, fallback: WidgetConfig = WidgetConfig()): WidgetConfig? {
            val root = runCatching { JSONObject(plainJson.removePrefix("\uFEFF")) }.getOrNull() ?: return null
            val prefs = root.optJSONObject("prefs") ?: return null
            return fromLegacyJson(prefs.optJSONObject("wg"), fallback)
        }

        fun injectIntoRootJson(root: JSONObject, config: WidgetConfig) {
            val prefs = root.optJSONObject("prefs") ?: JSONObject().also { root.put("prefs", it) }
            prefs.put("wg", config.toLegacyJson())
        }
    }
}

enum class ShortcutKind(val id: String, val action: String, val key: String, val shortLabel: String, val longLabel: String) {
    CLOCK_IN("sc_in", "az.pdr.earning.SC_IN", "in", "دخول", "تسجيل دخول العمل"),
    CLOCK_OUT("sc_out", "az.pdr.earning.SC_OUT", "out", "خروج", "تسجيل خروج العمل"),
    NEW_ITEM("sc_item", "az.pdr.earning.SC_ITEM", "item", "عنصر جديد", "إضافة عنصر عمل جديد");

    companion object {
        fun fromAction(action: String?): ShortcutKind? =
            if (action.isNullOrBlank()) null else entries.firstOrNull { it.action == action }

        fun visibleShortcuts(featureItemsEnabled: Boolean): List<ShortcutKind> =
            if (featureItemsEnabled) listOf(CLOCK_IN, CLOCK_OUT, NEW_ITEM)
            else listOf(CLOCK_IN, CLOCK_OUT)
    }
}

object WidgetLogic {
    const val ARM_TIMEOUT_MS = 30_000L
    const val NOTIF_CONFIRM_TIMEOUT_MS = 30_000L
    private val hmFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun isArmed(armedAtMs: Long, nowMs: Long): Boolean {
        if (armedAtMs <= 0L) return false
        val elapsed = nowMs - armedAtMs
        return elapsed in 0L..ARM_TIMEOUT_MS
    }

    fun isNotifConfirming(confirmAtMs: Long, nowMs: Long): Boolean = isArmed(confirmAtMs, nowMs)

    fun resolveActionLabel(open: Boolean, armed: Boolean, enabled: Boolean): String = when {
        !enabled -> "معطّل"
        armed && open -> "تأكيد الخروج"
        armed -> "تأكيد الدخول"
        open -> "خروج"
        else -> "دخول"
    }

    fun resolveShortLabel(open: Boolean, armed: Boolean, enabled: Boolean): String = when {
        !enabled -> "معطّل"
        armed -> "تأكيد"
        open -> "خروج"
        else -> "دخول"
    }

    fun formatDueText(dueCents: Long, currency: String, hideAmount: Boolean): String {
        if (hideAmount) return "••••"
        val cur = currency.ifBlank { "DH" }
        val num = Money.formatNum(dueCents)
        return "$num $cur"
    }

    fun formatNetDuration(shift: Shift, nowMs: Long): String {
        val mins = shift.netMins(nowMs).coerceAtLeast(0)
        val h = mins / 60
        val m = mins % 60
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun isOverdue(shift: Shift, nowMs: Long, alertHours: Int): Boolean {
        val thresholdMs = alertHours.coerceIn(8, 24) * 3_600_000L
        return (nowMs - shift.began()) >= thresholdMs
    }

    fun overdueTriggerMs(shift: Shift, alertHours: Int): Long =
        shift.began() + alertHours.coerceIn(8, 24) * 3_600_000L

    fun chronometerBase(shift: Shift, nowMs: Long, elapsedRealtimeMs: Long): Long {
        val netMs = shift.netMins(nowMs).coerceAtLeast(0) * 60_000L
        return elapsedRealtimeMs - netMs
    }

    fun computeCheckoutRecord(
        shift: Shift,
        nowMs: Long,
        rate: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): RecordRow {
        val safeRate = rate.coerceIn(1, 10_000)
        val endTimeObj = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalTime()
        val endStr = endTimeObj.format(hmFmt)
        val rawElapsedMins = maxOf(0L, (nowMs - shift.began()) / 60_000L).toDouble()
        val rawBreakMins = shift.breakMins(nowMs).coerceAtLeast(0.0)
        val safeBreakMins = if (rawBreakMins >= rawElapsedMins) 0.0 else rawBreakMins
        val netMins = maxOf(0.0, rawElapsedMins - safeBreakMins)
        val roundedBreak = kotlin.math.round(safeBreakMins * 10.0) / 10.0
        val roundedNetMins = kotlin.math.round(netMins * 10.0) / 10.0
        val cents = Money.cents((roundedNetMins / 60.0) * safeRate)
        return RecordRow(
            batch = 0L,
            oldId = nowMs,
            type = "work",
            date = shift.date,
            startTime = shift.start,
            endTime = endStr,
            brk = roundedBreak,
            mins = roundedNetMins,
            rate = safeRate,
            cents = cents,
            remote = false,
            note = "",
            deletedAt = 0L
        )
    }

    fun newShift(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Shift {
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        return Shift(
            date = zdt.toLocalDate().toString(),
            start = zdt.toLocalTime().format(hmFmt),
            brk = 0.0,
            breakAt = 0L
        )
    }
}

data class WidgetSnapshotCache(
    val open: Boolean = false,
    val shiftDate: String = "",
    val shiftStart: String = "",
    val shiftBreakMins: Double = 0.0,
    val shiftBreakAt: Long = 0L,
    val dueCents: Long = 0L,
    val currency: String = "DH",
    val defaultRate: Int = 10,
    val hideDueAmount: Boolean = false,
    val featureItems: Boolean = true,
    val alertHours: Int = 16,
    val accentHex: String = AppColorPalette.DEFAULT_HEX,
    val accentMode: String = AccentMode.WARM_PAPER.key
) {
    fun toShiftOrNull(): Shift? {
        if (!open || shiftDate.isBlank() || shiftStart.isBlank()) return null
        return runCatching {
            LocalDate.parse(shiftDate)
            LocalTime.parse(shiftStart)
            Shift(shiftDate, shiftStart, shiftBreakMins, shiftBreakAt)
        }.getOrNull()
    }
}

class WidgetPrefs(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): WidgetConfig = WidgetConfig(
        workEnabled = prefs.getBoolean(K_WORK_ON, true),
        totalEnabled = prefs.getBoolean(K_TOTAL_ON, true),
        showLabels = prefs.getBoolean(K_LABELS, true),
        bgStyle = WidgetBgStyle.fromCode(prefs.getInt(K_BG, WidgetBgStyle.AUTO.code)),
        fgStyle = WidgetFgStyle.fromCode(prefs.getInt(K_FG, WidgetFgStyle.AUTO.code)),
        iconStyle = WidgetIconStyle.fromCode(prefs.getInt(K_ICON, WidgetIconStyle.OUTLINE.code)),
        liveNotificationEnabled = prefs.getBoolean(K_LIVE_NOTIF, true),
        overdueAlertEnabled = prefs.getBoolean(K_OVERDUE_ALERT, true)
    )

    fun saveConfig(cfg: WidgetConfig) {
        prefs.edit()
            .putBoolean(K_WORK_ON, cfg.workEnabled)
            .putBoolean(K_TOTAL_ON, cfg.totalEnabled)
            .putBoolean(K_LABELS, cfg.showLabels)
            .putInt(K_BG, cfg.bgStyle.code)
            .putInt(K_FG, cfg.fgStyle.code)
            .putInt(K_ICON, cfg.iconStyle.code)
            .putBoolean(K_LIVE_NOTIF, cfg.liveNotificationEnabled)
            .putBoolean(K_OVERDUE_ALERT, cfg.overdueAlertEnabled)
            .apply()
    }

    fun loadCache(): WidgetSnapshotCache = WidgetSnapshotCache(
        open = prefs.getBoolean(K_OPEN, false),
        shiftDate = prefs.getString(K_SHIFT_DATE, "").orEmpty(),
        shiftStart = prefs.getString(K_SHIFT_START, "").orEmpty(),
        shiftBreakMins = prefs.getFloat(K_SHIFT_BRK, 0f).toDouble(),
        shiftBreakAt = prefs.getLong(K_SHIFT_BRK_AT, 0L),
        dueCents = prefs.getLong(K_DUE_CENTS, 0L),
        currency = prefs.getString(K_CURRENCY, "DH").orEmpty().ifBlank { "DH" },
        defaultRate = prefs.getInt(K_RATE, 10).coerceIn(1, 10_000),
        hideDueAmount = prefs.getBoolean(K_HIDE_DUE, false),
        featureItems = prefs.getBoolean(K_FEATURE_ITEMS, true),
        alertHours = prefs.getInt(K_ALERT_HOURS, 16).coerceIn(8, 24),
        accentHex = prefs.getString(K_ACCENT_HEX, AppColorPalette.DEFAULT_HEX).orEmpty().ifBlank { AppColorPalette.DEFAULT_HEX },
        accentMode = prefs.getString(K_ACCENT_MODE, AccentMode.WARM_PAPER.key).orEmpty().ifBlank { AccentMode.WARM_PAPER.key }
    )

    fun saveCache(cache: WidgetSnapshotCache) {
        prefs.edit()
            .putBoolean(K_OPEN, cache.open)
            .putString(K_SHIFT_DATE, cache.shiftDate)
            .putString(K_SHIFT_START, cache.shiftStart)
            .putFloat(K_SHIFT_BRK, cache.shiftBreakMins.toFloat())
            .putLong(K_SHIFT_BRK_AT, cache.shiftBreakAt)
            .putLong(K_DUE_CENTS, cache.dueCents)
            .putString(K_CURRENCY, cache.currency)
            .putInt(K_RATE, cache.defaultRate)
            .putBoolean(K_HIDE_DUE, cache.hideDueAmount)
            .putBoolean(K_FEATURE_ITEMS, cache.featureItems)
            .putInt(K_ALERT_HOURS, cache.alertHours)
            .putString(K_ACCENT_HEX, cache.accentHex)
            .putString(K_ACCENT_MODE, cache.accentMode)
            .apply()
    }

    fun armedAtMs(): Long = prefs.getLong(K_ARMED_AT, 0L)

    fun setArmedAtMs(ms: Long) {
        prefs.edit().putLong(K_ARMED_AT, ms).commit()
    }

    fun notifConfirmAtMs(): Long = prefs.getLong(K_NOTIF_CONFIRM_AT, 0L)

    fun setNotifConfirmAtMs(ms: Long) {
        prefs.edit().putLong(K_NOTIF_CONFIRM_AT, ms).commit()
    }

    fun tileArmedAtMs(): Long = prefs.getLong(K_TILE_ARMED_AT, 0L)

    fun tileArmedAction(): String = prefs.getString(K_TILE_ARMED_ACTION, "").orEmpty()

    fun setTileArmed(action: String, atMs: Long) {
        prefs.edit()
            .putString(K_TILE_ARMED_ACTION, action)
            .putLong(K_TILE_ARMED_AT, atMs)
            .commit()
    }

    fun clearTileArmed() {
        prefs.edit()
            .putString(K_TILE_ARMED_ACTION, "")
            .putLong(K_TILE_ARMED_AT, 0L)
            .commit()
    }

    fun lastOverdueAlertShiftKey(): String = prefs.getString(K_LAST_ALERT_SHIFT, "").orEmpty()

    fun setLastOverdueAlertShiftKey(key: String) {
        prefs.edit().putString(K_LAST_ALERT_SHIFT, key).apply()
    }

    fun secretToken(): String {
        val current = prefs.getString(K_SECRET_TOKEN, "").orEmpty()
        if (current.isNotBlank()) return current
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString(K_SECRET_TOKEN, fresh).commit()
        return fresh
    }

    fun isTokenValid(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        return secretToken() == token
    }

    fun setPendingShortcut(actionKey: String) {
        prefs.edit().putString(K_PENDING_SC, actionKey).commit()
    }

    fun consumePendingShortcut(): String {
        val v = prefs.getString(K_PENDING_SC, "").orEmpty()
        if (v.isNotEmpty()) prefs.edit().putString(K_PENDING_SC, "").commit()
        return v
    }

    fun peekPendingShortcut(): String = prefs.getString(K_PENDING_SC, "").orEmpty()

    companion object {
        private const val PREFS_NAME = "widget_prefs"
        private const val K_WORK_ON = "work_on"
        private const val K_TOTAL_ON = "total_on"
        private const val K_LABELS = "show_labels"
        private const val K_BG = "bg_style"
        private const val K_FG = "fg_style"
        private const val K_ICON = "icon_style"
        private const val K_LIVE_NOTIF = "live_notif"
        private const val K_OVERDUE_ALERT = "overdue_alert"

        private const val K_OPEN = "shift_open"
        private const val K_SHIFT_DATE = "shift_date"
        private const val K_SHIFT_START = "shift_start"
        private const val K_SHIFT_BRK = "shift_brk"
        private const val K_SHIFT_BRK_AT = "shift_brk_at"
        private const val K_DUE_CENTS = "due_cents"
        private const val K_CURRENCY = "currency"
        private const val K_RATE = "default_rate"
        private const val K_HIDE_DUE = "hide_due"
        private const val K_FEATURE_ITEMS = "feature_items"
        private const val K_ALERT_HOURS = "alert_hours"
        private const val K_ACCENT_HEX = "accent_hex"
        private const val K_ACCENT_MODE = "accent_mode"

        private const val K_ARMED_AT = "armed_at_ms"
        private const val K_NOTIF_CONFIRM_AT = "notif_confirm_at_ms"
        private const val K_TILE_ARMED_AT = "tile_armed_at_ms"
        private const val K_TILE_ARMED_ACTION = "tile_armed_action"
        private const val K_LAST_ALERT_SHIFT = "last_overdue_shift"
        private const val K_SECRET_TOKEN = "secret_token"
        private const val K_PENDING_SC = "pending_shortcut"
    }
}
