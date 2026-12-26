package az.pdr.earning

import android.app.NotificationManager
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
        ShiftNotificationManager.ensureChannels(this)
        val initialShift = WidgetPrefs(this).loadCache().toShiftOrNull()
        val initialWifi = Probe.statusText(this).ifEmpty { "جارٍ الفحص" }
        startForeground(
            ShiftNotificationManager.NOTIF_ID_ACTIVE,
            ShiftNotificationManager.buildUnifiedNotification(this, initialShift, initialWifi),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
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
        if (!Probe.isTrackingEnabled(this)) {
            val cache = WidgetPrefs(this).loadCache()
            if (cache.toShiftOrNull() == null) {
                getSystemService(NotificationManager::class.java)?.cancel(ShiftNotificationManager.NOTIF_ID_ACTIVE)
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun update(source: String, skip: Network? = null) {
        if (!Probe.isTrackingEnabled(this)) {
            stopSelf()
            return
        }
        val wifiText = if (Probe.check(this, source, skip)) "على شبكة العمل" else "خارج العمل"
        val cache = WidgetPrefs(this).loadCache()
        val shift = cache.toShiftOrNull()
        val key = "$wifiText|${shift?.date}_${shift?.start}|${shift?.breakAt}"
        if (key == shown) return
        shown = key
        ShiftNotificationManager.sync(this, shift, cache.alertHours, wifiText)
    }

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
