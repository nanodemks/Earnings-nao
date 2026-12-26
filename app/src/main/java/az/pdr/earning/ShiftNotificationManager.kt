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
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object ShiftNotificationManager {
    private const val CHANNEL_ACTIVE = "shift_active"
    private const val CHANNEL_ALERT = "shift_alert"
    private const val NOTIF_ID_ACTIVE = 4101
    private const val NOTIF_ID_OVERDUE = 4102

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
                    "الوردية الجارية",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "يعرض عدّاد وقت العمل الصافي مع زر تسجيل الخروج."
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

    fun sync(context: Context, shift: Shift?, alertHours: Int) {
        val app = context.applicationContext
        val wp = WidgetPrefs(app)
        val cfg = wp.loadConfig()
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(app)

        if (shift == null) {
            wp.setNotifConfirmAtMs(0L)
            wp.setLastOverdueAlertShiftKey("")
            nm.cancel(NOTIF_ID_ACTIVE)
            nm.cancel(NOTIF_ID_OVERDUE)
            cancelPendingIntent(app, ACTION_OVERDUE_ALARM, REQ_OVERDUE)
            cancelPendingIntent(app, ACTION_NOTIF_CONFIRM_TIMEOUT, REQ_TIMEOUT)
            return
        }

        val nowMs = System.currentTimeMillis()
        val shiftKey = "${shift.date}_${shift.start}"
        val confirming = WidgetLogic.isNotifConfirming(wp.notifConfirmAtMs(), nowMs)
        if (!confirming && wp.notifConfirmAtMs() != 0L) {
            wp.setNotifConfirmAtMs(0L)
        }

        if (cfg.liveNotificationEnabled && hasPermission(app)) {
            nm.notify(NOTIF_ID_ACTIVE, buildActiveNotification(app, wp, shift, nowMs, confirming))
        } else {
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

    private fun buildActiveNotification(
        context: Context,
        wp: WidgetPrefs,
        shift: Shift,
        nowMs: Long,
        confirming: Boolean
    ): Notification {
        val onBreak = shift.breakAt > 0L
        val netText = WidgetLogic.formatNetDuration(shift, nowMs)
        val accentArgb = AppColorPalette.parseHexColor(wp.loadCache().accentHex) ?: Color.parseColor("#2C6E69")

        val title = when {
            confirming -> "تأكيد تسجيل الخروج؟"
            onBreak -> "استراحة جارية · صافي $netText"
            else -> "الوردية جارية · دخلت ${shift.start}"
        }
        val text = when {
            confirming -> "اضغط «تأكيد الخروج» لإنهاء الوردية وحفظها (${netText})."
            onBreak -> "بدأ العمل عند ${shift.start} — العدّاد متوقف مؤقتاً."
            else -> "عدّاد وقت العمل الصافي"
        }

        val builder = Notification.Builder(context, CHANNEL_ACTIVE)
            .setSmallIcon(R.drawable.ic_notif_shift)
            .setColor(accentArgb)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STOPWATCH)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppPendingIntent(context))

        if (!onBreak && !confirming) {
            val baseWallMs = nowMs - (shift.netMins(nowMs).coerceAtLeast(0) * 60_000L)
            builder.setShowWhen(true)
            builder.setWhen(baseWallMs)
            builder.setUsesChronometer(true)
        } else {
            builder.setShowWhen(false)
            builder.setUsesChronometer(false)
        }

        if (confirming) {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "تأكيد الخروج",
                    broadcastPendingIntent(context, wp, ACTION_NOTIF_CONFIRM_OUT, REQ_CONFIRM)
                ).build()
            )
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "إلغاء",
                    broadcastPendingIntent(context, wp, ACTION_NOTIF_CANCEL_OUT, REQ_CANCEL)
                ).build()
            )
        } else {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "خروج",
                    broadcastPendingIntent(context, wp, ACTION_NOTIF_ARM_OUT, REQ_ARM)
                ).build()
            )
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
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext
        val wp = WidgetPrefs(app)
        if (!wp.isTokenValid(intent.getStringExtra(ShiftNotificationManager.EXTRA_TOKEN))) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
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
                            repo.putRecord(record)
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
            } catch (e: Exception) {
                ErrorLog.record(app, "notification:$action", e)
            } finally {
                pending.finish()
            }
        }
    }
}
