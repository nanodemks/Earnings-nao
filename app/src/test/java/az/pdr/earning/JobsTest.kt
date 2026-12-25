package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobsTest {
    private fun rec(
        oldId: Long,
        date: String,
        type: String = "work",
        remote: Boolean = false,
        amount: Double = 0.0,
        mins: Double = 0.0,
        rate: Int = 10,
        deletedAt: Long = 0L,
        batch: Long = 0L,
        n: Long = oldId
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
        cents = if (type == "work" && !remote) 0L else Money.cents(amount),
        remote = remote,
        note = "",
        deletedAt = deletedAt,
        n = n
    )

    private fun job(
        n: Long,
        date: String,
        dev: String = "iPhone 13",
        pr: String = "شاشة",
        cents: Long = 5000L,
        remote: Boolean = false,
        rid: Long = 0L,
        wage: Long = -1L,
        deletedAt: Long = 0L,
        t: Long = n * 100L,
        batch: Long = 0L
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
        wage = wage,
        deletedAt = deletedAt,
        ab = 0L,
        n = n
    )

    @Test
    fun problemParsingKeyAndTailSplitWork() {
        assertEquals(listOf("شاشة", "بطارية", "شحن"), Jobs.splitProblems("شاشة، بطارية + شحن /  "))
        assertEquals(Jobs.problemKey("شاشة، بطارية"), Jobs.problemKey("بطارية + شاشة"))
        val ts = Jobs.tailSplit("شاشة، بط")
        assertEquals("شاشة، ", ts.head)
        assertEquals("بط", ts.tail)
        assertEquals("شاشة بطارية", Jobs.cleanTag("شاشة، + بطارية/"))
    }

    @Test
    fun wagePartsAndDayRatioExcludeUncountedAndMultiDayRemote() {
        val records = listOf(
            rec(1, "2026-02-01", mins = 25.0, rate = 10),
            rec(2, "2026-02-01", mins = 25.0, rate = 10),
            rec(10, "2026-02-01", remote = true, amount = 30.0),
            rec(20, "2026-02-03", remote = true, amount = 50.0)
        )
        val jobs = listOf(
            // Normal local job on day 1
            job(1, "2026-02-01", cents = 2000L, remote = false),
            // Settled remote job, sole item for rid=10 on day 1
            job(2, "2026-02-01", cents = 4000L, remote = true, rid = 10L),
            // Uncounted remote job on day 1 (rid=0)
            job(3, "2026-02-01", cents = 9000L, remote = true, rid = 0L),
            // Multi-day linked remote group (rid=20 spans day 2 & day 3)
            job(4, "2026-02-02", cents = 3000L, remote = true, rid = 20L),
            job(5, "2026-02-03", cents = 3000L, remote = true, rid = 20L)
        )
        val liveIds = Jobs.liveRecordOldIds(records)
        val wp = Jobs.wageParts(records, jobs)

        // Sum-then-round hourly (50 mins * 10 / 60 = 833 cents) + single-day remote (3000 cents) = 3833
        assertEquals(3833L, wp.dayTotals["2026-02-01"])
        assertEquals(3000L, wp.dayRemote["2026-02-01"])
        assertTrue(2L in wp.attributedJobNs)
        assertFalse(4L in wp.attributedJobNs)
        assertFalse(5L in wp.attributedJobNs)

        val d1Ratio = Jobs.dayRatio("2026-02-01", jobs.filter { it.date == "2026-02-01" }, wp, liveIds)
        assertEquals(6000L, d1Ratio.countedCents)
        assertEquals(1, d1Ratio.uncountedCount)
        assertEquals(3833L, d1Ratio.wageCents)
        assertNotNull(d1Ratio.ratio)
        assertEquals(6000.0 / 3833.0, d1Ratio.ratio!!, 0.0001)

        // Multi-day remote group excluded from day 3 attribution
        val d3Ratio = Jobs.dayRatio("2026-02-03", jobs.filter { it.date == "2026-02-03" }, wp, liveIds)
        assertEquals(0L, d3Ratio.countedCents)
        assertNull(d3Ratio.ratio)
    }

    @Test
    fun displayWageForJobRespectsExplicitAndGroupSize() {
        val records = listOf(
            rec(10, "2026-02-01", remote = true, amount = 40.0),
            rec(20, "2026-02-02", remote = true, amount = 70.0)
        )
        val sole = job(1, "2026-02-01", remote = true, rid = 10L, wage = -1L)
        val g1 = job(2, "2026-02-02", remote = true, rid = 20L, wage = -1L)
        val g2 = job(3, "2026-02-02", remote = true, rid = 20L, wage = 2500L)
        val wp = Jobs.wageParts(records, listOf(sole, g1, g2))

        assertEquals(4000L, Jobs.displayWageForJob(sole, wp))
        assertNull(Jobs.displayWageForJob(g1, wp))
        assertEquals(2500L, Jobs.displayWageForJob(g2, wp))
    }

    @Test
    fun suggestRespectsHiddenAlreadyEnteredAndPrefixPriority() {
        val jobs = listOf(
            job(1, "2026-02-01", pr = "شاشة"),
            job(2, "2026-02-02", pr = "بطارية"),
            job(3, "2026-02-03", pr = "تبديل شاشة"),
            job(4, "2026-02-04", pr = "شاشة داخلية"),
            job(5, "2026-02-05", pr = "شاشة خارجية", deletedAt = 1L),
            job(6, "2026-02-06", pr = "شاشة أصلية")
        )
        val hidden = setOf(Jobs.normKey("شاشة أصلية"))
        // "شاشة، شا" -> excludes "شاشة" (already entered), "شاشة أصلية" (hidden), deleted job,
        // and ranks prefix match ("شاشة داخلية") ahead of substring match ("تبديل شاشة")
        val suggested = Jobs.suggest(jobs, TagKind.PROBLEM, "شاشة، شا", hidden)
        assertEquals(listOf("شاشة داخلية", "تبديل شاشة"), suggested.map { it.label })
    }

    @Test
    fun lastPriceDuplicateAndRemoteNoteTruncation() {
        val j1 = job(1, "2026-02-01", dev = "Samsung A52", pr = "شاشة", cents = 12000L, t = 100L)
        val j2 = job(2, "2026-02-02", dev = "samsung a52", pr = "شاشة", cents = 14000L, t = 200L)
        val j3 = job(3, "2026-02-03", dev = "Samsung A52", pr = "شاشة", cents = 16000L, t = 300L, deletedAt = 5L)
        val all = listOf(j1, j2, j3)

        assertEquals(14000L, Jobs.lastPrice(all, excludeN = 0L, dev = "Samsung A52", pr = "شاشة"))
        assertEquals(12000L, Jobs.lastPrice(all, excludeN = 2L, dev = "Samsung A52", pr = "شاشة"))
        assertTrue(Jobs.hasDuplicate(all, "2026-02-02", "Samsung A52", "شاشة", 14000L))
        assertFalse(Jobs.hasDuplicate(all, "2026-02-03", "Samsung A52", "شاشة", 16000L))

        val many = (1..20).map { job(it.toLong(), "2026-02-01", dev = "DeviceNumber$it", pr = "مشكلة طويلة رقم $it") }
        val note = Jobs.remoteNote(many)
        assertTrue(note.endsWith(" …"))
        assertTrue(note.length <= 152)
    }

    @Test
    fun renameOrMergeJobDeduplicatesProblems() {
        val j = job(1, "2026-02-01", dev = "iPhone 13", pr = "شاشه، بطارية، شاشة")
        val renamedDev = Jobs.renameOrMergeJob(j, TagKind.DEVICE, Jobs.normKey("iphone 13"), "iPhone 13 Pro")
        assertEquals("iPhone 13 Pro", renamedDev?.dev)

        val mergedPr = Jobs.renameOrMergeJob(j, TagKind.PROBLEM, Jobs.normKey("شاشه"), "شاشة")
        assertEquals("شاشة، بطارية", mergedPr?.pr)

        assertNull(Jobs.renameOrMergeJob(j, TagKind.PROBLEM, Jobs.normKey("كاميرا"), "عدسة"))
    }
}
