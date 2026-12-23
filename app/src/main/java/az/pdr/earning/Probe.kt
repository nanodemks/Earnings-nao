package az.pdr.earning

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import java.net.Inet4Address
import java.net.Inet6Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** base: ما يحدد الشبكة. v6: عنوان الراوتر المحلي إن وجد. */
data class Print(val base: String, val v6: String) {
    fun save() = "$base#$v6"
    fun matches(saved: String): Boolean {
        val b = saved.substringBefore('#')
        val s = saved.substringAfter('#')
        return b == base && (s.isEmpty() || v6.isEmpty() || s == v6)
    }
}

object Probe {
    private fun prefs(c: Context) = c.getSharedPreferences("probe", Context.MODE_PRIVATE)
    fun log(c: Context): String = prefs(c).getString("log", "") ?: ""
    fun works(c: Context): Set<String> = prefs(c).getStringSet("works", emptySet()) ?: emptySet()
    fun addWork(c: Context, p: Print) = prefs(c).edit().putStringSet("works", works(c) + p.save()).apply()
    fun forgetWorks(c: Context) = prefs(c).edit().remove("works").remove("state").apply()

    fun read(c: Context): Print? {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val lp = cm.getLinkProperties(n) ?: continue
            val gates = lp.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }
            val gw = gates.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress ?: continue
            val v6 = gates.filterIsInstance<Inet6Address>().firstOrNull()?.hostAddress ?: ""
            val dns = lp.dnsServers.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.sorted()
            val len = lp.linkAddresses.firstOrNull { it.address is Inet4Address }?.prefixLength
            val base = "gw=$gw/$len dns=${dns.joinToString(",")} dhcp=${lp.dhcpServerAddress?.hostAddress} domain=${lp.domains}"
            return Print(base, v6)
        }
        return null
    }

    /** اسم الشبكة عبر root، للمقارنة فقط */
    fun ssid(): String = try {
        val p = ProcessBuilder("su", "-c", "cmd wifi status").redirectErrorStream(true).start()
        if (p.waitFor(4, TimeUnit.SECONDS)) {
            val out = p.inputStream.bufferedReader().readText()
            Regex("Wifi is connected to \"(.*?)\"").find(out)?.groupValues?.get(1) ?: "—"
        } else {
            p.destroy()
            "—"
        }
    } catch (e: Exception) {
        "—"
    }

    /** يكتب في السجل عند تغير الحالة فقط */
    @Synchronized
    fun check(c: Context, source: String) {
        val p = read(c)
        val atWork = p != null && works(c).any { p.matches(it) }
        val state = when {
            p == null -> "لا واي فاي"
            atWork -> "عمل|${p.base}"
            else -> "أخرى|${p.base}"
        }
        val old = prefs(c).getString("state", "") ?: ""
        if (state == old) return
        val wasWork = old.startsWith("عمل|")
        val event = when {
            atWork && !wasWork -> "دخول العمل"
            !atWork && wasWork -> "خروج من العمل"
            p == null -> "انقطع الواي فاي"
            else -> "شبكة أخرى"
        }
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        val name = if (p == null) "—" else ssid()
        val line = "$time | $event | $source | $name | ${p?.save() ?: ""}"
        val all = (listOf(line) + log(c).lines()).filter { it.isNotBlank() }.take(300)
        prefs(c).edit().putString("state", state).putString("log", all.joinToString("\n")).apply()
    }

    private fun pending(c: Context, action: String, flag: Int) = PendingIntent.getBroadcast(
        c, 0, Intent(c, ProbeReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or flag
    )

    fun schedule(c: Context) {
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + 15 * 60_000L,
            pending(c, "poll", PendingIntent.FLAG_IMMUTABLE)
        )
    }

    fun arm(c: Context) {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val wake = pending(c, "wifi", PendingIntent.FLAG_MUTABLE)
        try {
            cm.unregisterNetworkCallback(wake)
            cm.registerNetworkCallback(request, wake)
        } catch (e: Exception) {
        }
        schedule(c)
    }
}

class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val result = goAsync()
        thread {
            try {
                when (intent.action) {
                    "wifi" -> Probe.check(c, "اتصال")
                    "poll" -> {
                        Probe.check(c, "منبّه")
                        Probe.schedule(c)
                    }
                    Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                        Probe.arm(c)
                        Probe.check(c, "تشغيل")
                    }
                }
            } finally {
                result.finish()
            }
        }
    }
}
