package az.pdr.earning

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class Period(val records: Int, val days: Int, val minutes: Double, val work: Long, val advances: Long)

data class Payment(val date: String, val due: Long, val received: Long)

data class Summary(
    val currency: String,
    val current: Period,
    val carry: Long,
    val due: Long,
    val items: Int,
    val archivedItems: Int,
    val archivedRecords: Int,
    val trash: Int,
    val payments: List<Payment>,
    val oddRates: Int
)

object Backup {
    private val remoteNote = Regex("^\\s*عن\\s+بعد(?:\\s*[:\\-–—]\\s*|\\s+|$).*$")
    private val date = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun isEncrypted(text: String) = JSONObject(text.removePrefix("\uFEFF")).optInt("enc") != 0

    fun decrypt(text: String, password: String): String {
        val d = JSONObject(text.removePrefix("\uFEFF"))
        val base64 = Base64.getDecoder()
        val rounds = d.optInt("iter", 210000).coerceIn(100000, 1000000)
        val spec = PBEKeySpec(password.toCharArray(), base64.decode(d.getString("salt")), rounds, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, base64.decode(d.getString("iv"))))
        return String(cipher.doFinal(base64.decode(d.getString("data"))), Charsets.UTF_8)
    }

    fun read(text: String): Summary {
        val d = JSONObject(text.removePrefix("\uFEFF"))
        val items = d.getJSONArray("items").objects()
        val archive = d.optJSONArray("archive").objects()
        val archived = archive.flatMap { it.optJSONArray("items").objects() }
        val current = period(items)
        val carry = d.optDouble("carry", 0.0)
        return Summary(
            currency = d.optString("currency", "DH"),
            current = current,
            carry = cents(carry),
            due = cents(carry) + current.work - current.advances,
            items = jobs(d.optJSONArray("jobs")),
            archivedItems = archive.sumOf { jobs(it.optJSONArray("jobs")) },
            archivedRecords = archived.size,
            trash = d.optJSONArray("trash").objects().size,
            payments = archive.map {
                Payment(it.optString("paidAt"), cents(it.optDouble("due", 0.0)), cents(it.optDouble("received", 0.0)))
            },
            oddRates = (items + archived).count {
                it.optString("type") == "work" && !isRemote(it) && it.optDouble("rate", 10.0) % 1.0 != 0.0
            }
        )
    }

    private fun period(items: List<JSONObject>): Period {
        var minuteValue = 0.0
        var fixed = 0.0
        var advances = 0.0
        var minutes = 0.0
        val days = mutableSetOf<String>()
        for (i in items) {
            if (i.optString("type") != "work") {
                advances += i.optDouble("amount", 0.0)
                continue
            }
            days += i.optString("date")
            val rate = i.optDouble("rate", 10.0).takeIf { it > 0 } ?: 10.0
            val mins = i.optDouble("mins", 0.0)
            if (isRemote(i)) {
                val amount = i.optDouble("amount", 0.0)
                if (amount > 0) fixed += amount else minuteValue += mins * rate
            } else {
                minuteValue += mins * rate
                minutes += mins
            }
        }
        return Period(items.size, days.size, minutes, cents(minuteValue / 60 + fixed), cents(advances))
    }

    private fun isRemote(i: JSONObject) =
        if (i.has("remote")) i.optBoolean("remote") else remoteNote.matches(i.optString("note"))

    private fun jobs(array: JSONArray?) = array.objects()
        .filter {
            it.optLong("id") > 0 && date.matches(it.optString("date")) &&
                (it.optString("dev").isNotBlank() || it.optString("pr").isNotBlank())
        }
        .distinctBy { it.optLong("id") }
        .size

    private fun cents(value: Double) = Math.round(value * 100)

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
