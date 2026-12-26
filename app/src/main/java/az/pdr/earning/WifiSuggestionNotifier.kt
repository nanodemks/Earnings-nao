package az.pdr.earning

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object WifiSuggestionNotifier {
    private const val CHANNEL_SUGGEST = "wifi_suggest"
    private const val NOTIF_ID_SUGGEST = 4301

    const val ACTION_OPEN_SUGGESTIONS = "az.pdr.earning.OPEN_WIFI_SUGGESTIONS"
    const val ACTION_ADD_FROM_NOTIF = "az.pdr.earning.WIFI_SUG_ADD"
    const val ACTION_SKIP_FROM_NOTIF = "az.pdr.earning.WIFI_SUG_SKIP"
    const val EXTRA_TOKEN = "tok"
    const val EXTRA_DATE = "date"
    const val EXTRA_START_MS = "start_ms"
    const val EXTRA_END_MS = "end_ms"
    const val EXTRA_KEYS = "keys"

    private const val REQ_OPEN = 4400
    private const val REQ_ADD = 4401
    private const val REQ_SKIP = 4402

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_SUGGEST) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_SUGGEST,
                    "اقتراحات الواي فاي",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "اقتراح واحد عند انتهاء فترة وجودك على شبكة العمل لإضافتها للسجل بضغطة واحدة."
                }
            )
        }
    }

    fun maybeNotify(context: Context, nowMs: Long = System.currentTimeMillis()) {
        if (!Probe.isTrackingEnabled(context)) return
        if (!ShiftNotificationManager.hasPermission(context)) return
        val workIds = Probe.workIds(context)
        if (workIds.isEmpty()) return

        val sessions = Probe.sessions(context, nowMs)
        val done = Probe.doneKeys(context)
        val skipped = Probe.skippedKeys(context)
        val suggestions = WifiLogic.buildSuggestions(
            sessions = sessions,
            workIds = workIds,
            existingWorkDates = emptySet(),
            doneKeys = done,
            skippedKeys = skipped,
            nowMs = nowMs
        )
        val latest = suggestions.firstOrNull()?.sessions?.lastOrNull() ?: return
        val key = latest.keys.joinToString(",")
        if (key == Probe.lastNotifiedSuggestionKey(context)) return

        val endMs = latest.endMs ?: return
        val date = WifiLogic.formatYmd(latest.startMs)
        val range = "${WifiLogic.formatHm(latest.startMs)} – ${WifiLogic.formatHm(endMs)}"
        val dur = WifiLogic.formatDuration(latest.durationMins(nowMs))

        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val wp = WidgetPrefs(context)
        val accentArgb = AppColorPalette.parseHexColor(wp.loadCache().accentHex) ?: Color.parseColor("#2C6E69")

        val openPi = PendingIntent.getActivity(
            context,
            REQ_OPEN,
            Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_SUGGESTIONS
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val addPi = PendingIntent.getBroadcast(
            context,
            REQ_ADD,
            Intent(context, WifiSuggestionReceiver::class.java).apply {
                action = ACTION_ADD_FROM_NOTIF
                putExtra(EXTRA_TOKEN, wp.secretToken())
                putExtra(EXTRA_DATE, date)
                putExtra(EXTRA_START_MS, latest.startMs)
                putExtra(EXTRA_END_MS, endMs)
                putExtra(EXTRA_KEYS, key)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val skipPi = PendingIntent.getBroadcast(
            context,
            REQ_SKIP,
            Intent(context, WifiSuggestionReceiver::class.java).apply {
                action = ACTION_SKIP_FROM_NOTIF
                putExtra(EXTRA_TOKEN, wp.secretToken())
                putExtra(EXTRA_KEYS, key)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = Notification.Builder(context, CHANNEL_SUGGEST)
            .setSmallIcon(R.drawable.ic_notif_shift)
            .setColor(accentArgb)
            .setContentTitle("اقتراح سجل من الواي فاي")
            .setContentText("$range · $dur (${latest.networkLabel})")
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "إضافة للسجل", addPi).build())
            .addAction(Notification.Action.Builder(null, "تجاهل", skipPi).build())
            .build()

        Probe.setLastNotifiedSuggestionKey(context, key)
        nm.notify(NOTIF_ID_SUGGEST, notif)
    }

    fun dismiss(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID_SUGGEST)
    }
}

class WifiSuggestionReceiver : BroadcastReceiver() {
    companion object {
        private val actionMutex = kotlinx.coroutines.sync.Mutex()
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext
        val wp = WidgetPrefs(app)
        if (!wp.isTokenValid(intent.getStringExtra(WifiSuggestionNotifier.EXTRA_TOKEN))) return
        val keys = intent.getStringExtra(WifiSuggestionNotifier.EXTRA_KEYS)
            ?.split(",")
            ?.filter { it.isNotBlank() }
            .orEmpty()

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                actionMutex.lock()
                try {
                    when (action) {
                        WifiSuggestionNotifier.ACTION_ADD_FROM_NOTIF -> {
                            val date = intent.getStringExtra(WifiSuggestionNotifier.EXTRA_DATE).orEmpty()
                            val startMs = intent.getLongExtra(WifiSuggestionNotifier.EXTRA_START_MS, 0L)
                            val endMs = intent.getLongExtra(WifiSuggestionNotifier.EXTRA_END_MS, 0L)
                            val done = Probe.doneKeys(app)
                            val alreadyDone = keys.isNotEmpty() && keys.all { it in done }
                            if (!alreadyDone && date.isNotBlank() && startMs > 0L && endMs > startMs) {
                                val repo = EarningRepository.get(app)
                                val settings = repo.readSettings()
                                val snap = repo.loadSnapshot()
                                val rec = WifiLogic.recordFromSession(date, startMs, endMs, breakMins = 0, rate = settings.defaultRate)
                                val activeShift = repo.readActiveShift()
                                val overlap = snap?.let {
                                    Money.findOverlap(
                                        records = it.records,
                                        editN = null,
                                        date = rec.date,
                                        start = rec.startTime,
                                        end = rec.endTime,
                                        activeShift = activeShift,
                                        nowTime = WifiLogic.formatHm(System.currentTimeMillis())
                                    )
                                }
                                if (rec.mins >= 1.0 && overlap == null) {
                                    repo.putRecord(rec)
                                    DropboxSyncManager.markLocalDirtyAndScheduleUpload(app)
                                    WidgetUpdater.syncFromRoomBlocking(app)
                                }
                                Probe.markDone(app, keys)
                            }
                            WifiSuggestionNotifier.dismiss(app)
                        }

                        WifiSuggestionNotifier.ACTION_SKIP_FROM_NOTIF -> {
                            Probe.markSkipped(app, keys)
                            WifiSuggestionNotifier.dismiss(app)
                        }
                    }
                } finally {
                    actionMutex.unlock()
                }
            } catch (e: Exception) {
                ErrorLog.record(app, "wifi_suggest:$action", e)
            } finally {
                pending.finish()
            }
        }
    }
}
