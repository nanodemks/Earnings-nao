package az.pdr.earning

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder

private const val CHANNEL = "watch"
private const val ID = 1

class WatchService : Service() {
    private val thread = HandlerThread("watch")
    private lateinit var handler: Handler
    private var shown: String? = null
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = update("اتصال")
        override fun onLost(network: Network) = update("انقطاع", network)
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "تتبع الواي فاي", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(ID, notification("جارٍ الفحص"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        thread.start()
        handler = Handler(thread.looper)
        Probe.note(this, "بدأت الخدمة")
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(request, callback, handler)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Probe.isTrackingEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val source = intent?.getStringExtra("source") ?: "تشغيل"
        handler.post { update(source) }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { connectivity.unregisterNetworkCallback(callback) }
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun update(source: String, skip: Network? = null) {
        if (!Probe.isTrackingEnabled(this)) {
            stopSelf()
            return
        }
        val text = if (Probe.check(this, source, skip)) "على شبكة العمل" else "خارج العمل"
        if (text == shown) return
        shown = text
        getSystemService(NotificationManager::class.java).notify(ID, notification(text))
    }

    private fun notification(text: String) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notif_shift)
        .setContentTitle(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    companion object {
        fun start(c: Context, source: String) {
            if (!Probe.isTrackingEnabled(c)) {
                stop(c)
                return
            }
            try {
                c.startForegroundService(Intent(c, WatchService::class.java).putExtra("source", source))
            } catch (e: Exception) {
                Probe.note(c, "تعذر تشغيل الخدمة | $source")
            }
        }

        fun stop(c: Context) {
            runCatching { c.stopService(Intent(c, WatchService::class.java)) }
        }
    }
}

class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Probe.closeOpenAtBoot(c)
            Probe.recordStart(c)
        }
        if (Probe.isTrackingEnabled(c)) {
            WatchService.start(c, "تشغيل")
        }
        WidgetUpdater.syncFromRoom(c)
    }
}
