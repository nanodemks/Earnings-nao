package az.pdr.earning

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class SummaryMode(val label: String) {
    CURRENT("الحالية"),
    MONTH("هذا الشهر"),
    WEEK("7 أيام"),
    ALL("الكل"),
    CUSTOM("مخصص")
}

enum class SummarySubTab(val label: String) {
    WORK("العمل"),
    ITEMS("العناصر")
}

enum class BalanceRange(val label: String) {
    CURRENT("الدفعة الحالية"),
    DAYS_30("30 يوماً"),
    ALL("الكل")
}

enum class ItemsBreakdownKind(val label: String) {
    PROBLEM("حسب المشكلة"),
    DEVICE("حسب الجهاز")
}

data class PeriodStats(
    val workDays: Int,
    val hourlyDays: Int,
    val totalMinutes: Int,
    val hourlyWorkCents: Long,
    val remoteWorkCents: Long,
    val workTotalCents: Long,
    val advancesCents: Long,
    val netCents: Long,
    val avgPayPerDayCents: Long,
    val avgMinsPerHourlyDay: Int
)

data class DayHoursBar(
    val date: String,
    val label: String,
    val minutes: Int,
    val isToday: Boolean,
    val isMax: Boolean
)

data class WeekComparison(
    val bars: List<DayHoursBar>,
    val totalMinutes: Int,
    val prevTotalMinutes: Int,
    val deltaMinutes: Int
)

data class BalancePoint(
    val date: String,
    val cents: Long,
    val advancesCents: Long
)

data class BalanceSeriesResult(
    val points: List<BalancePoint>,
    val gapCents: Long
)

data class CalendarDayCell(
    val date: String,
    val dayOfMonth: Int,
    val hourlyMinutes: Int,
    val hasRemote: Boolean,
    val hasAdvance: Boolean,
    val jobsCount: Int,
    val isToday: Boolean,
    val isPast: Boolean,
    val unloggedWifi: WifiDaySuggestion? = null
)

data class CalendarMonth(
    val yearMonth: YearMonth,
    val leadingBlanks: Int,
    val days: List<CalendarDayCell>,
    val stats: PeriodStats,
    val totalJobsCount: Int,
    val unloggedWifiCount: Int = 0
)

data class BreakdownRow(
    val key: String,
    val label: String,
    val count: Int,
    val totalCents: Long,
    val avgCents: Long
)

data class DayWageVsItems(
    val date: String,
    val label: String,
    val wageCents: Long,
    val itemsCents: Long
)

data class ItemsPeriodStats(
    val totalCents: Long,
    val count: Int,
    val avgCents: Long,
    val maxCents: Long,
    val comparedItemsCents: Long,
    val comparedWageCents: Long,
    val ratio: Double?,
    val shopOnlyCents: Long,
    val shopHoursMinutes: Int,
    val shopPerHourCents: Long?,
    val bestDate: String?,
    val bestCents: Long,
    val dailyBars: List<DayWageVsItems>,
    val remoteCount: Int,
    val remoteTotalCents: Long,
    val remoteUncountedCount: Int,
    val remoteWagesInRangeCents: Long,
    val byProblem: List<BreakdownRow>,
    val byDevice: List<BreakdownRow>
)

object Analytics {
    val calendarWeekdays = listOf("إث", "ثل", "أر", "خم", "جم", "سب", "أح")

    fun defaultRangeFor(
        mode: SummaryMode,
        currentRecords: List<RecordRow>,
        today: LocalDate = LocalDate.now()
    ): Pair<LocalDate?, LocalDate?> = when (mode) {
        SummaryMode.CURRENT -> {
            val first = currentRecords
                .asSequence()
                .filter { it.deletedAt == 0L && it.batch == 0L && it.date.isNotBlank() }
                .map { it.date }
                .minOrNull()
            val from = first?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
            from to today
        }
        SummaryMode.MONTH -> today.withDayOfMonth(1) to today
        SummaryMode.WEEK -> today.minusDays(6) to today
        SummaryMode.ALL -> null to null
        SummaryMode.CUSTOM -> null to null
    }

    fun filterRecords(
        allRecords: List<RecordRow>,
        mode: SummaryMode,
        from: LocalDate?,
        to: LocalDate?
    ): List<RecordRow> {
        val live = allRecords.filter { it.deletedAt == 0L }
        if (mode == SummaryMode.CURRENT) return live.filter { it.batch == 0L }
        if (mode == SummaryMode.ALL) return live
        val fromKey = from?.toString()
        val toKey = to?.toString()
        return live.filter { r ->
            (fromKey == null || r.date >= fromKey) && (toKey == null || r.date <= toKey)
        }
    }

    fun filterJobs(
        allJobs: List<JobRow>,
        mode: SummaryMode,
        from: LocalDate?,
        to: LocalDate?
    ): List<JobRow> {
        val live = allJobs.filter { it.deletedAt == 0L }
        if (mode == SummaryMode.CURRENT) return live.filter { it.batch == 0L }
        if (mode == SummaryMode.ALL) return live
        val fromKey = from?.toString()
        val toKey = to?.toString()
        return live.filter { j ->
            (fromKey == null || j.date >= fromKey) && (toKey == null || j.date <= toKey)
        }
    }

    fun periodStats(records: List<RecordRow>): PeriodStats {
        val live = records.filter { it.deletedAt == 0L }
        val hourlyCents = Money.hourlyWorkCents(live)
        val remoteCents = Money.remoteWorkCents(live)
        val workTotal = hourlyCents + remoteCents
        val advances = Money.advancesCents(live)
        val workDays = live.asSequence()
            .filter { it.type == "work" && it.date.isNotBlank() }
            .map { it.date }
            .toSet()
            .size
        val hourlyDays = live.asSequence()
            .filter { it.type == "work" && !it.remote && it.date.isNotBlank() }
            .map { it.date }
            .toSet()
            .size
        val mins = Money.totalMinutes(live).roundToInt()
        val avgPay = if (workDays > 0) (workTotal.toDouble() / workDays).roundToLong() else 0L
        val avgMins = if (hourlyDays > 0) (mins.toDouble() / hourlyDays).roundToInt() else 0
        return PeriodStats(
            workDays = workDays,
            hourlyDays = hourlyDays,
            totalMinutes = mins,
            hourlyWorkCents = hourlyCents,
            remoteWorkCents = remoteCents,
            workTotalCents = workTotal,
            advancesCents = advances,
            netCents = workTotal - advances,
            avgPayPerDayCents = avgPay,
            avgMinsPerHourlyDay = avgMins
        )
    }

    fun weekComparison(
        allRecords: List<RecordRow>,
        today: LocalDate = LocalDate.now()
    ): WeekComparison {
        val liveWork = allRecords.filter { it.deletedAt == 0L && it.type == "work" }
        val minsByDate = mutableMapOf<String, Double>()
        liveWork.forEach { r ->
            if (r.date.isNotBlank()) minsByDate[r.date] = (minsByDate[r.date] ?: 0.0) + r.mins
        }

        val last7Dates = (6L downTo 0L).map { today.minusDays(it) }
        val rawMins = last7Dates.map { d -> (minsByDate[d.toString()] ?: 0.0).roundToInt() }
        val maxMins = rawMins.maxOrNull() ?: 0
        val distinctNonZero = rawMins.filter { it > 0 }.toSet().size

        val bars = last7Dates.mapIndexed { idx, d ->
            val m = rawMins[idx]
            val weekday = shortWeekday(d)
            DayHoursBar(
                date = d.toString(),
                label = weekday,
                minutes = m,
                isToday = d == today,
                isMax = m > 0 && m == maxMins && distinctNonZero > 1
            )
        }

        val total = rawMins.sum()
        val prevStart = today.minusDays(13).toString()
        val prevEnd = today.minusDays(7).toString()
        val prevTotal = minsByDate.entries
            .filter { (d, _) -> d in prevStart..prevEnd }
            .sumOf { it.value }
            .roundToInt()

        return WeekComparison(
            bars = bars,
            totalMinutes = total,
            prevTotalMinutes = prevTotal,
            deltaMinutes = total - prevTotal
        )
    }

    private fun shortWeekday(date: LocalDate): String = when (date.dayOfWeek.value) {
        1 -> "إث"
        2 -> "ثل"
        3 -> "أر"
        4 -> "خم"
        5 -> "جم"
        6 -> "سب"
        else -> "أح"
    }

    fun balanceSeries(snapshot: Snapshot, liveDueCents: Long): BalanceSeriesResult {
        val deltaByDate = mutableMapOf<String, Long>()
        val advByDate = mutableMapOf<String, Long>()
        val liveRecords = snapshot.records.filter { it.deletedAt == 0L && it.date.isNotBlank() }

        liveRecords.groupBy { it.date }.forEach { (date, dayRecs) ->
            val work = Money.workTotalCents(dayRecs)
            val adv = Money.advancesCents(dayRecs)
            deltaByDate[date] = (deltaByDate[date] ?: 0L) + work - adv
            if (adv > 0L) advByDate[date] = (advByDate[date] ?: 0L) + adv
        }

        val orderedPayments = Batches.sortPayments(snapshot.payments)
        val paysByBatch = snapshot.pays.groupBy { it.batch }
        orderedPayments.forEach { batch ->
            val subPays = paysByBatch[batch.id].orEmpty().ifEmpty {
                listOf(PayRow(batch.id, 1L, batch.paidAt, batch.received, ""))
            }
            subPays.forEach { p ->
                if (p.date.isNotBlank()) {
                    deltaByDate[p.date] = (deltaByDate[p.date] ?: 0L) - p.cents
                }
            }
        }

        var bal = orderedPayments.firstOrNull()?.carryIn ?: snapshot.carry
        val rawPoints = deltaByDate.keys.sorted().map { date ->
            bal += deltaByDate[date] ?: 0L
            BalancePoint(date = date, cents = bal, advancesCents = advByDate[date] ?: 0L)
        }
        val gap = if (rawPoints.isEmpty()) 0L else liveDueCents - rawPoints.last().cents
        val aligned = if (gap == 0L) rawPoints else rawPoints.map { it.copy(cents = it.cents + gap) }
        return BalanceSeriesResult(points = aligned, gapCents = gap)
    }

    fun filterBalancePoints(
        points: List<BalancePoint>,
        range: BalanceRange,
        allRecords: List<RecordRow>,
        today: LocalDate = LocalDate.now()
    ): List<BalancePoint> = when (range) {
        BalanceRange.CURRENT -> {
            val from = allRecords
                .asSequence()
                .filter { it.deletedAt == 0L && it.batch == 0L && it.date.isNotBlank() }
                .map { it.date }
                .minOrNull()
            if (from == null) emptyList() else points.filter { it.date >= from }
        }
        BalanceRange.DAYS_30 -> {
            val from = today.minusDays(29).toString()
            points.filter { it.date >= from }
        }
        BalanceRange.ALL -> points
    }

    fun calendarMonth(
        yearMonth: YearMonth,
        allRecords: List<RecordRow>,
        allJobs: List<JobRow>,
        today: LocalDate = LocalDate.now(),
        unloggedWifiByDate: Map<String, WifiDaySuggestion> = emptyMap()
    ): CalendarMonth {
        val prefix = yearMonth.toString()
        val monthRecords = allRecords.filter { it.deletedAt == 0L && it.date.startsWith(prefix) }
        val monthJobs = allJobs.filter { it.deletedAt == 0L && it.date.startsWith(prefix) }
        val recsByDate = monthRecords.groupBy { it.date }
        val jobsByDate = monthJobs.groupBy { it.date }
        val leadingBlanks = yearMonth.atDay(1).dayOfWeek.value - 1
        val days = (1..yearMonth.lengthOfMonth()).map { dom ->
            val d = yearMonth.atDay(dom)
            val key = d.toString()
            val list = recsByDate[key].orEmpty()
            val hourlyMins = list
                .filter { it.type == "work" && !it.remote }
                .sumOf { it.mins }
                .roundToInt()
            val hasWorkRecord = list.any { it.type == "work" }
            val unlogged = if (!hasWorkRecord) unloggedWifiByDate[key] else null
            CalendarDayCell(
                date = key,
                dayOfMonth = dom,
                hourlyMinutes = hourlyMins,
                hasRemote = list.any { it.type == "work" && it.remote },
                hasAdvance = list.any { it.type != "work" },
                jobsCount = jobsByDate[key]?.size ?: 0,
                isToday = d == today,
                isPast = d.isBefore(today),
                unloggedWifi = unlogged
            )
        }
        return CalendarMonth(
            yearMonth = yearMonth,
            leadingBlanks = leadingBlanks,
            days = days,
            stats = periodStats(monthRecords),
            totalJobsCount = monthJobs.size,
            unloggedWifiCount = days.count { it.unloggedWifi != null }
        )
    }

    fun itemsStats(
        periodJobs: List<JobRow>,
        periodRecords: List<RecordRow>,
        allJobs: List<JobRow>,
        allRecords: List<RecordRow>
    ): ItemsPeriodStats {
        val liveJobs = periodJobs.filter { it.deletedAt == 0L }
        val liveRecs = periodRecords.filter { it.deletedAt == 0L }
        val total = liveJobs.sumOf { it.cents }
        val count = liveJobs.size
        val avg = if (count > 0) (total.toDouble() / count).roundToLong() else 0L
        val max = liveJobs.maxOfOrNull { it.cents } ?: 0L

        val liveOldIds = Jobs.liveRecordOldIds(allRecords)
        val wp = Jobs.wageParts(allRecords, allJobs)

        val comparedByDate = mutableMapOf<String, Long>()
        liveJobs.filter { !it.remote || it.n in wp.attributedJobNs }.forEach { j ->
            comparedByDate[j.date] = (comparedByDate[j.date] ?: 0L) + j.cents
        }
        val comparedItems = comparedByDate.values.sum()
        val comparedWage = comparedByDate.keys.sumOf { wp.dayTotals[it] ?: 0L }
        val ratio = if (comparedWage > 0L && comparedItems > 0L) {
            comparedItems.toDouble() / comparedWage.toDouble()
        } else null

        val shopJobs = liveJobs.filter { !it.remote }
        val shopDates = shopJobs.map { it.date }.toSet()
        val shopOnly = shopJobs.sumOf { it.cents }
        val shopHoursMins = liveRecs
            .filter { it.type == "work" && !it.remote && it.date in shopDates }
            .sumOf { it.mins }
            .roundToInt()
        val shopPerHour = if (shopHoursMins > 0 && shopOnly > 0L) {
            ((shopOnly.toDouble() * 60.0) / shopHoursMins).roundToLong()
        } else null

        val bestEntry = comparedByDate.maxByOrNull { it.value }
        val last7Dates = comparedByDate.keys.sorted().takeLast(7)
        val dailyBars = last7Dates.map { d ->
            val label = runCatching {
                val parsed = LocalDate.parse(d)
                "${parsed.dayOfMonth}/${parsed.monthValue}"
            }.getOrDefault(d)
            DayWageVsItems(
                date = d,
                label = label,
                wageCents = wp.dayTotals[d] ?: 0L,
                itemsCents = comparedByDate[d] ?: 0L
            )
        }

        val remoteJobs = liveJobs.filter { it.remote }
        val remoteUncounted = remoteJobs.count { !Jobs.isSettled(it, liveOldIds) }
        val remoteWages = Money.remoteWorkCents(liveRecs)

        return ItemsPeriodStats(
            totalCents = total,
            count = count,
            avgCents = avg,
            maxCents = max,
            comparedItemsCents = comparedItems,
            comparedWageCents = comparedWage,
            ratio = ratio,
            shopOnlyCents = shopOnly,
            shopHoursMinutes = shopHoursMins,
            shopPerHourCents = shopPerHour,
            bestDate = bestEntry?.key,
            bestCents = bestEntry?.value ?: 0L,
            dailyBars = dailyBars,
            remoteCount = remoteJobs.size,
            remoteTotalCents = remoteJobs.sumOf { it.cents },
            remoteUncountedCount = remoteUncounted,
            remoteWagesInRangeCents = remoteWages,
            byProblem = buildBreakdown(liveJobs, ItemsBreakdownKind.PROBLEM),
            byDevice = buildBreakdown(liveJobs, ItemsBreakdownKind.DEVICE)
        )
    }

    private fun buildBreakdown(jobs: List<JobRow>, kind: ItemsBreakdownKind): List<BreakdownRow> {
        data class Acc(var label: String, var latestT: Long, var count: Int, var total: Long)
        val map = mutableMapOf<String, Acc>()
        jobs.forEach { j ->
            val names = if (kind == ItemsBreakdownKind.DEVICE) {
                listOf(j.dev.trim()).filter { it.isNotEmpty() }
            } else {
                Jobs.splitProblems(j.pr)
            }
            names.forEach { name ->
                val key = Jobs.normKey(name)
                if (key.isEmpty()) return@forEach
                val acc = map[key]
                if (acc == null) {
                    map[key] = Acc(name, j.t, 1, j.cents)
                } else {
                    if (j.t >= acc.latestT) {
                        acc.latestT = j.t
                        acc.label = name
                    }
                    acc.count++
                    acc.total += j.cents
                }
            }
        }
        return map.entries
            .map { (k, a) ->
                BreakdownRow(
                    key = k,
                    label = a.label,
                    count = a.count,
                    totalCents = a.total,
                    avgCents = if (a.count > 0) (a.total.toDouble() / a.count).roundToLong() else 0L
                )
            }
            .sortedWith(compareByDescending<BreakdownRow> { it.totalCents }.thenByDescending { it.count })
            .take(8)
    }

    fun compactAmount(cents: Long): String {
        val v = cents / 100.0
        val a = kotlin.math.abs(v)
        val s = if (a >= 1000.0) {
            val k = (a / 100.0).roundToLong() / 10.0
            if (k % 1.0 == 0.0) "${k.toLong()}k" else String.format(Locale.US, "%.1fk", k)
        } else {
            a.roundToLong().toString()
        }
        return if (v < 0) "−$s" else s
    }

    fun formatMonthTitle(yearMonth: YearMonth): String {
        val names = listOf(
            "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
            "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
        )
        return "${names[yearMonth.monthValue - 1]} ${yearMonth.year}"
    }

    fun formatHoursMinutesCompact(mins: Int): String {
        val m = mins.coerceAtLeast(0)
        return "${m / 60}:${(m % 60).toString().padStart(2, '0')}"
    }
}
