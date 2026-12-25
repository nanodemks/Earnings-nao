package az.pdr.earning

import java.util.Locale

enum class TagKind { DEVICE, PROBLEM }

data class TagStat(val key: String, val label: String, val count: Int, val latestT: Long)

data class TailSplit(val head: String, val tail: String)

data class WageParts(
    val dayTotals: Map<String, Long>,
    val dayRemote: Map<String, Long>,
    val attributedJobNs: Set<Long>,
    val remoteAmountsByOldId: Map<Long, Long>,
    val remoteGroupCountsByOldId: Map<Long, Int>
)

data class DayRatioResult(
    val countedCents: Long,
    val uncountedCount: Int,
    val wageCents: Long,
    val ratio: Double?
)

object Jobs {
    private val sepRegex = Regex("\\s*(?:،|,|\\+|/|\\n)\\s*")
    private val tailRegex = Regex("^([\\s\\S]*(?:،|,|\\+|/)\\s*)([^،,+/]*)$")
    private val spaceRegex = Regex("\\s+")
    private val cleanRegex = Regex("[،,+/]")

    fun normKey(s: String): String =
        s.trim().lowercase(Locale.ROOT).replace(spaceRegex, " ")

    fun splitProblems(s: String): List<String> =
        s.split(sepRegex).map { it.trim() }.filter { it.isNotEmpty() }

    fun problemKey(s: String): String =
        splitProblems(s).map(::normKey).sorted().joinToString("|")

    fun tailSplit(value: String): TailSplit {
        val m = tailRegex.find(value) ?: return TailSplit("", value)
        return TailSplit(m.groupValues[1], m.groupValues[2])
    }

    fun cleanTag(s: String): String =
        s.replace(cleanRegex, " ").replace(spaceRegex, " ").trim()

    fun isoName(s: String): String = "\u2068$s\u2069"

    fun liveRecordOldIds(allRecords: List<RecordRow>): Set<Long> =
        allRecords.asSequence()
            .filter { it.deletedAt == 0L && it.oldId != 0L }
            .map { it.oldId }
            .toSet()

    fun isSettled(j: JobRow, liveOldIds: Set<Long>): Boolean =
        j.rid != 0L && j.rid in liveOldIds

    fun uncountedRemote(allJobs: List<JobRow>, allRecords: List<RecordRow>): List<JobRow> {
        val liveOldIds = liveRecordOldIds(allRecords)
        return allJobs
            .filter { it.batch == 0L && it.deletedAt == 0L && it.remote && !isSettled(it, liveOldIds) }
            .sortedWith(compareBy({ it.date }, { it.t }, { it.oldId }))
    }

    fun wageParts(allRecords: List<RecordRow>, allJobs: List<JobRow>): WageParts {
        val liveRecs = allRecords.filter { it.deletedAt == 0L }
        val liveJobs = allJobs.filter { it.deletedAt == 0L }

        val hourlyByDay = liveRecs
            .filter { it.type == "work" && !it.remote }
            .groupBy { it.date }
            .mapValues { (_, list) -> Money.hourlyWorkCents(list) }
            .toMutableMap()

        val remoteAmounts = mutableMapOf<Long, Long>()
        val remoteRecsById = mutableMapOf<Long, RecordRow>()
        liveRecs.forEach { r ->
            if (r.type == "work" && r.remote && r.oldId != 0L) {
                remoteAmounts[r.oldId] = r.cents
                remoteRecsById[r.oldId] = r
            }
        }

        val groupDates = mutableMapOf<Long, MutableSet<String>>()
        val groupJobNs = mutableMapOf<Long, MutableList<Long>>()
        val groupCounts = mutableMapOf<Long, Int>()
        liveJobs.forEach { j ->
            if (j.remote && j.rid != 0L && j.rid in remoteAmounts) {
                groupDates.getOrPut(j.rid) { mutableSetOf() }.add(j.date)
                groupJobNs.getOrPut(j.rid) { mutableListOf() }.add(j.n)
                groupCounts[j.rid] = (groupCounts[j.rid] ?: 0) + 1
            }
        }

        val dayRemote = mutableMapOf<String, Long>()
        val okJobNs = mutableSetOf<Long>()
        groupDates.forEach { (rid, ds) ->
            if (ds.size == 1) {
                val d = ds.first()
                val wage = remoteRecsById[rid]?.cents ?: 0L
                hourlyByDay[d] = (hourlyByDay[d] ?: 0L) + wage
                dayRemote[d] = (dayRemote[d] ?: 0L) + wage
                okJobNs.addAll(groupJobNs[rid].orEmpty())
            }
        }

        return WageParts(
            dayTotals = hourlyByDay,
            dayRemote = dayRemote,
            attributedJobNs = okJobNs,
            remoteAmountsByOldId = remoteAmounts,
            remoteGroupCountsByOldId = groupCounts
        )
    }

    fun dayRatio(date: String, dayJobs: List<JobRow>, wp: WageParts, liveOldIds: Set<Long>): DayRatioResult {
        val wage = wp.dayTotals[date] ?: 0L
        var counted = 0L
        var uncounted = 0
        dayJobs.forEach { j ->
            if (!j.remote) {
                counted += j.cents
            } else if (isSettled(j, liveOldIds)) {
                if (j.n in wp.attributedJobNs) counted += j.cents
            } else {
                uncounted++
            }
        }
        val ratio = if (wage > 0L && counted > 0L) counted.toDouble() / wage.toDouble() else null
        return DayRatioResult(counted, uncounted, wage, ratio)
    }

    fun displayWageForJob(j: JobRow, wp: WageParts): Long? {
        if (!j.remote || j.rid == 0L) return null
        val lump = wp.remoteAmountsByOldId[j.rid] ?: return null
        return when {
            j.wage >= 0L -> j.wage
            (wp.remoteGroupCountsByOldId[j.rid] ?: 0) > 1 -> null
            else -> lump
        }
    }

    fun tally(allJobs: List<JobRow>, kind: TagKind): List<TagStat> {
        val map = mutableMapOf<String, TagStat>()
        allJobs.asSequence().filter { it.deletedAt == 0L }.forEach { j ->
            val values = if (kind == TagKind.DEVICE) listOf(j.dev) else splitProblems(j.pr)
            values.forEach { raw ->
                val clean = raw.trim()
                if (clean.isEmpty()) return@forEach
                val k = normKey(clean)
                val prev = map[k]
                if (prev == null) {
                    map[k] = TagStat(k, clean, 1, j.t)
                } else {
                    map[k] = prev.copy(
                        count = prev.count + 1,
                        label = if (j.t >= prev.latestT) clean else prev.label,
                        latestT = maxOf(j.t, prev.latestT)
                    )
                }
            }
        }
        return map.values.sortedWith(compareByDescending<TagStat> { it.count }.thenByDescending { it.latestT })
    }

    fun suggest(
        allJobs: List<JobRow>,
        kind: TagKind,
        currentInput: String,
        hiddenKeys: Set<String>,
        limit: Int = 8
    ): List<TagStat> {
        val ts = if (kind == TagKind.PROBLEM) tailSplit(currentInput) else TailSplit("", currentInput)
        val q = normKey(ts.tail)
        val already = if (kind == TagKind.PROBLEM) splitProblems(ts.head).map(::normKey).toSet() else emptySet()
        val list = tally(allJobs, kind).filter { stat ->
            stat.key !in hiddenKeys &&
                stat.key !in already &&
                (q.isEmpty() || (stat.key.contains(q) && stat.key != q))
        }
        val sorted = if (q.isEmpty()) list else list.sortedByDescending { it.key.startsWith(q) }
        return sorted.take(limit)
    }

    fun lastPrice(allJobs: List<JobRow>, excludeN: Long, dev: String, pr: String): Long? {
        val dk = normKey(dev)
        if (dk.isEmpty()) return null
        val pk = problemKey(pr)
        var best: JobRow? = null
        allJobs.asSequence().filter { it.deletedAt == 0L && it.n != excludeN }.forEach { j ->
            if (normKey(j.dev) == dk && problemKey(j.pr) == pk) {
                if (best == null || j.t >= best!!.t) best = j
            }
        }
        return best?.cents?.takeIf { it > 0L }
    }

    fun hasDuplicate(allJobs: List<JobRow>, date: String, dev: String, pr: String, cents: Long): Boolean {
        val dk = normKey(dev)
        val pk = problemKey(pr)
        return allJobs.any { j ->
            j.deletedAt == 0L && j.date == date && normKey(j.dev) == dk && problemKey(j.pr) == pk && j.cents == cents
        }
    }

    fun remoteNote(list: List<JobRow>): String {
        val note = list
            .sortedWith(compareBy({ it.date }, { it.t }, { it.oldId }))
            .joinToString(" , ") { j ->
                val p = splitProblems(j.pr).joinToString(" + ")
                "${j.dev} $p".trim()
            }
        if (note.length <= 150) return note
        val cut = note.lastIndexOf(" , ", 146)
        return (if (cut > 20) note.substring(0, cut) else note.substring(0, 146).trimEnd()) + " …"
    }

    fun renameOrMergeJob(job: JobRow, kind: TagKind, targetKey: String, newName: String): JobRow? {
        val clean = cleanTag(newName).take(80)
        if (clean.isEmpty()) return null
        return if (kind == TagKind.DEVICE) {
            if (normKey(job.dev) == targetKey) job.copy(dev = clean) else null
        } else {
            val parts = splitProblems(job.pr)
            if (parts.none { normKey(it) == targetKey }) return null
            val seen = mutableSetOf<String>()
            val merged = mutableListOf<String>()
            parts.forEach { p ->
                val value = if (normKey(p) == targetKey) clean else p
                val key = normKey(value)
                if (seen.add(key)) merged += value
            }
            job.copy(pr = merged.joinToString("، ").take(160))
        }
    }
}
