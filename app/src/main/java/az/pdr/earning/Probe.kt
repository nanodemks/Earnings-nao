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
    private const val K_TRACKING_ON = "tracking_on"
    private const val K_USE_ROOT = "use_root"
    private const val K_NETWORKS = "work_networks_json"
    private const val K_EVENTS = "wifi_events_json"
    private const val K_DONE_KEYS = "wf_done_keys"
    private const val K_SKIP_KEYS = "wf_skip_keys"
    private const val K_LAST_NOTIF_KEY = "wf_last_notif_key"
    private const val K_OPEN_EVT_ID = "wf_open_event_id"
    private const val K_ASKED_IN = "wf_asked_in"
    private const val K_ASKED_OUT = "wf_asked_out"
    private const val K_LAST_CB_T = "wf_cb_t"
    private const val K_LAST_CB_SRC = "wf_cb_n"
    private const val K_LAST_START_T = "wf_start_t"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("probe", Context.MODE_PRIVATE)
    private fun legacySet(c: Context, key: String): Set<String> = prefs(c).getStringSet(key, emptySet()) ?: emptySet()

    fun isTrackingEnabled(c: Context): Boolean = prefs(c).getBoolean(K_TRACKING_ON, true)

    fun setTrackingEnabled(c: Context, enabled: Boolean) {
        prefs(c).edit().putBoolean(K_TRACKING_ON, enabled).apply()
    }

    fun isRootEnabled(c: Context): Boolean = prefs(c).getBoolean(K_USE_ROOT, true)

    fun setRootEnabled(c: Context, enabled: Boolean) {
        prefs(c).edit().putBoolean(K_USE_ROOT, enabled).apply()
    }

    fun log(c: Context): String = prefs(c).getString("log", "") ?: ""

    fun lastCheckTime(c: Context): Long = prefs(c).getLong("last_check_t", 0L)

    fun lastCallbackTime(c: Context): Long = prefs(c).getLong(K_LAST_CB_T, 0L)

    fun lastCallbackSource(c: Context): String = prefs(c).getString(K_LAST_CB_SRC, "").orEmpty()

    fun lastStartTime(c: Context): Long = prefs(c).getLong(K_LAST_START_T, 0L)

    fun recordStart(c: Context) {
        prefs(c).edit().putLong(K_LAST_START_T, System.currentTimeMillis()).apply()
    }

    fun statusText(c: Context): String {
        if (!isTrackingEnabled(c)) return ""
        val s = prefs(c).getString("state", "").orEmpty()
        return when {
            s.startsWith("work|") -> "على شبكة العمل"
            s.isEmpty() -> "جارٍ الفحص"
            else -> "خارج العمل"
        }
    }

    fun workNetworks(c: Context): List<SavedWorkNetwork> {
        migrateLegacyNetworksIfNeeded(c)
        return WifiLogic.decodeNetworks(prefs(c).getString(K_NETWORKS, "").orEmpty())
    }

    fun workIds(c: Context): Set<String> {
        val list = workNetworks(c).map { it.id }.toMutableSet()
        list.addAll(legacySet(c, "names"))
        list.addAll(legacySet(c, "works"))
        return list
    }

    fun count(c: Context): Int = workNetworks(c).size

    private fun migrateLegacyNetworksIfNeeded(c: Context) {
        val p = prefs(c)
        if (p.contains(K_NETWORKS)) return
        val names = legacySet(c, "names")
        val works = legacySet(c, "works")
        val migrated = buildList {
            names.forEach { n ->
                if (n.isNotBlank() && n != NO_NAME) {
                    add(SavedWorkNetwork(id = n, label = n, isName = true))
                }
            }
            if (isEmpty()) {
                works.forEachIndexed { idx, fp ->
                    if (fp.isNotBlank()) {
                        add(SavedWorkNetwork(id = fp, label = "بصمة شبكة ${idx + 1}", isName = false))
                    }
                }
            }
        }.take(WifiLogic.MAX_WORK_NETWORKS)
        p.edit().putString(K_NETWORKS, WifiLogic.encodeNetworks(migrated)).apply()
    }

    fun isWork(c: Context, name: String, p: Print?): Boolean {
        if (p == null) return false
        val ids = workIds(c)
        if (name != NO_NAME && name.isNotBlank() && name in ids) return true
        val fp = p.save()
        return ids.any { saved ->
            saved == fp || (saved.contains('#') && p.matches(saved))
        }
    }

    fun addWork(c: Context, name: String, p: Print): Boolean {
        val current = workNetworks(c).toMutableList()
        val hasName = name != NO_NAME && name.isNotBlank()
        val primaryId = if (hasName) name.trim() else p.save()
        if (current.any { it.id == primaryId }) return true
        if (current.size >= WifiLogic.MAX_WORK_NETWORKS) return false

        val label = if (hasName) name.trim() else "بصمة راوتر ${p.base.substringAfter("gw=").substringBefore("/")}"
        current += SavedWorkNetwork(id = primaryId, label = label, isName = hasName, addedAtMs = System.currentTimeMillis())

        val edit = prefs(c).edit()
            .putString(K_NETWORKS, WifiLogic.encodeNetworks(current))
        if (hasName) {
            edit.putStringSet("names", legacySet(c, "names") + name.trim())
        } else {
            edit.putStringSet("works", legacySet(c, "works") + p.save())
        }
        edit.apply()
        return true
    }

    fun removeWorkNetwork(c: Context, id: String) {
        val current = workNetworks(c).filterNot { it.id == id }
        val names = legacySet(c, "names") - id
        val works = legacySet(c, "works") - id
        val edit = prefs(c).edit()
            .putString(K_NETWORKS, WifiLogic.encodeNetworks(current))
            .putStringSet("names", names)
            .putStringSet("works", if (current.isEmpty()) emptySet() else works)
            .remove("state")
        if (current.isEmpty()) edit.putStringSet("names", emptySet())
        edit.apply()
    }

    fun forgetWorks(c: Context) {
        prefs(c).edit()
            .remove("works")
            .remove("names")
            .remove("state")
            .putString(K_NETWORKS, "[]")
            .apply()
    }

    fun events(c: Context): List<WifiEvent> =
        WifiLogic.decodeEvents(prefs(c).getString(K_EVENTS, "").orEmpty())

    @Synchronized
    private fun appendEvent(c: Context, event: WifiEvent) {
        val next = (events(c) + event).takeLast(WifiLogic.MAX_EVENTS)
        prefs(c).edit().putString(K_EVENTS, WifiLogic.encodeEvents(next)).apply()
    }

    @Synchronized
    fun clearEvents(c: Context) {
        prefs(c).edit()
            .remove(K_EVENTS)
            .remove(K_DONE_KEYS)
            .remove(K_SKIP_KEYS)
            .remove(K_LAST_NOTIF_KEY)
            .remove(K_OPEN_EVT_ID)
            .remove("state")
            .apply()
    }

    @Synchronized
    fun closeOpenAtBoot(c: Context) {
        val openId = prefs(c).getString(K_OPEN_EVT_ID, "").orEmpty()
        if (openId.isNotBlank()) {
            appendEvent(c, WifiEvent(tMs = System.currentTimeMillis(), connected = false, networkId = openId, approx = true))
            prefs(c).edit().remove(K_OPEN_EVT_ID).remove("state").apply()
        }
    }

    fun doneKeys(c: Context): Set<String> = prefs(c).getStringSet(K_DONE_KEYS, emptySet())?.toSet() ?: emptySet()

    fun skippedKeys(c: Context): Set<String> = prefs(c).getStringSet(K_SKIP_KEYS, emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun markDone(c: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val next = (doneKeys(c) + keys).toList().takeLast(400).toSet()
        prefs(c).edit().putStringSet(K_DONE_KEYS, next).apply()
    }

    @Synchronized
    fun markSkipped(c: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val next = (skippedKeys(c) + keys).toList().takeLast(400).toSet()
        prefs(c).edit().putStringSet(K_SKIP_KEYS, next).apply()
    }

    fun lastNotifiedSuggestionKey(c: Context): String = prefs(c).getString(K_LAST_NOTIF_KEY, "").orEmpty()

    fun setLastNotifiedSuggestionKey(c: Context, key: String) {
        prefs(c).edit().putString(K_LAST_NOTIF_KEY, key).apply()
    }

    fun askedInKeys(c: Context): Set<String> = prefs(c).getStringSet(K_ASKED_IN, emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun markAskedIn(c: Context, key: String) {
        if (key.isBlank()) return
        val next = (askedInKeys(c) + key).toList().takeLast(60).toSet()
        prefs(c).edit().putStringSet(K_ASKED_IN, next).apply()
    }

    fun askedOutKeys(c: Context): Set<String> = prefs(c).getStringSet(K_ASKED_OUT, emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun markAskedOut(c: Context, key: String) {
        if (key.isBlank()) return
        val next = (askedOutKeys(c) + key).toList().takeLast(60).toSet()
        prefs(c).edit().putStringSet(K_ASKED_OUT, next).apply()
    }

    fun sessions(c: Context, nowMs: Long = System.currentTimeMillis()): List<WifiSession> =
        WifiLogic.pairAndMergeSessions(events(c), workIds(c), nowMs)

    fun read(c: Context, skip: Network? = null): Print? {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return null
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

    fun ssid(c: Context? = null): String {
        if (c != null && !isRootEnabled(c)) return NO_NAME
        return try {
            val process = ProcessBuilder("su", "-c", "cmd wifi status").redirectErrorStream(true).start()
            if (process.waitFor(4, TimeUnit.SECONDS)) {
                val out = process.inputStream.bufferedReader().readText()
                Regex("Wifi is connected to \"(.*?)\"").find(out)?.groupValues?.get(1)?.trim()?.takeIf {
                    it.isNotEmpty() && !it.equals("<unknown ssid>", ignoreCase = true)
                } ?: NO_NAME
            } else {
                process.destroy()
                NO_NAME
            }
        } catch (e: Exception) {
            NO_NAME
        }
    }

    private fun now() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun note(c: Context, text: String) {
        val all = (listOf("${now()} | $text") + log(c).lines()).filter { it.isNotBlank() }.take(300)
        prefs(c).edit().putString("log", all.joinToString("\n")).apply()
    }

    @Synchronized
    fun check(c: Context, source: String, skip: Network? = null): Boolean {
        val nowMs = System.currentTimeMillis()
        val edit = prefs(c).edit().putLong("last_check_t", nowMs)
        if (source == "اتصال" || source == "انقطاع") {
            edit.putLong(K_LAST_CB_T, nowMs).putString(K_LAST_CB_SRC, source)
        }
        if (source == "فتح" || source == "تشغيل") {
            edit.putLong(K_LAST_START_T, nowMs)
        }
        edit.apply()

        val p = read(c, skip)
        val name = if (p == null) NO_NAME else ssid(c)
        val atWork = isWork(c, name, p)
        val netId = when {
            p == null -> ""
            name != NO_NAME -> name
            else -> p.save()
        }
        val netLabel = when {
            p == null -> ""
            name != NO_NAME -> name
            else -> workNetworks(c).firstOrNull { p.matches(it.id) || it.id == p.save() }?.label ?: "شبكة واي فاي"
        }
        val state = if (p == null) "none" else if (atWork) "work|$netId" else "other|$netId"
        val old = prefs(c).getString("state", "") ?: ""
        if (state == old) {
            if (isTrackingEnabled(c)) WifiSuggestionNotifier.maybeNotify(c)
            return atWork
        }

        val wasWork = old.startsWith("work|")
        val openEvtId = prefs(c).getString(K_OPEN_EVT_ID, "").orEmpty()
        val eventText = when {
            atWork && !wasWork -> "دخول العمل"
            !atWork && wasWork -> "خروج من العمل"
            p == null -> "انقطع الواي فاي"
            else -> "تغيرت الشبكة"
        }

        if (isTrackingEnabled(c)) {
            val captureUnknown = !isRootEnabled(c) && p != null && !atWork
            if ((wasWork || openEvtId == NO_NAME) && !atWork && !captureUnknown && openEvtId.isNotBlank()) {
                appendEvent(c, WifiEvent(tMs = nowMs, connected = false, networkId = openEvtId))
                prefs(c).edit().remove(K_OPEN_EVT_ID).apply()
            }
            if (atWork && (!wasWork || openEvtId != netId)) {
                if (openEvtId.isNotBlank() && openEvtId != netId) {
                    appendEvent(c, WifiEvent(tMs = nowMs, connected = false, networkId = openEvtId))
                }
                appendEvent(c, WifiEvent(tMs = nowMs, connected = true, networkId = netId, networkLabel = netLabel))
                prefs(c).edit().putString(K_OPEN_EVT_ID, netId).apply()
            } else if (captureUnknown && openEvtId != NO_NAME) {
                if (openEvtId.isNotBlank()) {
                    appendEvent(c, WifiEvent(tMs = nowMs, connected = false, networkId = openEvtId))
                }
                appendEvent(c, WifiEvent(tMs = nowMs, connected = true, networkId = NO_NAME, networkLabel = "شبكة غير محدّدة"))
                prefs(c).edit().putString(K_OPEN_EVT_ID, NO_NAME).apply()
            }
        }

        note(c, "$eventText | $source | $name | ${p?.save() ?: ""}")
        prefs(c).edit().putString("state", state).apply()

        if (isTrackingEnabled(c)) WifiSuggestionNotifier.maybeNotify(c)
        return atWork
    }
}
