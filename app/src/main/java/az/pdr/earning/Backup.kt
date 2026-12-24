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

    fun read(text: String) = summarize(parse(text))

    fun headerValues(header: String): Pair<String, Long> {
        val d = JSONObject(header)
        return d.optString("currency", "DH") to cents(d.optDouble("carry", 0.0))
    }

    fun parse(text: String): Snapshot {
        val d = JSONObject(text.removePrefix("\uFEFF"))
        val current = d.getJSONArray("items").objects()
        val records = mutableListOf<RecordRow>()
        val payments = mutableListOf<PaymentRow>()
        val pays = mutableListOf<PayRow>()
        val jobs = mutableListOf<JobRow>()
        var oddRates = 0

        fun addRecord(i: JSONObject, batch: Long, deletedAt: Long) {
            val work = i.optString("type") == "work"
            val remote = work && isRemote(i)
            val rate = i.optDouble("rate", 10.0).takeIf { it > 0 } ?: 10.0
            val mins = i.optDouble("mins", 0.0)
            val amount = i.optDouble("amount", 0.0)
            if (work && !remote && rate % 1.0 != 0.0) oddRates++
            records += RecordRow(
                batch, i.optLong("id"), if (work) "work" else "adv", i.optString("date"),
                i.optString("start"), i.optString("end"), i.optDouble("brk", 0.0),
                if (work && !remote) mins else 0.0,
                if (work && !remote) rate.toInt() else 0,
                when {
                    !work -> cents(amount)
                    !remote -> 0L
                    amount > 0 -> cents(amount)
                    else -> cents(mins * rate / 60)
                },
                remote, i.optString("note"), deletedAt
            )
        }

        fun addJobs(array: JSONArray?, batch: Long, deleted: Boolean) {
            array.objects()
                .filter {
                    it.optLong("id") > 0 && date.matches(it.optString("date")) &&
                        (it.optString("dev").isNotBlank() || it.optString("pr").isNotBlank())
                }
                .distinctBy { it.optLong("id") }
                .forEach {
                    jobs += JobRow(
                        batch, it.optLong("id"), it.optString("date"), it.optLong("t"),
                        it.optString("dev"), it.optString("pr"), cents(it.optDouble("amt", 0.0)),
                        it.optBoolean("remote"), it.optLong("rid"),
                        if (it.has("rw")) cents(it.optDouble("rw", 0.0)) else -1L,
                        if (deleted) it.optLong("delAt").coerceAtLeast(1) else 0L, it.optLong("ab")
                    )
                }
        }

        current.forEach { addRecord(it, 0, 0) }
        addJobs(d.optJSONArray("jobs"), 0, false)
        d.optJSONArray("archive").objects().forEachIndexed { index, a ->
            val id = a.optLong("id").takeIf { it > 0 } ?: (index + 1L)
            val received = cents(a.optDouble("received", 0.0))
            payments += PaymentRow(
                id, a.optString("paidAt"), cents(a.optDouble("due", 0.0)), received,
                cents(a.optDouble("carryIn", 0.0)), cents(a.optDouble("remain", 0.0)), cents(a.optDouble("adj", 0.0))
            )
            val list = a.optJSONArray("pays")
            if (list == null) {
                pays += PayRow(id, 1, a.optString("paidAt"), received, a.optString("note"))
            } else {
                list.objects().forEach {
                    pays += PayRow(id, it.optLong("id"), it.optString("d"), cents(it.optDouble("a", 0.0)), it.optString("n"))
                }
            }
            a.optJSONArray("items").objects().forEach { addRecord(it, id, 0) }
            addJobs(a.optJSONArray("jobs"), id, false)
        }
        d.optJSONArray("trash").objects().filter { it.optLong("id") != 0L }
            .forEach { addRecord(it, 0, it.optLong("delAt").coerceAtLeast(1)) }
        addJobs(d.optJSONArray("jobsTrash"), 0, true)

        val header = JSONObject(d.toString()).apply {
            listOf("items", "archive", "trash", "jobs", "jobsTrash").forEach { remove(it) }
        }.toString()
        val (currency, carry) = headerValues(header)
        return Snapshot(header, currency, carry, records, payments, pays, jobs, oddRates)
    }

    fun summarize(s: Snapshot): Summary {
        val current = period(s.records.filter { it.batch == 0L && it.deletedAt == 0L })
        val liveJobs = s.jobs.filter { it.deletedAt == 0L }
        return Summary(
            currency = s.currency,
            current = current,
            carry = s.carry,
            due = s.carry + current.work - current.advances,
            items = liveJobs.count { it.batch == 0L },
            archivedItems = liveJobs.count { it.batch != 0L },
            archivedRecords = s.records.count { it.batch != 0L },
            trash = s.records.count { it.deletedAt > 0 },
            payments = s.payments.map { Payment(it.paidAt, it.due, it.received) },
            oddRates = s.oddRates
        )
    }

    private fun period(records: List<RecordRow>): Period {
        val work = records.filter { it.type == "work" }
        val hourly = work.filter { !it.remote }
        return Period(
            records.size,
            work.map { it.date }.toSet().size,
            hourly.sumOf { it.mins },
            cents(hourly.sumOf { it.mins * it.rate } / 60) + work.filter { it.remote }.sumOf { it.cents },
            records.filter { it.type != "work" }.sumOf { it.cents }
        )
    }

    private fun isRemote(i: JSONObject) =
        if (i.has("remote")) i.optBoolean("remote") else remoteNote.matches(i.optString("note"))

    private fun cents(value: Double) = Math.round(value * 100)

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
