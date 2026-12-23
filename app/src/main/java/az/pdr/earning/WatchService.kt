package az.pdr.earning

import android.app.AlarmManager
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
import android.os.SystemClock

private const val CHANNEL = "watch"
private const val ID = 1

class WatchService : Service() {
    private val thread = HandlerThread("watch")
    private lateinit var handler: Handler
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
        val source = intent?.getStringExtra("source") ?: "تشغيل"
        handler.post { update(source) }
        schedule()
        return START_STICKY
    }

    override fun onDestroy() {
        connectivity.unregisterNetworkCallback(callback)
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun update(source: String, skip: Network? = null) {
        val text = if (Probe.check(this, source, skip)) "على شبكة العمل" else "خارج العمل"
        getSystemService(NotificationManager::class.java).notify(ID, notification(text))
    }

    private fun notification(text: String) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_menu_compass)
        .setContentTitle(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        )
        .build()

    private fun schedule() {
        val wake = Intent(this, ProbeReceiver::class.java).setAction("poll")
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + 15 * 60_000L,
            PendingIntent.getBroadcast(this, 0, wake, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        )
    }

    companion object {
        fun start(c: Context, source: String) {
            try {
                c.startForegroundService(Intent(c, WatchService::class.java).putExtra("source", source))
            } catch (e: Exception) {
                Probe.note(c, "تعذر تشغيل الخدمة | $source")
            }
        }
    }
}

class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        WatchService.start(c, if (intent.action == "poll") "منبّه" else "تشغيل")
    }
}
