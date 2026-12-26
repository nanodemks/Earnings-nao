package az.pdr.earning

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Icon
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

enum class WidgetGlyphKind { PLAY, STOP, CHECK, PLUS }

object WidgetIcons {
    fun render(kind: WidgetGlyphKind, style: WidgetIconStyle, colorArgb: Int, sizePx: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val s = sizePx.toFloat()
        val cx = s / 2f
        val cy = s / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorArgb
            this.style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorArgb
            this.style = Paint.Style.STROKE
            strokeWidth = s * 0.085f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        if (style == WidgetIconStyle.ROUNDED) {
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(38, Color.red(colorArgb), Color.green(colorArgb), Color.blue(colorArgb))
                this.style = Paint.Style.FILL
            }
            cv.drawCircle(cx, cy, s * 0.46f, badgePaint)
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, Color.red(colorArgb), Color.green(colorArgb), Color.blue(colorArgb))
                this.style = Paint.Style.STROKE
                strokeWidth = s * 0.04f
            }
            cv.drawCircle(cx, cy, s * 0.44f, ringPaint)
        }

        val scale = if (style == WidgetIconStyle.ROUNDED) 0.54f else 0.72f
        val half = (s * scale) / 2f

        when (kind) {
            WidgetGlyphKind.PLAY -> {
                val p = Path().apply {
                    moveTo(cx - half * 0.55f, cy - half * 0.78f)
                    lineTo(cx + half * 0.80f, cy)
                    lineTo(cx - half * 0.55f, cy + half * 0.78f)
                    close()
                }
                if (style == WidgetIconStyle.OUTLINE) cv.drawPath(p, strokePaint) else cv.drawPath(p, fillPaint)
            }

            WidgetGlyphKind.STOP -> {
                val inset = half * 0.65f
                val r = s * 0.06f
                if (style == WidgetIconStyle.OUTLINE) {
                    cv.drawRoundRect(cx - inset, cy - inset, cx + inset, cy + inset, r, r, strokePaint)
                } else {
                    cv.drawRoundRect(cx - inset, cy - inset, cx + inset, cy + inset, r, r, fillPaint)
                }
            }

            WidgetGlyphKind.CHECK -> {
                val p = Path().apply {
                    moveTo(cx - half * 0.75f, cy + half * 0.02f)
                    lineTo(cx - half * 0.18f, cy + half * 0.58f)
                    lineTo(cx + half * 0.78f, cy - half * 0.52f)
                }
                val checkPaint = Paint(strokePaint).apply {
                    strokeWidth = if (style == WidgetIconStyle.SOLID) s * 0.115f else s * 0.09f
                }
                cv.drawPath(p, checkPaint)
            }

            WidgetGlyphKind.PLUS -> {
                val arm = half * 0.76f
                val plusPaint = Paint(strokePaint).apply {
                    strokeWidth = if (style == WidgetIconStyle.SOLID) s * 0.115f else s * 0.09f
                }
                cv.drawLine(cx - arm, cy, cx + arm, cy, plusPaint)
                cv.drawLine(cx, cy - arm, cx, cy + arm, plusPaint)
            }
        }
        return bmp
    }
}

object WidgetColors {
    fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun bgDrawable(style: WidgetBgStyle): Int = when (style) {
        WidgetBgStyle.AUTO -> R.drawable.wg_bg_auto
        WidgetBgStyle.GLASS -> R.drawable.wg_bg_glass
        WidgetBgStyle.NONE -> R.drawable.wg_bg_none
        WidgetBgStyle.DARK -> R.drawable.wg_bg_dark
    }

    fun fgArgb(context: Context, style: WidgetFgStyle, bg: WidgetBgStyle): Int = when (style) {
        WidgetFgStyle.WHITE -> Color.WHITE
        WidgetFgStyle.BLACK -> Color.parseColor("#1A1714")
        WidgetFgStyle.AUTO -> when (bg) {
            WidgetBgStyle.DARK, WidgetBgStyle.GLASS -> Color.parseColor("#F5EFE6")
            WidgetBgStyle.NONE -> if (isSystemDark(context)) Color.WHITE else Color.parseColor("#1A1714")
            WidgetBgStyle.AUTO -> context.getColor(R.color.wg_fg_auto)
        }
    }

    fun subFgArgb(context: Context, fg: Int): Int =
        Color.argb(185, Color.red(fg), Color.green(fg), Color.blue(fg))

    fun accentArgb(context: Context, cache: WidgetSnapshotCache): Int {
        val parsed = AppColorPalette.parseHexColor(cache.accentHex)
        if (parsed != null) return parsed
        return context.getColor(R.color.wg_accent_default)
    }

    fun activeTintArgb(context: Context, cache: WidgetSnapshotCache, armed: Boolean): Int {
        val accent = accentArgb(context, cache)
        return if (armed) accent else Color.argb(235, 0xB8, 0x3A, 0x32)
    }

    fun bestTextOn(bgArgb: Int): Int = AppColorPalette.bestOnColor(bgArgb)
}

object WidgetUpdater {
    const val ACTION_TOGGLE = "az.pdr.earning.WIDGET_TOGGLE"
    const val ACTION_ARM_REVERT = "az.pdr.earning.WIDGET_ARM_REVERT"
    const val EXTRA_TOKEN = "tok"

    private const val REQ_TOGGLE = 5101
    private const val REQ_REVERT = 5102
    private const val REQ_OPEN_APP = 5103
    private const val REQ_OPEN_ITEM = 5104

    fun refreshAll(context: Context) {
        val app = context.applicationContext
        val mgr = AppWidgetManager.getInstance(app) ?: return
        val wp = WidgetPrefs(app)
        val cfg = wp.loadConfig()
        val cache = wp.loadCache()
        val nowMs = System.currentTimeMillis()
        val armed = WidgetLogic.isArmed(wp.armedAtMs(), nowMs)
        if (!armed && wp.armedAtMs() != 0L) wp.setArmedAtMs(0L)

        mgr.getAppWidgetIds(ComponentName(app, WorkWidgetProvider::class.java)).forEach { id ->
            mgr.updateAppWidget(id, buildWorkViews(app, wp, cfg, cache, armed))
        }
        mgr.getAppWidgetIds(ComponentName(app, TotalWidgetProvider::class.java)).forEach { id ->
            mgr.updateAppWidget(id, buildTotalViews(app, cfg, cache))
        }
        mgr.getAppWidgetIds(ComponentName(app, ItemWidgetProvider::class.java)).forEach { id ->
            mgr.updateAppWidget(id, buildItemViews(app, cfg, cache))
        }
        mgr.getAppWidgetIds(ComponentName(app, ComboWidgetProvider::class.java)).forEach { id ->
            mgr.updateAppWidget(id, buildComboViews(app, wp, cfg, cache, armed))
        }
    }

    fun syncFromRoom(context: Context) {
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { syncFromRoomBlocking(app) }
        }
    }

    suspend fun syncFromRoomBlocking(context: Context) {
        val app = context.applicationContext
        val repo = EarningRepository.get(app)
        val shift = repo.readActiveShift()
        val settings = repo.readSettings()
        val snap = repo.loadSnapshot()
        val dueCents = snap?.let { Backup.summarize(it).due } ?: 0L
        val wp = WidgetPrefs(app)
        wp.saveCache(
            WidgetSnapshotCache(
                open = shift != null,
                shiftDate = shift?.date.orEmpty(),
                shiftStart = shift?.start.orEmpty(),
                shiftBreakMins = shift?.brk ?: 0.0,
                shiftBreakAt = shift?.breakAt ?: 0L,
                dueCents = dueCents,
                currency = settings.currency.ifBlank { "DH" },
                defaultRate = settings.defaultRate.coerceIn(1, 10_000),
                hideDueAmount = settings.hideDueAmount,
                featureItems = settings.featureItems,
                alertHours = settings.alertHours.coerceIn(8, 24),
                accentHex = settings.accentColorHex,
                accentMode = settings.accentMode
            )
        )
        refreshAll(app)
        ShiftNotificationManager.sync(app, shift, settings.alertHours)
        AppShortcutsManager.publish(app, settings.featureItems, settings.accentColorHex)
        WorkTileService.requestUpdate(app)
    }

    fun scheduleArmRevert(context: Context, wp: WidgetPrefs) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_REVERT,
            Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_ARM_REVERT
                putExtra(EXTRA_TOKEN, wp.secretToken())
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + WidgetLogic.ARM_TIMEOUT_MS + 300L
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
    }

    fun cancelArmRevert(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_REVERT,
            Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_ARM_REVERT
            },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) am.cancel(pi)
    }

    private fun togglePi(context: Context, wp: WidgetPrefs): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQ_TOGGLE,
            Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_TOGGLE
                putExtra(EXTRA_TOKEN, wp.secretToken())
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun openAppPi(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun openItemPi(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQ_OPEN_ITEM,
            Intent(context, MainActivity::class.java).apply {
                action = ShortcutKind.NEW_ITEM.action
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun buildWorkViews(
        context: Context,
        wp: WidgetPrefs,
        cfg: WidgetConfig,
        cache: WidgetSnapshotCache,
        armed: Boolean
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_work)
        val enabled = cfg.workEnabled
        val open = cache.open
        val bgRes = WidgetColors.bgDrawable(cfg.bgStyle)
        rv.setInt(R.id.wg_work_root, "setBackgroundResource", bgRes)

        if (!enabled) {
            val disabledColor = Color.parseColor("#8A837A")
            rv.setViewVisibility(R.id.wg_work_icon, View.GONE)
            rv.setViewVisibility(R.id.wg_work_label, View.VISIBLE)
            rv.setViewVisibility(R.id.wg_work_sub, View.GONE)
            rv.setTextViewText(R.id.wg_work_label, "معطّل")
            rv.setTextColor(R.id.wg_work_label, disabledColor)
            rv.setColorStateList(R.id.wg_work_inner, "setBackgroundTintList", null)
            rv.setInt(R.id.wg_work_inner, "setBackgroundColor", Color.TRANSPARENT)
            rv.setOnClickPendingIntent(R.id.wg_work_root, openAppPi(context))
            return rv
        }

        val isHot = armed || open
        val tintBg = if (isHot) WidgetColors.activeTintArgb(context, cache, armed) else Color.TRANSPARENT
        val fg = if (isHot) WidgetColors.bestTextOn(tintBg) else WidgetColors.fgArgb(context, cfg.fgStyle, cfg.bgStyle)
        val subFg = WidgetColors.subFgArgb(context, fg)
        val glyphKind = when {
            armed -> WidgetGlyphKind.CHECK
            open -> WidgetGlyphKind.STOP
            else -> WidgetGlyphKind.PLAY
        }

        if (isHot) {
            rv.setInt(R.id.wg_work_inner, "setBackgroundResource", R.drawable.wg_bg_tintable)
            rv.setColorStateList(R.id.wg_work_inner, "setBackgroundTintList", ColorStateList.valueOf(tintBg))
        } else {
            rv.setColorStateList(R.id.wg_work_inner, "setBackgroundTintList", null)
            rv.setInt(R.id.wg_work_inner, "setBackgroundColor", Color.TRANSPARENT)
        }

        rv.setViewVisibility(R.id.wg_work_icon, View.VISIBLE)
        rv.setImageViewBitmap(R.id.wg_work_icon, WidgetIcons.render(glyphKind, cfg.iconStyle, fg))
        rv.setTextViewText(R.id.wg_work_label, WidgetLogic.resolveActionLabel(open, armed, true))
        rv.setTextColor(R.id.wg_work_label, fg)
        rv.setViewVisibility(R.id.wg_work_label, if (cfg.showLabels) View.VISIBLE else View.GONE)

        if (open && !armed && cfg.showLabels && cache.shiftStart.isNotBlank()) {
            rv.setTextViewText(R.id.wg_work_sub, "دخلت ${cache.shiftStart}")
            rv.setTextColor(R.id.wg_work_sub, subFg)
            rv.setViewVisibility(R.id.wg_work_sub, View.VISIBLE)
        } else {
            rv.setViewVisibility(R.id.wg_work_sub, View.GONE)
        }

        rv.setOnClickPendingIntent(R.id.wg_work_root, togglePi(context, wp))
        return rv
    }

    private fun buildTotalViews(
        context: Context,
        cfg: WidgetConfig,
        cache: WidgetSnapshotCache
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_total)
        rv.setInt(R.id.wg_total_root, "setBackgroundResource", WidgetColors.bgDrawable(cfg.bgStyle))
        val fg = WidgetColors.fgArgb(context, cfg.fgStyle, cfg.bgStyle)
        val subFg = WidgetColors.subFgArgb(context, fg)

        if (!cfg.totalEnabled) {
            rv.setTextViewText(R.id.wg_total_title, "ودجت المجموع")
            rv.setTextColor(R.id.wg_total_title, subFg)
            rv.setTextViewText(R.id.wg_total_value, "معطّل")
            rv.setTextColor(R.id.wg_total_value, Color.parseColor("#8A837A"))
            rv.setViewVisibility(R.id.wg_total_status, View.GONE)
        } else {
            rv.setTextViewText(R.id.wg_total_title, "المستحق الآن")
            rv.setTextColor(R.id.wg_total_title, subFg)
            rv.setTextViewText(R.id.wg_total_value, WidgetLogic.formatDueText(cache.dueCents, cache.currency, cache.hideDueAmount))
            rv.setTextColor(R.id.wg_total_value, fg)
            if (cache.open && cache.shiftStart.isNotBlank()) {
                rv.setTextViewText(R.id.wg_total_status, "وردية جارية منذ ${cache.shiftStart}")
                rv.setTextColor(R.id.wg_total_status, WidgetColors.accentArgb(context, cache))
                rv.setViewVisibility(R.id.wg_total_status, View.VISIBLE)
            } else {
                rv.setViewVisibility(R.id.wg_total_status, View.GONE)
            }
        }
        rv.setOnClickPendingIntent(R.id.wg_total_root, openAppPi(context))
        return rv
    }

    private fun buildItemViews(
        context: Context,
        cfg: WidgetConfig,
        cache: WidgetSnapshotCache
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_item)
        rv.setInt(R.id.wg_item_root, "setBackgroundResource", WidgetColors.bgDrawable(cfg.bgStyle))
        val fg = if (cache.featureItems) WidgetColors.fgArgb(context, cfg.fgStyle, cfg.bgStyle) else Color.parseColor("#8A837A")
        rv.setImageViewBitmap(R.id.wg_item_icon, WidgetIcons.render(WidgetGlyphKind.PLUS, cfg.iconStyle, fg))
        rv.setTextViewText(R.id.wg_item_label, if (cache.featureItems) "عنصر جديد" else "معطّل")
        rv.setTextColor(R.id.wg_item_label, fg)
        rv.setViewVisibility(R.id.wg_item_label, if (cfg.showLabels) View.VISIBLE else View.GONE)
        rv.setOnClickPendingIntent(R.id.wg_item_root, if (cache.featureItems) openItemPi(context) else openAppPi(context))
        return rv
    }

    private fun buildComboViews(
        context: Context,
        wp: WidgetPrefs,
        cfg: WidgetConfig,
        cache: WidgetSnapshotCache,
        armed: Boolean
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_combo)
        rv.setInt(R.id.wg_combo_root, "setBackgroundResource", WidgetColors.bgDrawable(cfg.bgStyle))
        val baseFg = WidgetColors.fgArgb(context, cfg.fgStyle, cfg.bgStyle)
        val divColor = Color.argb(65, Color.red(baseFg), Color.green(baseFg), Color.blue(baseFg))
        rv.setInt(R.id.wg_combo_divider, "setBackgroundColor", divColor)

        // Work half
        if (!cfg.workEnabled) {
            val disabledColor = Color.parseColor("#8A837A")
            rv.setViewVisibility(R.id.wg_combo_work_icon, View.GONE)
            rv.setViewVisibility(R.id.wg_combo_work_label, View.VISIBLE)
            rv.setTextViewText(R.id.wg_combo_work_label, "معطّل")
            rv.setTextColor(R.id.wg_combo_work_label, disabledColor)
            rv.setColorStateList(R.id.wg_combo_work, "setBackgroundTintList", null)
            rv.setInt(R.id.wg_combo_work, "setBackgroundColor", Color.TRANSPARENT)
            rv.setOnClickPendingIntent(R.id.wg_combo_work, openAppPi(context))
        } else {
            val isHot = armed || cache.open
            val tintBg = if (isHot) WidgetColors.activeTintArgb(context, cache, armed) else Color.TRANSPARENT
            val fg = if (isHot) WidgetColors.bestTextOn(tintBg) else baseFg
            val glyphKind = when {
                armed -> WidgetGlyphKind.CHECK
                cache.open -> WidgetGlyphKind.STOP
                else -> WidgetGlyphKind.PLAY
            }
            if (isHot) {
                rv.setInt(R.id.wg_combo_work, "setBackgroundResource", R.drawable.wg_bg_tintable)
                rv.setColorStateList(R.id.wg_combo_work, "setBackgroundTintList", ColorStateList.valueOf(tintBg))
            } else {
                rv.setColorStateList(R.id.wg_combo_work, "setBackgroundTintList", null)
                rv.setInt(R.id.wg_combo_work, "setBackgroundColor", Color.TRANSPARENT)
            }
            rv.setViewVisibility(R.id.wg_combo_work_icon, View.VISIBLE)
            rv.setImageViewBitmap(R.id.wg_combo_work_icon, WidgetIcons.render(glyphKind, cfg.iconStyle, fg))
            rv.setTextViewText(R.id.wg_combo_work_label, WidgetLogic.resolveShortLabel(cache.open, armed, true))
            rv.setTextColor(R.id.wg_combo_work_label, fg)
            rv.setViewVisibility(R.id.wg_combo_work_label, if (cfg.showLabels) View.VISIBLE else View.GONE)
            rv.setOnClickPendingIntent(R.id.wg_combo_work, togglePi(context, wp))
        }

        // Item half
        val itemFg = if (cache.featureItems) baseFg else Color.parseColor("#8A837A")
        rv.setImageViewBitmap(R.id.wg_combo_item_icon, WidgetIcons.render(WidgetGlyphKind.PLUS, cfg.iconStyle, itemFg))
        rv.setTextViewText(R.id.wg_combo_item_label, if (cache.featureItems) "عنصر جديد" else "معطّل")
        rv.setTextColor(R.id.wg_combo_item_label, itemFg)
        rv.setViewVisibility(R.id.wg_combo_item_label, if (cfg.showLabels) View.VISIBLE else View.GONE)
        rv.setOnClickPendingIntent(R.id.wg_combo_item, if (cache.featureItems) openItemPi(context) else openAppPi(context))
        return rv
    }
}

class WidgetActionReceiver : BroadcastReceiver() {
    companion object {
        private val actionMutex = kotlinx.coroutines.sync.Mutex()
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext
        val wp = WidgetPrefs(app)
        if (!wp.isTokenValid(intent.getStringExtra(WidgetUpdater.EXTRA_TOKEN))) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (action) {
                    WidgetUpdater.ACTION_ARM_REVERT -> {
                        val armedAt = wp.armedAtMs()
                        if (armedAt > 0L && !WidgetLogic.isArmed(armedAt, System.currentTimeMillis())) {
                            wp.setArmedAtMs(0L)
                        }
                        WidgetUpdater.refreshAll(app)
                    }

                    WidgetUpdater.ACTION_TOGGLE -> actionMutex.lock().let {
                        try {
                            if (!wp.loadConfig().workEnabled) {
                                WidgetUpdater.refreshAll(app)
                                return@let
                            }
                            val nowMs = System.currentTimeMillis()
                            val armedAt = wp.armedAtMs()
                            if (WidgetLogic.isArmed(armedAt, nowMs)) {
                                wp.setArmedAtMs(0L)
                                WidgetUpdater.cancelArmRevert(app)
                                val repo = EarningRepository.get(app)
                                val shift = repo.readActiveShift()
                                val settings = repo.readSettings()
                                if (shift == null) {
                                    repo.saveActiveShift(WidgetLogic.newShift(nowMs))
                                } else {
                                    val record = WidgetLogic.computeCheckoutRecord(shift, nowMs, settings.defaultRate)
                                    if (record.mins >= 1.0) {
                                        repo.putRecord(record)
                                        DropboxSyncManager.markLocalDirtyAndScheduleUpload(app)
                                    }
                                    repo.saveActiveShift(null)
                                }
                                WidgetUpdater.syncFromRoomBlocking(app)
                            } else {
                                wp.setArmedAtMs(nowMs)
                                WidgetUpdater.scheduleArmRevert(app, wp)
                                WidgetUpdater.refreshAll(app)
                            }
                        } finally {
                            actionMutex.unlock()
                        }
                    }
                }
            } catch (e: Exception) {
                ErrorLog.record(app, "widget:$action", e)
            } finally {
                pending.finish()
            }
        }
    }
}

class WorkWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.syncFromRoom(context)
    }
}

class TotalWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.syncFromRoom(context)
    }
}

class ItemWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.syncFromRoom(context)
    }
}

class ComboWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.syncFromRoom(context)
    }
}

object AppShortcutsManager {
    fun publish(context: Context, featureItemsEnabled: Boolean, accentHex: String = AppColorPalette.DEFAULT_HEX) {
        runCatching {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return
            val accent = AppColorPalette.parseHexColor(accentHex) ?: Color.parseColor("#2C6E69")
            val items = ShortcutKind.visibleShortcuts(featureItemsEnabled).mapIndexed { rank, kind ->
                val bg = when (kind) {
                    ShortcutKind.CLOCK_IN -> Color.parseColor("#2E7D32")
                    ShortcutKind.CLOCK_OUT -> Color.parseColor("#C62828")
                    ShortcutKind.NEW_ITEM -> accent
                }
                val glyph = when (kind) {
                    ShortcutKind.CLOCK_IN -> WidgetGlyphKind.PLAY
                    ShortcutKind.CLOCK_OUT -> WidgetGlyphKind.STOP
                    ShortcutKind.NEW_ITEM -> WidgetGlyphKind.PLUS
                }
                val intent = Intent(kind.action).apply {
                    setClass(context, MainActivity::class.java)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                ShortcutInfo.Builder(context, kind.id)
                    .setShortLabel(kind.shortLabel)
                    .setLongLabel(kind.longLabel)
                    .setIcon(shortcutIcon(glyph, bg))
                    .setRank(rank)
                    .setIntent(intent)
                    .build()
            }
            sm.setDynamicShortcuts(items)
        }
    }

    fun captureIntent(context: Context, intent: Intent?) {
        val kind = ShortcutKind.fromAction(intent?.action) ?: return
        WidgetPrefs(context).setPendingShortcut(kind.key)
        intent?.action = Intent.ACTION_MAIN
    }

    private fun shortcutIcon(glyph: WidgetGlyphKind, bgColor: Int): Icon {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        cv.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        val fg = AppColorPalette.bestOnColor(bgColor)
        val iconBmp = WidgetIcons.render(glyph, WidgetIconStyle.SOLID, fg, 112)
        val offset = (size - iconBmp.width) / 2f
        cv.drawBitmap(iconBmp, offset, offset, null)
        return Icon.createWithBitmap(bmp)
    }
}
