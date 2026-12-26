package az.pdr.earning

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class WifiEvent(
    val tMs: Long,
    val connected: Boolean,
    val networkId: String = "",
    val networkLabel: String = "",
    val approx: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("t", tMs)
        put("k", if (connected) "c" else "d")
        if (networkId.isNotBlank()) put("id", networkId)
        if (networkLabel.isNotBlank()) put("lb", networkLabel)
        if (approx) put("a", true)
    }

    companion object {
        fun fromJson(obj: JSONObject): WifiEvent? {
            val t = obj.optLong("t", 0L)
            if (t <= 0L) return null
            val k = obj.optString("k", "")
            if (k != "c" && k != "d") return null
            return WifiEvent(
                tMs = t,
                connected = k == "c",
                networkId = obj.optString("id", ""),
                networkLabel = obj.optString("lb", ""),
                approx = obj.optBoolean("a", false)
            )
        }
    }
}

data class WifiSegment(
    val startMs: Long,
    val endMs: Long?
)

data class WifiSession(
    val startMs: Long,
    val endMs: Long?,
    val open: Boolean,
    val pending: Boolean,
    val networkId: String,
    val networkLabel: String,
    val keys: List<String>,
    val segments: List<WifiSegment>,
    val approxStart: Boolean,
    val approxEnd: Boolean
) {
    val parts: Int get() = segments.size
    val key: String get() = keys.firstOrNull() ?: startMs.toString()

    fun durationMins(nowMs: Long): Int {
        val end = endMs ?: nowMs
        return ((end - startMs).coerceAtLeast(0L) / 60_000L).toInt()
    }
}

data class WifiDaySuggestion(
    val date: String,
    val sessions: List<WifiSession>,
    val hasExistingRecord: Boolean,
    val canMerge: Boolean,
    val mergedStartMs: Long,
    val mergedEndMs: Long,
    val mergedBreakMins: Int,
    val mergedKeys: List<String>
)

data class WifiExitComparison(
    val manualStart: String,
    val wifiStart: String?,
    val startDiffMins: Int?,
    val manualEnd: String,
    val wifiEnd: String?,
    val endDiffMins: Int?
) {
    val hasAnyDifference: Boolean get() = wifiStart != null || wifiEnd != null
}

data class WifiReconciliationResult(
    val startMs: Long,
    val endMs: Long,
    val breakMins: Int,
    val netMins: Int
) {
    val valid: Boolean get() = netMins > 0
}

data class WifiReconciliation(
    val day: String,
    val record: RecordRow,
    val manualStartMs: Long,
    val manualEndMs: Long,
    val manualBreakMins: Int,
    val wifiStartMs: Long,
    val wifiEndMs: Long,
    val wifiBreakMins: Int,
    val startDiffers: Boolean,
    val endDiffers: Boolean,
    val breakDiffers: Boolean,
    val keys: List<String>
) {
    fun resolve(useWifiStart: Boolean, useWifiEnd: Boolean, useWifiBreak: Boolean): WifiReconciliationResult {
        val rs = if (startDiffers && useWifiStart) wifiStartMs else manualStartMs
        val re = if (endDiffers && useWifiEnd) wifiEndMs else manualEndMs
        val rb = if (breakDiffers && useWifiBreak) wifiBreakMins else manualBreakMins
        val net = (((re - rs) / 60_000.0) - rb).roundToInt()
        return WifiReconciliationResult(rs, re, rb, net)
    }
}

sealed class WifiOpenCheckPrompt {
    data class LateArrival(
        val shift: Shift,
        val wifiStartMs: Long,
        val wifiDate: String,
        val wifiHm: String,
        val diffMins: Int,
        val askKey: String
    ) : WifiOpenCheckPrompt()

    data class ForgotCheckout(
        val shift: Shift,
        val wifiEndMs: Long,
        val wifiHm: String,
        val breakMinsAtExit: Int,
        val askKey: String
    ) : WifiOpenCheckPrompt()
}

data class SavedWorkNetwork(
    val id: String,
    val label: String,
    val isName: Boolean,
    val addedAtMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("lb", label)
        put("nm", isName)
        put("at", addedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): SavedWorkNetwork? {
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            val label = obj.optString("lb", id).ifBlank { id }
            return SavedWorkNetwork(
                id = id,
                label = label,
                isName = obj.optBoolean("nm", false),
                addedAtMs = obj.optLong("at", 0L)
            )
        }
    }
}

object WifiLogic {
    const val GAP_MERGE_MS = 10L * 60_000L
    const val COMPARE_DIFF_THRESHOLD_MINS = 10
    const val SUGGESTION_DAYS = 14
    const val MAX_WORK_NETWORKS = 6
    const val MAX_EVENTS = 400
    const val ONE_DAY_MS = 86_400_000L

    private val hmFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun formatHm(ms: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zoneId).toLocalTime().format(hmFmt)

    fun formatYmd(ms: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDate().toString()

    fun formatDiagTime(ms: Long, nowMs: Long = System.currentTimeMillis(), zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (ms <= 0L) return "لا شيء"
        val dt = Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDateTime()
        val nowDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val hm = dt.toLocalTime().format(hmFmt)
        return if (dt.toLocalDate() == nowDate) hm else "${dt.dayOfMonth}/${dt.monthValue} $hm"
    }

    fun formatDuration(mins: Int): String {
        val safe = mins.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return when {
            h > 0 && m > 0 -> "${h}س ${m}د"
            h > 0 -> "${h}س"
            else -> "${m}د"
        }
    }

    fun isWorkId(networkId: String, workIds: Set<String>): Boolean =
        networkId.isNotBlank() && workIds.any { saved ->
            if (saved == networkId) return@any true
            // Fallback fingerprint matching when hash suffix (#v6) exists
            if (saved.contains('#') && networkId.contains('#')) {
                val savedBase = saved.substringBefore('#')
                val savedV6 = saved.substringAfter('#')
                val curBase = networkId.substringBefore('#')
                val curV6 = networkId.substringAfter('#')
                savedBase == curBase && (savedV6.isEmpty() || curV6.isEmpty() || savedV6 == curV6)
            } else {
                false
            }
        }

    fun pairAndMergeSessions(
        events: List<WifiEvent>,
        workIds: Set<String>,
        nowMs: Long,
        gapMs: Long = GAP_MERGE_MS
    ): List<WifiSession> {
        val sorted = events.sortedBy { it.tMs }
        data class Raw(
            val startMs: Long,
            val endMs: Long?,
            val networkId: String,
            val networkLabel: String,
            val approxStart: Boolean,
            val approxEnd: Boolean,
            val open: Boolean
        )

        val rawList = mutableListOf<Raw>()
        var current: WifiEvent? = null
        for (ev in sorted) {
            if (ev.connected) {
                if (current != null && current.networkId != ev.networkId) {
                    // Implicitly close previous open session on network switch
                    rawList += Raw(
                        startMs = current.tMs,
                        endMs = ev.tMs,
                        networkId = current.networkId,
                        networkLabel = current.networkLabel,
                        approxStart = current.approx,
                        approxEnd = ev.approx,
                        open = false
                    )
                    current = ev
                } else if (current == null) {
                    current = ev
                }
            } else if (current != null) {
                rawList += Raw(
                    startMs = current.tMs,
                    endMs = ev.tMs,
                    networkId = current.networkId,
                    networkLabel = current.networkLabel,
                    approxStart = current.approx,
                    approxEnd = ev.approx,
                    open = false
                )
                current = null
            }
        }
        if (current != null) {
            rawList += Raw(
                startMs = current.tMs,
                endMs = null,
                networkId = current.networkId,
                networkLabel = current.networkLabel,
                approxStart = current.approx,
                approxEnd = false,
                open = true
            )
        }

        val merged = mutableListOf<WifiSession>()
        for (r in rawList) {
            val prev = merged.lastOrNull()
            val bothWork = prev != null &&
                isWorkId(prev.networkId, workIds) &&
                isWorkId(r.networkId, workIds)
            val sameNet = prev != null && prev.networkId == r.networkId
            val canJoin = prev != null &&
                !prev.open &&
                prev.endMs != null &&
                (r.startMs - prev.endMs) in 0L until gapMs &&
                (sameNet || bothWork)

            if (canJoin && prev != null) {
                merged[merged.lastIndex] = prev.copy(
                    endMs = r.endMs,
                    open = r.open,
                    keys = prev.keys + r.startMs.toString(),
                    segments = prev.segments + WifiSegment(r.startMs, r.endMs),
                    approxEnd = r.approxEnd
                )
            } else {
                merged += WifiSession(
                    startMs = r.startMs,
                    endMs = r.endMs,
                    open = r.open,
                    pending = false,
                    networkId = r.networkId,
                    networkLabel = r.networkLabel.ifBlank { r.networkId },
                    keys = listOf(r.startMs.toString()),
                    segments = listOf(WifiSegment(r.startMs, r.endMs)),
                    approxStart = r.approxStart,
                    approxEnd = r.approxEnd
                )
            }
        }

        return merged.map { s ->
            val pend = !s.open && s.endMs != null && (nowMs - s.endMs) in 0L until gapMs
            s.copy(pending = pend)
        }
    }

    fun isDoneOrSkipped(session: WifiSession, keys: Set<String>): Boolean =
        session.keys.isNotEmpty() && session.keys.all { it in keys }

    fun buildSuggestions(
        sessions: List<WifiSession>,
        workIds: Set<String>,
        existingWorkDates: Set<String>,
        doneKeys: Set<String>,
        skippedKeys: Set<String>,
        nowMs: Long,
        days: Int = SUGGESTION_DAYS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<WifiDaySuggestion> {
        val cutoff = nowMs - days * ONE_DAY_MS
        val workSessions = sessions.filter { s ->
            isWorkId(s.networkId, workIds) &&
                s.startMs >= cutoff &&
                !s.open &&
                !s.pending &&
                s.endMs != null &&
                s.durationMins(nowMs) >= 1 &&
                !isDoneOrSkipped(s, doneKeys) &&
                !isDoneOrSkipped(s, skippedKeys)
        }
        val byDay = workSessions.groupBy { formatYmd(it.startMs, zoneId) }
        return byDay.entries
            .sortedByDescending { it.key }
            .map { (day, list) ->
                val ordered = list.sortedBy { it.startMs }
                val canMerge = ordered.size >= 2
                val breakMins = if (canMerge) {
                    var totalBreakMs = 0L
                    for (i in 1 until ordered.size) {
                        val prevEnd = ordered[i - 1].endMs ?: continue
                        totalBreakMs += (ordered[i].startMs - prevEnd).coerceAtLeast(0L)
                    }
                    (totalBreakMs / 60_000.0).roundToInt()
                } else 0
                WifiDaySuggestion(
                    date = day,
                    sessions = ordered,
                    hasExistingRecord = day in existingWorkDates,
                    canMerge = canMerge,
                    mergedStartMs = ordered.first().startMs,
                    mergedEndMs = ordered.last().endMs ?: ordered.first().startMs,
                    mergedBreakMins = breakMins,
                    mergedKeys = ordered.flatMap { it.keys }
                )
            }
    }

    fun buildUnloggedDaysByDate(
        sessions: List<WifiSession>,
        workIds: Set<String>,
        existingWorkDates: Set<String>,
        doneKeys: Set<String>,
        skippedKeys: Set<String>,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<String, WifiDaySuggestion> {
        val byDay = sessions
            .filter { isWorkId(it.networkId, workIds) }
            .groupBy { formatYmd(it.startMs, zoneId) }

        val result = linkedMapOf<String, WifiDaySuggestion>()
        for ((day, list) in byDay) {
            if (day in existingWorkDates) continue
            // Exclude days that still have an open or pending session
            if (list.any { it.open || it.pending || it.endMs == null }) continue
            val eligible = list
                .filter { s ->
                    s.durationMins(nowMs) >= 1 &&
                        !isDoneOrSkipped(s, doneKeys) &&
                        !isDoneOrSkipped(s, skippedKeys)
                }
                .sortedBy { it.startMs }
            if (eligible.isEmpty()) continue
            val canMerge = eligible.size >= 2
            val breakMins = if (canMerge) {
                var totalBreakMs = 0L
                for (i in 1 until eligible.size) {
                    val prevEnd = eligible[i - 1].endMs ?: continue
                    totalBreakMs += (eligible[i].startMs - prevEnd).coerceAtLeast(0L)
                }
                (totalBreakMs / 60_000.0).roundToInt()
            } else 0
            result[day] = WifiDaySuggestion(
                date = day,
                sessions = eligible,
                hasExistingRecord = false,
                canMerge = canMerge,
                mergedStartMs = eligible.first().startMs,
                mergedEndMs = eligible.last().endMs ?: eligible.first().startMs,
                mergedBreakMins = breakMins,
                mergedKeys = eligible.flatMap { it.keys }
            )
        }
        return result
    }

    fun pendingCount(
        sessions: List<WifiSession>,
        workIds: Set<String>,
        doneKeys: Set<String>,
        skippedKeys: Set<String>,
        nowMs: Long,
        days: Int = SUGGESTION_DAYS
    ): Int {
        val cutoff = nowMs - days * ONE_DAY_MS
        return sessions.count { s ->
            isWorkId(s.networkId, workIds) &&
                s.startMs >= cutoff &&
                !s.open &&
                !s.pending &&
                s.endMs != null &&
                s.durationMins(nowMs) >= 1 &&
                !isDoneOrSkipped(s, doneKeys) &&
                !isDoneOrSkipped(s, skippedKeys)
        }
    }

    fun compareWithShift(
        shift: Shift,
        sessions: List<WifiSession>,
        workIds: Set<String>,
        manualEndHm: String,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): WifiExitComparison? {
        val shiftStartMs = runCatching {
            LocalDateTime.of(LocalDate.parse(shift.date), LocalTime.parse(shift.start))
                .atZone(zoneId).toInstant().toEpochMilli()
        }.getOrNull() ?: return null

        val matching = sessions.filter { s ->
            isWorkId(s.networkId, workIds) &&
                s.startMs <= nowMs &&
                (s.open || (s.endMs != null && s.endMs >= shiftStartMs - GAP_MERGE_MS))
        }
        if (matching.isEmpty()) return null

        val first = matching.first()
        val last = matching.last()

        val rawStartDiff = ((first.startMs - shiftStartMs) / 60_000.0).roundToInt()
        val wifiStart = if (
            formatYmd(first.startMs, zoneId) == shift.date &&
            abs(rawStartDiff) > COMPARE_DIFF_THRESHOLD_MINS
        ) formatHm(first.startMs, zoneId) else null

        var wifiEnd: String? = null
        var endDiff: Int? = null
        if (!last.open && last.endMs != null && last.endMs > shiftStartMs && (last.endMs - shiftStartMs) < ONE_DAY_MS) {
            val evHm = formatHm(last.endMs, zoneId)
            val diff = minutesDiffWrap(manualEndHm, evHm)
            if (diff == null || abs(diff) > COMPARE_DIFF_THRESHOLD_MINS) {
                wifiEnd = evHm
                endDiff = diff
            }
        }

        if (wifiStart == null && wifiEnd == null) return null
        return WifiExitComparison(
            manualStart = shift.start,
            wifiStart = wifiStart,
            startDiffMins = if (wifiStart != null) rawStartDiff else null,
            manualEnd = manualEndHm,
            wifiEnd = wifiEnd,
            endDiffMins = endDiff
        )
    }

    private fun minutesDiffWrap(manualHm: String, wifiHm: String): Int? {
        val m1 = parseMinutes(manualHm) ?: return null
        val m2 = parseMinutes(wifiHm) ?: return null
        var d = m1 - m2
        if (d > 720) d -= 1440
        if (d < -720) d += 1440
        return d
    }

    private fun parseMinutes(hm: String): Int? {
        val parts = hm.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    fun recordSpanMs(record: RecordRow, zoneId: ZoneId = ZoneId.systemDefault()): Pair<Long, Long>? {
        if (record.startTime.isBlank() || record.endTime.isBlank()) return null
        return runCatching {
            val d = LocalDate.parse(record.date)
            val s = LocalDateTime.of(d, LocalTime.parse(record.startTime)).atZone(zoneId).toInstant().toEpochMilli()
            var e = LocalDateTime.of(d, LocalTime.parse(record.endTime)).atZone(zoneId).toInstant().toEpochMilli()
            if (e <= s) e += ONE_DAY_MS
            s to e
        }.getOrNull()
    }

    fun buildUnknownSuggestions(
        sessions: List<WifiSession>,
        doneKeys: Set<String>,
        skippedKeys: Set<String>,
        nowMs: Long,
        days: Int = SUGGESTION_DAYS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<WifiDaySuggestion> {
        val cutoff = nowMs - days * ONE_DAY_MS
        val unknownSessions = sessions.filter { s ->
            (s.networkId.isBlank() || s.networkId == NO_NAME) &&
                s.startMs >= cutoff &&
                !s.open &&
                !s.pending &&
                s.endMs != null &&
                s.durationMins(nowMs) >= 1 &&
                !isDoneOrSkipped(s, doneKeys) &&
                !isDoneOrSkipped(s, skippedKeys)
        }
        val byDay = unknownSessions.groupBy { formatYmd(it.startMs, zoneId) }
        return byDay.entries
            .sortedByDescending { it.key }
            .map { (day, list) ->
                val ordered = list.sortedBy { it.startMs }
                val canMerge = ordered.size >= 2
                val breakMins = if (canMerge) {
                    var totalBreakMs = 0L
                    for (i in 1 until ordered.size) {
                        val prevEnd = ordered[i - 1].endMs ?: continue
                        totalBreakMs += (ordered[i].startMs - prevEnd).coerceAtLeast(0L)
                    }
                    (totalBreakMs / 60_000.0).roundToInt()
                } else 0
                WifiDaySuggestion(
                    date = day,
                    sessions = ordered,
                    hasExistingRecord = false,
                    canMerge = canMerge,
                    mergedStartMs = ordered.first().startMs,
                    mergedEndMs = ordered.last().endMs ?: ordered.first().startMs,
                    mergedBreakMins = breakMins,
                    mergedKeys = ordered.flatMap { it.keys }
                )
            }
    }

    fun findDayReconciliation(
        day: String,
        daySessions: List<WifiSession>,
        records: List<RecordRow>,
        doneKeys: Set<String>,
        skippedKeys: Set<String>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): WifiReconciliation? {
        if (daySessions.any { it.open || it.pending || it.endMs == null }) return null
        val active = daySessions.filter { !isDoneOrSkipped(it, skippedKeys) }.sortedBy { it.startMs }
        if (active.isEmpty() || active.all { isDoneOrSkipped(it, doneKeys) }) return null
        val ws = active.first().startMs
        val we = active.last().endMs ?: return null
        val candidates = records.filter { r ->
            r.deletedAt == 0L && r.type == "work" && !r.remote &&
                recordSpanMs(r, zoneId)?.let { (a, b) -> ws < b && a < we } == true
        }
        if (candidates.size != 1) return null
        val rec = candidates.first()
        val (ms, me) = recordSpanMs(rec, zoneId) ?: return null
        var wbMs = 0L
        for (i in 1 until active.size) {
            val prevEnd = active[i - 1].endMs ?: continue
            wbMs += (active[i].startMs - prevEnd).coerceAtLeast(0L)
        }
        val wb = (wbMs / 60_000.0).roundToInt()
        val mb = rec.brk.roundToInt()
        val nS = abs(ws - ms) > GAP_MERGE_MS
        val nE = abs(we - me) > GAP_MERGE_MS
        val nB = active.size >= 2 && abs(wb - mb) > COMPARE_DIFF_THRESHOLD_MINS
        if (!nS && !nE && !nB) return null
        return WifiReconciliation(
            day = day,
            record = rec,
            manualStartMs = ms,
            manualEndMs = me,
            manualBreakMins = mb,
            wifiStartMs = ws,
            wifiEndMs = we,
            wifiBreakMins = wb,
            startDiffers = nS,
            endDiffers = nE,
            breakDiffers = nB,
            keys = active.flatMap { it.keys }
        )
    }

    fun checkOpenShift(
        shift: Shift,
        sessions: List<WifiSession>,
        workIds: Set<String>,
        askedInKeys: Set<String>,
        askedOutKeys: Set<String>,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): WifiOpenCheckPrompt? {
        val workSessions = sessions.filter { isWorkId(it.networkId, workIds) }
        if (workSessions.isEmpty()) return null
        val shiftStartMs = runCatching {
            LocalDateTime.of(LocalDate.parse(shift.date), LocalTime.parse(shift.start))
                .atZone(zoneId).toInstant().toEpochMilli()
        }.getOrNull() ?: return null

        val kin = "${shift.date} ${shift.start}"
        if (kin !in askedInKeys) {
            val covering = workSessions.firstOrNull { s ->
                s.startMs <= shiftStartMs + 60_000L &&
                    (s.open || (s.endMs != null && s.endMs >= shiftStartMs - GAP_MERGE_MS))
            }
            if (covering != null && (shiftStartMs - covering.startMs) > GAP_MERGE_MS) {
                val diffMins = ((shiftStartMs - covering.startMs) / 60_000.0).roundToInt()
                return WifiOpenCheckPrompt.LateArrival(
                    shift = shift,
                    wifiStartMs = covering.startMs,
                    wifiDate = formatYmd(covering.startMs, zoneId),
                    wifiHm = formatHm(covering.startMs, zoneId),
                    diffMins = diffMins,
                    askKey = kin
                )
            }
        }

        val last = workSessions.filter { it.startMs >= shiftStartMs - GAP_MERGE_MS }.lastOrNull()
        val lastEnd = last?.endMs
        if (
            last != null &&
            !last.open &&
            !last.pending &&
            lastEnd != null &&
            lastEnd > shiftStartMs &&
            (nowMs - lastEnd) > 30L * 60_000L &&
            lastEnd.toString() !in askedOutKeys
        ) {
            val brkAtExit = (shift.brk + if (shift.breakAt > 0L) maxOf(0.0, (lastEnd - shift.breakAt) / 60_000.0) else 0.0).roundToInt()
            return WifiOpenCheckPrompt.ForgotCheckout(
                shift = shift,
                wifiEndMs = lastEnd,
                wifiHm = formatHm(lastEnd, zoneId),
                breakMinsAtExit = brkAtExit,
                askKey = lastEnd.toString()
            )
        }
        return null
    }

    fun recordFromSession(
        date: String,
        startMs: Long,
        endMs: Long,
        breakMins: Int,
        rate: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): RecordRow {
        val safeRate = rate.coerceIn(1, 10_000)
        val rawMins = ((endMs - startMs).coerceAtLeast(0L) / 60_000.0)
        val safeBreak = breakMins.coerceAtLeast(0).toDouble().let { if (it >= rawMins) 0.0 else it }
        val netMins = maxOf(0.0, rawMins - safeBreak)
        val roundedNet = kotlin.math.round(netMins * 10.0) / 10.0
        return RecordRow(
            batch = 0L,
            oldId = System.currentTimeMillis(),
            type = "work",
            date = date,
            startTime = formatHm(startMs, zoneId),
            endTime = formatHm(endMs, zoneId),
            brk = safeBreak,
            mins = roundedNet,
            rate = safeRate,
            cents = Money.cents((roundedNet / 60.0) * safeRate),
            remote = false,
            note = "من اقتراح الواي فاي",
            deletedAt = 0L
        )
    }

    fun encodeEvents(events: List<WifiEvent>): String = JSONArray().apply {
        events.takeLast(MAX_EVENTS).forEach { put(it.toJson()) }
    }.toString()

    fun decodeEvents(raw: String): List<WifiEvent> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(WifiEvent::fromJson)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeNetworks(list: List<SavedWorkNetwork>): String = JSONArray().apply {
        list.take(MAX_WORK_NETWORKS).forEach { put(it.toJson()) }
    }.toString()

    fun decodeNetworks(raw: String): List<SavedWorkNetwork> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(SavedWorkNetwork::fromJson)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }
}
