package az.pdr.earning

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

data class UnifiedNotificationContent(
    val title: String,
    val text: String,
    val usesChronometer: Boolean,
    val shortCriticalText: String?,
    val requestPromoted: Boolean,
    val showActions: Boolean
)

object ShiftNotificationLogic {
    fun buildContent(
        shift: Shift?,
        wifiStatus: String,
        nowMs: Long,
        confirming: Boolean,
        liveShiftEnabled: Boolean
    ): UnifiedNotificationContent {
        val cleanWifi = wifiStatus.trim()
        if (shift == null || !liveShiftEnabled) {
            return UnifiedNotificationContent(
                title = cleanWifi.ifEmpty { "جارٍ الفحص" },
                text = "تتبع شبكة العمل نشط",
                usesChronometer = false,
                shortCriticalText = null,
                requestPromoted = false,
                showActions = false
            )
        }

        val onBreak = shift.breakAt > 0L
        val netText = WidgetLogic.formatNetDuration(shift, nowMs)
        val wifiSuffix = if (cleanWifi.isNotEmpty()) " · $cleanWifi" else ""

        return when {
            confirming -> UnifiedNotificationContent(
                title = "تأكيد تسجيل الخروج؟",
                text = "اضغط «تأكيد الخروج» لإنهاء الوردية ($netText)$wifiSuffix",
                usesChronometer = false,
                shortCriticalText = "تأكيد؟",
                requestPromoted = true,
                showActions = true
            )
            onBreak -> UnifiedNotificationContent(
                title = "استراحة جارية · صافي $netText",
                text = "بدأ العمل ${shift.start}$wifiSuffix",
                usesChronometer = false,
                shortCriticalText = "استراحة",
                requestPromoted = true,
                showActions = true
            )
            else -> UnifiedNotificationContent(
                title = "الوردية جارية · دخلت ${shift.start}",
                text = if (cleanWifi.isNotEmpty()) "عدّاد وقت العمل الصافي · $cleanWifi" else "عدّاد وقت العمل الصافي",
                usesChronometer = true,
                shortCriticalText = null,
                requestPromoted = true,
                showActions = true
            )
        }
    }
}

object ShiftNotificationManager {
    const val CHANNEL_ACTIVE = "shift_active"
    private const val CHANNEL_ALERT = "shift_alert"
    const val NOTIF_ID_ACTIVE = 4101
    private const val NOTIF_ID_OVERDUE = 4102
    private const val LEGACY_WATCH_NOTIF_ID = 1

    const val ACTION_NOTIF_ARM_OUT = "az.pdr.earning.NOTIF_ARM_OUT"
    const val ACTION_NOTIF_CONFIRM_OUT = "az.pdr.earning.NOTIF_CONFIRM_OUT"
    const val ACTION_NOTIF_CANCEL_OUT = "az.pdr.earning.NOTIF_CANCEL_OUT"
    const val ACTION_NOTIF_CONFIRM_TIMEOUT = "az.pdr.earning.NOTIF_CONFIRM_TIMEOUT"
    const val ACTION_OVERDUE_ALARM = "az.pdr.earning.SHIFT_OVERDUE_ALARM"
    const val EXTRA_TOKEN = "tok"

    private const val REQ_CONTENT = 4200
    private const val REQ_ARM = 4201
    private const val REQ_CONFIRM = 4202
    private const val REQ_CANCEL = 4203
    private const val REQ_TIMEOUT = 4204
    private const val REQ_OVERDUE = 4205

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ACTIVE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ACTIVE,
                    "الوردية الجارية وتتبع الواي فاي",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "إشعار موحد يعرض حالة شبكة العمل وعدّاد الوردية مع زر تسجيل الخروج."
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_ALERT) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ALERT,
                    "تنبيه نسيان الخروج",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "ينبّهك عند تجاوز مدة الوردية المحددة دون تسجيل خروج."
                }
            )
        }
    }

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun canPostPromoted(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    fun openPromotionSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildUnifiedNotification(
        context: Context,
        shift: Shift?,
        wifiStatus: String = Probe.statusText(context),
        nowMs: Long = System.currentTimeMillis()
    ): Notification {
        val app = context.applicationContext
        ensureChannels(app)
        val wp = WidgetPrefs(app)
        val cfg = wp.loadConfig()
        val confirming = shift != null && WidgetLogic.isNotifConfirming(wp.notifConfirmAtMs(), nowMs)
        return buildUnifiedNotificationInternal(
            app = app,
            wp = wp,
            shift = shift,
            wifiStatus = wifiStatus,
            nowMs = nowMs,
            confirming = confirming,
            liveShiftEnabled = cfg.liveNotificationEnabled
        )
    }

    fun sync(context: Context, shift: Shift?, alertHours: Int, wifiStatus: String? = null) {
        val app = context.applicationContext
        val wp = WidgetPrefs(app)
        val cfg = wp.loadConfig()
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(app)
        nm.cancel(LEGACY_WATCH_NOTIF_ID)

        val nowMs = System.currentTimeMillis()
        val trackingOn = Probe.isTrackingEnabled(app)
        val effectiveWifi = wifiStatus ?: Probe.statusText(app)

        if (shift == null) {
            wp.setNotifConfirmAtMs(0L)
            wp.setLastOverdueAlertShiftKey("")
            nm.cancel(NOTIF_ID_OVERDUE)
            cancelPendingIntent(app, ACTION_OVERDUE_ALARM, REQ_OVERDUE)
            cancelPendingIntent(app, ACTION_NOTIF_CONFIRM_TIMEOUT, REQ_TIMEOUT)
            if (trackingOn && hasPermission(app)) {
                nm.notify(
                    NOTIF_ID_ACTIVE,
                    buildUnifiedNotificationInternal(
                        app = app,
                        wp = wp,
                        shift = null,
                        wifiStatus = effectiveWifi,
                        nowMs = nowMs,
                        confirming = false,
                        liveShiftEnabled = false
                    )
                )
            } else if (!trackingOn) {
                nm.cancel(NOTIF_ID_ACTIVE)
            }
            return
        }

        val shiftKey = "${shift.date}_${shift.start}"
        val confirming = WidgetLogic.isNotifConfirming(wp.notifConfirmAtMs(), nowMs)
        if (!confirming && wp.notifConfirmAtMs() != 0L) {
            wp.setNotifConfirmAtMs(0L)
        }

        val shouldShowUnified = (cfg.liveNotificationEnabled || trackingOn) && hasPermission(app)
        if (shouldShowUnified) {
            nm.notify(
                NOTIF_ID_ACTIVE,
                buildUnifiedNotificationInternal(
                    app = app,
                    wp = wp,
                    shift = shift,
                    wifiStatus = effectiveWifi,
                    nowMs = nowMs,
                    confirming = confirming,
                    liveShiftEnabled = cfg.liveNotificationEnabled
                )
            )
        } else if (!trackingOn) {
            nm.cancel(NOTIF_ID_ACTIVE)
        }

        if (cfg.overdueAlertEnabled && hasPermission(app)) {
            if (WidgetLogic.isOverdue(shift, nowMs, alertHours)) {
                if (wp.lastOverdueAlertShiftKey() != shiftKey) {
                    wp.setLastOverdueAlertShiftKey(shiftKey)
                    showOverdueNotification(app, shift, alertHours)
                }
                cancelPendingIntent(app, ACTION_OVERDUE_ALARM, REQ_OVERDUE)
            } else {
                nm.cancel(NOTIF_ID_OVERDUE)
                scheduleOverdueAlarm(app, wp, WidgetLogic.overdueTriggerMs(shift, alertHours))
            }
        } else {
            nm.cancel(NOTIF_ID_OVERDUE)
            cancelPendingIntent(app, ACTION_OVERDUE_ALARM, REQ_OVERDUE)
        }
    }

    fun showOverdueNotification(context: Context, shift: Shift, alertHours: Int) {
        if (!hasPermission(context)) return
        ensureChannels(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val contentPi = openAppPendingIntent(context)
        val notif = Notification.Builder(context, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_notif_shift)
            .setColor(AppColorPalette.parseHexColor(WidgetPrefs(context).loadCache().accentHex) ?: Color.parseColor("#2C6E69"))
            .setContentTitle("تذكير: وردية مفتوحة")
            .setContentText("مضى أكثر من $alertHours ساعة على الدخول (${shift.start}). تأكد من وقت الخروج.")
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPi)
            .build()
        nm.notify(NOTIF_ID_OVERDUE, notif)
    }

    fun scheduleConfirmTimeout(context: Context, wp: WidgetPrefs) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = broadcastPendingIntent(context, wp, ACTION_NOTIF_CONFIRM_TIMEOUT, REQ_TIMEOUT)
        val triggerAt = System.currentTimeMillis() + WidgetLogic.NOTIF_CONFIRM_TIMEOUT_MS + 250L
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
    }

    fun cancelConfirmTimeout(context: Context) {
        cancelPendingIntent(context, ACTION_NOTIF_CONFIRM_TIMEOUT, REQ_TIMEOUT)
    }

    private fun scheduleOverdueAlarm(context: Context, wp: WidgetPrefs, triggerAtMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = broadcastPendingIntent(context, wp, ACTION_OVERDUE_ALARM, REQ_OVERDUE)
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs.coerceAtLeast(System.currentTimeMillis() + 10_000L), pi)
        }
    }

    private fun buildUnifiedNotificationInternal(
        app: Context,
        wp: WidgetPrefs,
        shift: Shift?,
        wifiStatus: String,
        nowMs: Long,
        confirming: Boolean,
        liveShiftEnabled: Boolean
    ): Notification {
        val content = ShiftNotificationLogic.buildContent(
            shift = shift,
            wifiStatus = wifiStatus,
            nowMs = nowMs,
            confirming = confirming,
            liveShiftEnabled = liveShiftEnabled
        )
        val accentArgb = AppColorPalette.parseHexColor(wp.loadCache().accentHex) ?: Color.parseColor("#2C6E69")

        val builder = Notification.Builder(app, CHANNEL_ACTIVE)
            .setSmallIcon(R.drawable.ic_notif_shift)
            .setColor(accentArgb)
            .setColorized(false)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppPendingIntent(app))

        if (content.requestPromoted) {
            builder.setCategory(Notification.CATEGORY_STOPWATCH)
            builder.setRequestPromotedOngoing(true)
        } else {
            builder.setCategory(Notification.CATEGORY_SERVICE)
            builder.setRequestPromotedOngoing(false)
        }

        if (content.usesChronometer && shift != null) {
            val baseWallMs = nowMs - (shift.netMins(nowMs).coerceAtLeast(0) * 60_000L)
            builder.setShowWhen(true)
            builder.setWhen(baseWallMs)
            builder.setUsesChronometer(true)
        } else {
            builder.setShowWhen(false)
            builder.setUsesChronometer(false)
        }

        if (!content.shortCriticalText.isNullOrBlank()) {
            builder.setShortCriticalText(content.shortCriticalText)
        }

        if (content.showActions) {
            if (confirming) {
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        "تأكيد الخروج",
                        broadcastPendingIntent(app, wp, ACTION_NOTIF_CONFIRM_OUT, REQ_CONFIRM)
                    ).build()
                )
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        "إلغاء",
                        broadcastPendingIntent(app, wp, ACTION_NOTIF_CANCEL_OUT, REQ_CANCEL)
                    ).build()
                )
            } else {
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        "خروج",
                        broadcastPendingIntent(app, wp, ACTION_NOTIF_ARM_OUT, REQ_ARM)
                    ).build()
                )
            }
        }

        return builder.build()
    }

    private fun openAppPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQ_CONTENT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun broadcastPendingIntent(
        context: Context,
        wp: WidgetPrefs,
        action: String,
        reqCode: Int
    ): PendingIntent {
        val intent = Intent(context, ShiftNotificationReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_TOKEN, wp.secretToken())
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelPendingIntent(context: Context, action: String, reqCode: Int) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ShiftNotificationReceiver::class.java).apply {
            this.action = action
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) am.cancel(pi)
    }
}

class ShiftNotificationReceiver : BroadcastReceiver() {
    companion object {
        private val actionMutex = kotlinx.coroutines.sync.Mutex()
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext
        val wp = WidgetPrefs(app)
        if (!wp.isTokenValid(intent.getStringExtra(ShiftNotificationManager.EXTRA_TOKEN))) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                actionMutex.lock()
                try {
                    val repo = EarningRepository.get(app)
                    val shift = repo.readActiveShift()
                    val settings = repo.readSettings()
                    when (action) {
                        ShiftNotificationManager.ACTION_NOTIF_ARM_OUT -> {
                            if (shift != null) {
                                wp.setNotifConfirmAtMs(System.currentTimeMillis())
                                ShiftNotificationManager.scheduleConfirmTimeout(app, wp)
                                ShiftNotificationManager.sync(app, shift, settings.alertHours)
                            }
                        }

                        ShiftNotificationManager.ACTION_NOTIF_CANCEL_OUT,
                        ShiftNotificationManager.ACTION_NOTIF_CONFIRM_TIMEOUT -> {
                            wp.setNotifConfirmAtMs(0L)
                            ShiftNotificationManager.cancelConfirmTimeout(app)
                            ShiftNotificationManager.sync(app, shift, settings.alertHours)
                        }

                        ShiftNotificationManager.ACTION_NOTIF_CONFIRM_OUT -> {
                            wp.setNotifConfirmAtMs(0L)
                            ShiftNotificationManager.cancelConfirmTimeout(app)
                            if (shift != null) {
                                val record = WidgetLogic.computeCheckoutRecord(shift, System.currentTimeMillis(), settings.defaultRate)
                                if (record.mins >= 1.0) {
                                    repo.putRecord(record)
                                    DropboxSyncManager.markLocalDirtyAndScheduleUpload(app)
                                }
                                repo.saveActiveShift(null)
                            }
                            WidgetUpdater.syncFromRoom(app)
                        }

                        ShiftNotificationManager.ACTION_OVERDUE_ALARM -> {
                            if (shift != null && wp.loadConfig().overdueAlertEnabled) {
                                val shiftKey = "${shift.date}_${shift.start}"
                                if (wp.lastOverdueAlertShiftKey() != shiftKey &&
                                    WidgetLogic.isOverdue(shift, System.currentTimeMillis(), settings.alertHours)
                                ) {
                                    wp.setLastOverdueAlertShiftKey(shiftKey)
                                    ShiftNotificationManager.showOverdueNotification(app, shift, settings.alertHours)
                                }
                            }
                        }
                    }
                } finally {
                    actionMutex.unlock()
                }
            } catch (e: Exception) {
                ErrorLog.record(app, "notification:$action", e)
            } finally {
                pending.finish()
            }
        }
    }
}
