package az.pdr.earning

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

const val NO_NAME = "—"

data class Print(val base: String, val v6: String) {
    fun save() = "$base#$v6"
    fun matches(saved: String): Boolean {
        val s = saved.substringAfter('#')
        return saved.substringBefore('#') == base && (s.isEmpty() || v6.isEmpty() || s == v6)
    }
}

object Probe {
    private fun prefs(c: Context) = c.getSharedPreferences("probe", Context.MODE_PRIVATE)
    private fun set(c: Context, key: String): Set<String> = prefs(c).getStringSet(key, emptySet()) ?: emptySet()
    fun log(c: Context): String = prefs(c).getString("log", "") ?: ""
    fun count(c: Context) = set(c, "names").size.coerceAtLeast(set(c, "works").size)

    fun isWork(c: Context, name: String, p: Print?): Boolean = when {
        p == null -> false
        name != NO_NAME -> name in set(c, "names")
        else -> set(c, "works").any { p.matches(it) }
    }

    fun addWork(c: Context, name: String, p: Print) {
        val edit = prefs(c).edit().putStringSet("works", set(c, "works") + p.save())
        if (name != NO_NAME) edit.putStringSet("names", set(c, "names") + name)
        edit.apply()
    }

    fun forgetWorks(c: Context) = prefs(c).edit().remove("works").remove("names").remove("state").apply()

    fun read(c: Context, skip: Network? = null): Print? {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        for (n in cm.allNetworks) {
            if (n == skip) continue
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

    fun ssid(): String = try {
        val process = ProcessBuilder("su", "-c", "cmd wifi status").redirectErrorStream(true).start()
        if (process.waitFor(4, TimeUnit.SECONDS)) {
            val out = process.inputStream.bufferedReader().readText()
            Regex("Wifi is connected to \"(.*?)\"").find(out)?.groupValues?.get(1) ?: NO_NAME
        } else {
            process.destroy()
            NO_NAME
        }
    } catch (e: Exception) {
        NO_NAME
    }

    private fun now() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun note(c: Context, text: String) {
        val all = (listOf("${now()} | $text") + log(c).lines()).filter { it.isNotBlank() }.take(300)
        prefs(c).edit().putString("log", all.joinToString("\n")).apply()
    }

    @Synchronized
    fun check(c: Context, source: String, skip: Network? = null): Boolean {
        val p = read(c, skip)
        val name = if (p == null) NO_NAME else ssid()
        val atWork = isWork(c, name, p)
        val id = if (name != NO_NAME) name else p?.base
        val state = if (p == null) "none" else if (atWork) "work|$id" else "other|$id"
        val old = prefs(c).getString("state", "") ?: ""
        if (state == old) return atWork
        val wasWork = old.startsWith("work|")
        val event = when {
            atWork && !wasWork -> "دخول العمل"
            !atWork && wasWork -> "خروج من العمل"
            p == null -> "انقطع الواي فاي"
            else -> "تغيرت الشبكة"
        }
        note(c, "$event | $source | $name | ${p?.save() ?: ""}")
        prefs(c).edit().putString("state", state).apply()
        return atWork
    }
}
