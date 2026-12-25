package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class AnalyticsTest {
    private fun rec(
        oldId: Long,
        date: String,
        type: String = "work",
        remote: Boolean = false,
        mins: Double = 0.0,
        rate: Int = 10,
        cents: Long = 0L,
        batch: Long = 0L,
        deletedAt: Long = 0L
    ) = RecordRow(
        batch = batch,
        oldId = oldId,
        type = type,
        date = date,
        startTime = "",
        endTime = "",
        brk = 0.0,
        mins = mins,
        rate = rate,
        cents = cents,
        remote = remote,
        note = "",
        deletedAt = deletedAt,
        n = oldId
    )

    private fun job(
        n: Long,
        date: String,
        dev: String,
        pr: String,
        cents: Long,
        remote: Boolean = false,
        rid: Long = 0L,
        batch: Long = 0L,
        deletedAt: Long = 0L,
        t: Long = n * 10L
    ) = JobRow(
        batch = batch,
        oldId = n,
        date = date,
        t = t,
        dev = dev,
        pr = pr,
        cents = cents,
        remote = remote,
        rid = rid,
        wage = -1L,
        deletedAt = deletedAt,
        ab = 0L,
        n = n
    )

    @Test
    fun periodStatsKeepsSumThenRoundAndHourlyDayAverage() {
        val records = listOf(
            rec(1, "2026-12-01", mins = 25.0, rate = 10),
            rec(2, "2026-12-01", mins = 25.0, rate = 10),
            rec(3, "2026-12-02", remote = true, cents = 3000L),
            rec(4, "2026-12-02", type = "adv", cents = 1000L),
            rec(5, "2026-12-03", mins = 120.0, rate = 10, deletedAt = 99L)
        )
        val s = Analytics.periodStats(records)
        assertEquals(2, s.workDays)
        assertEquals(1, s.hourlyDays)
        assertEquals(50, s.totalMinutes)
        assertEquals(833L, s.hourlyWorkCents)
        assertEquals(3000L, s.remoteWorkCents)
        assertEquals(3833L, s.workTotalCents)
        assertEquals(1000L, s.advancesCents)
        assertEquals(2833L, s.netCents)
        // Average daily hours must divide by hourlyDays (1), NOT workDays (2)
        assertEquals(50, s.avgMinsPerHourlyDay)
    }

    @Test
    fun weekComparisonCalculatesDeltaAndHighlightsPeak() {
        val today = LocalDate.of(2026, 12, 25)
        val records = listOf(
            rec(1, today.minusDays(10).toString(), mins = 180.0),
            rec(2, today.minusDays(2).toString(), mins = 240.0),
            rec(3, today.toString(), mins = 120.0)
        )
        val cmp = Analytics.weekComparison(records, today)
        assertEquals(7, cmp.bars.size)
        assertEquals(360, cmp.totalMinutes)
        assertEquals(180, cmp.prevTotalMinutes)
        assertEquals(180, cmp.deltaMinutes)
        assertTrue(cmp.bars.last().isToday)
        assertTrue(cmp.bars[4].isMax)
    }

    @Test
    fun balanceSeriesMatchesLiveDueAndExposesImportedGap() {
        val records = listOf(
            rec(1, "2026-12-01", mins = 60.0, rate = 10, batch = 1L),
            rec(2, "2026-12-05", type = "adv", cents = 200L, batch = 0L),
            rec(3, "2026-12-10", mins = 120.0, rate = 10, batch = 0L)
        )
        val payments = listOf(
            PaymentRow(id = 1L, paidAt = "2026-12-02", due = 1500L, received = 1000L, carryIn = 500L, remain = 500L, adj = 0L, n = 1L)
        )
        val pays = listOf(
            PayRow(batch = 1L, oldId = 1L, date = "2026-12-02", cents = 1000L, note = "", n = 1L)
        )
        val snap = Snapshot(
            header = "{}",
            currency = "DH",
            carry = 500L,
            records = records,
            payments = payments,
            pays = pays,
            jobs = emptyList(),
            oddRates = 0
        )
        // Day1: 500 + 1000 = 1500; Day2: 1500 - 1000 = 500; Day5: 500 - 200 = 300; Day10: 300 + 2000 = 2300
        val exact = Analytics.balanceSeries(snap, liveDueCents = 2300L)
        assertEquals(0L, exact.gapCents)
        assertEquals(listOf(1500L, 500L, 300L, 2300L), exact.points.map { it.cents })
        assertEquals(200L, exact.points[2].advancesCents)

        val shifted = Analytics.balanceSeries(snap, liveDueCents = 2400L)
        assertEquals(100L, shifted.gapCents)
        assertEquals(2400L, shifted.points.last().cents)
    }

    @Test
    fun calendarMonthUsesMondayStartAndCountsItems() {
        // 2026-12-01 is a Tuesday -> Monday start means 1 leading blank
        val ym = YearMonth.of(2026, 12)
        val records = listOf(
            rec(1, "2026-12-01", mins = 420.0),
            rec(2, "2026-12-01", remote = true, cents = 5000L),
            rec(3, "2026-12-02", type = "adv", cents = 1000L),
            rec(4, "2026-12-02", mins = 60.0, deletedAt = 10L)
        )
        val jobs = listOf(
            job(1, "2026-12-01", "iPhone 13", "شاشة", 8000L),
            job(2, "2026-12-01", "Samsung A52", "بطارية", 4000L),
            job(3, "2026-12-01", "Deleted", "x", 1000L, deletedAt = 1L)
        )
        val cal = Analytics.calendarMonth(ym, records, jobs, today = LocalDate.of(2026, 12, 10))
        assertEquals(1, cal.leadingBlanks)
        assertEquals(31, cal.days.size)
        val d1 = cal.days[0]
        assertEquals(420, d1.hourlyMinutes)
        assertTrue(d1.hasRemote)
        assertEquals(2, d1.jobsCount)
        assertEquals(2, cal.totalJobsCount)
        assertTrue(cal.days[1].hasAdvance)
        assertEquals(0, cal.days[1].hourlyMinutes)
    }

    @Test
    fun itemsStatsFixesShopPerHourAndGroupsProblemsAndDevices() {
        val records = listOf(
            // Day 1 has shop item + 2h work
            rec(1, "2026-12-01", mins = 120.0, rate = 10),
            // Day 2 has NO shop item (only settled remote) + 5h work -> must NOT inflate shop/hour denominator
            rec(2, "2026-12-02", mins = 300.0, rate = 10),
            rec(10, "2026-12-02", remote = true, cents = 5000L)
        )
        val jobs = listOf(
            job(1, "2026-12-01", "iPhone 13", "شاشة، بطارية", 10000L),
            job(2, "2026-12-01", "iphone 13", "شاشة", 6000L),
            job(3, "2026-12-02", "Pixel 7", "سوفتوير", 4000L, remote = true, rid = 10L),
            job(4, "2026-12-03", "Oppo A15", "شحن", 3000L, remote = true, rid = 0L)
        )
        val stats = Analytics.itemsStats(jobs, records, jobs, records)
        assertEquals(23000L, stats.totalCents)
        assertEquals(4, stats.count)
        assertEquals(16000L, stats.shopOnlyCents)
        assertEquals(120, stats.shopHoursMinutes)
        assertNotNull(stats.shopPerHourCents)
        assertEquals(8000L, stats.shopPerHourCents)
        assertEquals(2, stats.remoteCount)
        assertEquals(1, stats.remoteUncountedCount)
        assertEquals(5000L, stats.remoteWagesInRangeCents)
        // Problem breakdown: شاشة appears twice (16000)
        assertEquals("شاشة", stats.byProblem.first().label)
        assertEquals(2, stats.byProblem.first().count)
        assertEquals(16000L, stats.byProblem.first().totalCents)
        // Device breakdown merges iPhone 13 / iphone 13 case-insensitively
        assertEquals(2, stats.byDevice.first().count)
        assertEquals(16000L, stats.byDevice.first().totalCents)
    }
}
