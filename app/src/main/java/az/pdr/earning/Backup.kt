package az.pdr.earning

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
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

    fun encrypt(plainJson: String, password: String, iterations: Int = 210_000): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return JSONObject().apply {
            put("enc", 1)
            put("alg", "AES-256-GCM")
            put("kdf", "PBKDF2-SHA256")
            put("iter", iterations)
            put("salt", enc.encodeToString(salt))
            put("iv", enc.encodeToString(iv))
            put("data", enc.encodeToString(encrypted))
        }.toString()
    }

    fun export(s: Snapshot, widgetConfig: WidgetConfig? = null): String {
        val baseHeader = s.settings?.applyToHeader(s.header) ?: s.header
        val root = runCatching { JSONObject(baseHeader) }.getOrElse { JSONObject() }
        root.put("app", "earnings")
        root.put("version", 5)
        root.put("currency", s.currency)
        root.put("carry", s.carry / 100.0)
        if (widgetConfig != null) {
            WidgetConfig.injectIntoRootJson(root, widgetConfig)
        }

        fun recordToJson(r: RecordRow, fallbackId: Long): JSONObject = JSONObject().apply {
            val id = if (r.oldId != 0L) r.oldId else fallbackId
            put("id", id)
            put("type", if (r.type == "work") "work" else "adv")
            put("date", r.date)
            put("start", r.startTime)
            put("end", r.endTime)
            put("brk", r.brk)
            put("mins", if (r.type == "work" && !r.remote) r.mins else 0.0)
            put("rate", if (r.type == "work" && !r.remote) r.rate else 0)
            put("remote", r.remote)
            val amtCents = when {
                r.type != "work" -> r.cents
                r.remote -> r.cents
                else -> Math.round(r.mins * r.rate * 100.0 / 60.0)
            }
            put("amount", amtCents / 100.0)
            put("note", r.note)
            if (r.deletedAt > 0L) put("delAt", r.deletedAt)
        }

        fun jobToJson(j: JobRow, fallbackId: Long): JSONObject = JSONObject().apply {
            val id = if (j.oldId > 0L) j.oldId else fallbackId
            put("id", id)
            put("date", j.date)
            put("t", j.t)
            put("dev", j.dev)
            put("pr", j.pr)
            put("amt", j.cents / 100.0)
            put("remote", j.remote)
            put("rid", j.rid)
            if (j.wage >= 0L) put("rw", j.wage / 100.0)
            if (j.ab != 0L) put("ab", j.ab)
            if (j.deletedAt > 0L) put("delAt", j.deletedAt)
        }

        val itemsArr = JSONArray()
        s.records.filter { it.batch == 0L && it.deletedAt == 0L }
            .forEachIndexed { idx, r -> itemsArr.put(recordToJson(r, r.n.takeIf { it > 0L } ?: (idx + 1L))) }
        root.put("items", itemsArr)

        val jobsArr = JSONArray()
        s.jobs.filter { it.batch == 0L && it.deletedAt == 0L }
            .forEachIndexed { idx, j -> jobsArr.put(jobToJson(j, j.n.takeIf { it > 0L } ?: (idx + 1L))) }
        root.put("jobs", jobsArr)

        val paysByBatch = s.pays.groupBy { it.batch }
        val recsByBatch = s.records.filter { it.batch != 0L && it.deletedAt == 0L }.groupBy { it.batch }
        val jobsByBatch = s.jobs.filter { it.batch != 0L && it.deletedAt == 0L }.groupBy { it.batch }
        val archiveArr = JSONArray()
        Batches.sortPayments(s.payments).forEach { p ->
            val aObj = JSONObject().apply {
                put("id", p.id)
                put("paidAt", p.paidAt)
                put("due", p.due / 100.0)
                put("received", p.received / 100.0)
                put("carryIn", p.carryIn / 100.0)
                put("remain", p.remain / 100.0)
                put("adj", p.adj / 100.0)
                val bItems = JSONArray()
                recsByBatch[p.id].orEmpty().forEachIndexed { idx, r ->
                    bItems.put(recordToJson(r, r.n.takeIf { it > 0L } ?: (idx + 1L)))
                }
                put("items", bItems)
                val bJobs = JSONArray()
                jobsByBatch[p.id].orEmpty().forEachIndexed { idx, j ->
                    bJobs.put(jobToJson(j, j.n.takeIf { it > 0L } ?: (idx + 1L)))
                }
                put("jobs", bJobs)
                val bPays = JSONArray()
                val subPays = Batches.sortSubPays(paysByBatch[p.id].orEmpty())
                if (subPays.isEmpty()) {
                    bPays.put(JSONObject().apply {
                        put("id", 1L)
                        put("d", p.paidAt)
                        put("a", p.received / 100.0)
                        put("n", "")
                    })
                } else {
                    subPays.forEach { sp ->
                        bPays.put(JSONObject().apply {
                            put("id", sp.oldId.takeIf { it > 0L } ?: sp.n)
                            put("d", sp.date)
                            put("a", sp.cents / 100.0)
                            put("n", sp.note)
                        })
                    }
                }
                put("pays", bPays)
            }
            archiveArr.put(aObj)
        }
        root.put("archive", archiveArr)

        val trashArr = JSONArray()
        s.records.filter { it.deletedAt > 0L }
            .forEachIndexed { idx, r -> trashArr.put(recordToJson(r, r.n.takeIf { it > 0L } ?: (idx + 100_000L))) }
        root.put("trash", trashArr)

        val jobsTrashArr = JSONArray()
        s.jobs.filter { it.deletedAt > 0L }
            .forEachIndexed { idx, j -> jobsTrashArr.put(jobToJson(j, j.n.takeIf { it > 0L } ?: (idx + 100_000L))) }
        root.put("jobsTrash", jobsTrashArr)

        return root.toString()
    }

    fun read(text: String) = summarize(parse(text))

    fun headerValues(header: String): Pair<String, Long> {
        val d = JSONObject(header)
        val currency = d.optString("currency", "DH").ifBlank { "DH" }
        return currency to Money.cents(d.optDouble("carry", 0.0))
    }

    fun parse(text: String): Snapshot {
        val d = JSONObject(text.removePrefix("\uFEFF"))
        val current = d.optJSONArray("items").objects()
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
                    !work -> Money.cents(amount)
                    !remote -> 0L
                    amount > 0 -> Money.cents(amount)
                    else -> Money.cents(mins * rate / 60)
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
                        it.optString("dev"), it.optString("pr"), Money.cents(it.optDouble("amt", 0.0)),
                        it.optBoolean("remote"), it.optLong("rid"),
                        if (it.has("rw")) Money.cents(it.optDouble("rw", 0.0)) else -1L,
                        if (deleted) it.optLong("delAt").coerceAtLeast(1) else 0L, it.optLong("ab")
                    )
                }
        }

        current.forEach { addRecord(it, 0, 0) }
        addJobs(d.optJSONArray("jobs"), 0, false)
        d.optJSONArray("archive").objects().forEachIndexed { index, a ->
            val id = a.optLong("id").takeIf { it > 0 } ?: (index + 1L)
            val received = Money.cents(a.optDouble("received", 0.0))
            payments += PaymentRow(
                id, a.optString("paidAt"), Money.cents(a.optDouble("due", 0.0)), received,
                Money.cents(a.optDouble("carryIn", 0.0)), Money.cents(a.optDouble("remain", 0.0)), Money.cents(a.optDouble("adj", 0.0))
            )
            val list = a.optJSONArray("pays")
            if (list == null) {
                pays += PayRow(id, 1, a.optString("paidAt"), received, a.optString("note"))
            } else {
                list.objects().forEach {
                    pays += PayRow(id, it.optLong("id"), it.optString("d"), Money.cents(it.optDouble("a", 0.0)), it.optString("n"))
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
        val parsedSettings = SettingsData.fromHeader(header)
        return Snapshot(header, currency, carry, records, payments, pays, jobs, oddRates, parsedSettings)
    }

    fun summarize(s: Snapshot): Summary {
        val currentRecords = s.records.filter { it.batch == 0L && it.deletedAt == 0L }
        val current = period(currentRecords)
        val liveJobs = s.jobs.filter { it.deletedAt == 0L }
        return Summary(
            currency = s.currency,
            current = current,
            carry = s.carry,
            due = Money.dueCents(s.carry, currentRecords),
            items = liveJobs.count { it.batch == 0L },
            archivedItems = liveJobs.count { it.batch != 0L },
            archivedRecords = s.records.count { it.batch != 0L },
            trash = s.records.count { it.deletedAt > 0 } + s.jobs.count { it.deletedAt > 0 },
            payments = s.payments.map { Payment(it.paidAt, it.due, it.received) },
            oddRates = s.oddRates
        )
    }

    private fun period(records: List<RecordRow>): Period {
        val work = records.filter { it.type == "work" }
        return Period(
            records.size,
            work.map { it.date }.toSet().size,
            Money.totalMinutes(records),
            Money.workTotalCents(records),
            Money.advancesCents(records)
        )
    }

    private fun isRemote(i: JSONObject) =
        if (i.has("remote")) i.optBoolean("remote") else remoteNote.matches(i.optString("note"))

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
