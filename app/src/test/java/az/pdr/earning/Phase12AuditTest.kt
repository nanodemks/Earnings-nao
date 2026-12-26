package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class Phase12AuditTest {

    @Test
    fun zeroRecords_emptySnapshotHandledCleanly() {
        val empty = Snapshot(
            header = """{"currency":"DH","rate":10,"carry":0}""",
            currency = "DH",
            carry = 0L,
            records = emptyList(),
            payments = emptyList(),
            pays = emptyList(),
            jobs = emptyList(),
            oddRates = 0
        )
        val summary = Backup.summarize(empty)
        assertEquals(0L, summary.due)
        assertEquals(0L, summary.current.work)
        assertEquals(0L, summary.current.advances)
        assertEquals(0, summary.current.days)

        assertTrue(GlobalSearch.search(empty, "anything").isEmpty())
        assertTrue(GlobalSearch.search(empty, "").isEmpty())
        assertFalse(ShareFormatter.hasCsvContent(empty))
        assertFalse(ShareFormatter.hasCsvContent(null))

        val cal = Analytics.calendarMonth(
            YearMonth.of(2026, 12),
            emptyList(),
            emptyList()
        )
        assertTrue(cal.days.isNotEmpty())
        assertEquals(0, cal.stats.workDays)
        assertEquals(0L, cal.stats.workTotalCents)

        val exported = Backup.export(empty)
        val reparsed = Backup.parse(exported)
        assertTrue(reparsed.records.isEmpty())
        assertTrue(reparsed.jobs.isEmpty())
        assertTrue(reparsed.payments.isEmpty())
    }

    @Test
    fun largeDataset_2000RecordsAndJobs_exactAndFast() {
        val start = LocalDate.of(2024, 1, 1)
        val records = (0 until 1500).map { i ->
            val d = start.plusDays((i % 700).toLong()).toString()
            if (i % 5 == 0) {
                RecordRow(0L, i.toLong() + 1L, "adv", d, "", "", 0.0, 0.0, 10, 500L, false, "كريدي $i", 0L, n = i.toLong() + 1L)
            } else {
                // 25 mins @ 10 DH/h each -> tests exact sum-then-round over 1200 records
                RecordRow(0L, i.toLong() + 1L, "work", d, "09:00", "09:25", 0.0, 25.0, 10, 0L, false, "مهمة $i", 0L, n = i.toLong() + 1L)
            }
        }
        val jobs = (0 until 500).map { i ->
            val d = start.plusDays((i % 300).toLong()).toString()
            JobRow(0L, 10_000L + i, d, 1_760_000_000L + i, "Samsung A$i", "شاشة", 15_000L, false, 0L, -1L, 0L, 0L, n = i.toLong() + 1L)
        }
        val snap = Snapshot(
            header = """{"currency":"DH","rate":10,"carry":0}""",
            currency = "DH",
            carry = 0L,
            records = records,
            payments = emptyList(),
            pays = emptyList(),
            jobs = jobs,
            oddRates = 0
        )

        // 1200 work records * 25 mins = 30,000 mins = 500 hours * 10 DH = 5000.00 DH (500_000 cents)
        // 300 adv records * 5.00 DH = 1500.00 DH (150_000 cents)
        // Net due = 3500.00 DH (350_000 cents)
        val summary = Backup.summarize(snap)
        assertEquals(500_000L, summary.current.work)
        assertEquals(150_000L, summary.current.advances)
        assertEquals(350_000L, summary.due)

        val searchHits = GlobalSearch.search(snap, "Samsung A499", GlobalSearchFilter.JOBS)
        assertEquals(1, searchHits.size)

        val csv = ShareFormatter.buildCsv(snap)
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("Samsung A499"))
        assertTrue(ShareFormatter.hasCsvContent(snap))
    }

    @Test
    fun negativeAndLargeAmounts_noOverflowOrDrift() {
        val records = listOf(
            // Huge remote payment: 500,000.99 DH
            RecordRow(0L, 1L, "work", "2026-12-01", "", "", 0.0, 0.0, 10, 50_000_099L, true, "مشروع كبير", 0L, n = 1L),
            // Huge credit exceeding work when combined with negative carry
            RecordRow(0L, 2L, "adv", "2026-12-02", "", "", 0.0, 0.0, 10, 60_000_000L, false, "سلفة", 0L, n = 2L)
        )
        val due = Money.dueCents(carry = -10_000_000L, records = records)
        assertEquals(-19_999_901L, due)
        val formatted = Money.formatSigned(due, "DH")
        assertTrue(formatted.contains("−"))
        assertTrue(formatted.contains("199,999.01"))

        // Zero rate should be flagged odd and produce 0 cents
        val zeroRate = RecordRow(0L, 3L, "work", "2026-12-03", "09:00", "17:00", 0.0, 480.0, 0, 0L, false, "", 0L, n = 3L)
        assertTrue(Money.isRateOdd(zeroRate))
        assertEquals(0L, Money.recordPayCents(zeroRate))
    }

    @Test
    fun midnightCrossingShifts_exactDurationsAndOverlap() {
        assertEquals(270, workedMins("22:00", "02:30", 0))
        assertEquals(240, workedMins("22:00", "02:30", 30))
        assertEquals(30, workedMins("23:45", "00:15", 0))
        assertEquals(1440, workedMins("08:00", "08:00", 0))
        assertEquals(1380, workedMins("08:00", "08:00", 60))

        // Overlap detection across midnight
        val nightRec = RecordRow(0L, 1L, "work", "2026-12-10", "22:00", "02:00", 0.0, 240.0, 10, 0L, false, "", 0L, n = 1L)
        val overlap = Money.findOverlap(
            records = listOf(nightRec),
            editN = null,
            date = "2026-12-11",
            start = "01:00",
            end = "03:00",
            activeShift = null,
            nowTime = "10:00"
        )
        assertNotNull(overlap)

        // Break longer than elapsed shift clamps netMins to 0
        val shift = Shift(date = "2026-12-10", start = "22:00", brk = 500.0, breakAt = 0L)
        assertEquals(0, shift.netMins(shift.began() + 60 * 60_000L))
    }

    @Test
    fun whatsappPhoneValidationAndUrlBuilder() {
        assertEquals("212612345678", ShareFormatter.normalizeWhatsAppPhone("+212 612-345-678"))
        assertEquals("212612345678", ShareFormatter.normalizeWhatsAppPhone("00212 (612) 345678"))
        assertEquals("33612345678", ShareFormatter.normalizeWhatsAppPhone("33612345678"))

        assertNull(ShareFormatter.normalizeWhatsAppPhone(""))
        assertNull(ShareFormatter.normalizeWhatsAppPhone("12345"))
        assertNull(ShareFormatter.normalizeWhatsAppPhone("1234567890123456"))
        assertNull(ShareFormatter.normalizeWhatsAppPhone("javascript:alert(1)"))
        assertNull(ShareFormatter.normalizeWhatsAppPhone("212612345678?evil=1"))

        assertTrue(ShareFormatter.needsCountryCodeHint("0612345678"))
        assertFalse(ShareFormatter.needsCountryCodeHint("+212612345678"))
        assertFalse(ShareFormatter.needsCountryCodeHint("00212612345678"))

        val url = ShareFormatter.buildWhatsAppUrl("+212 612-345-678", "مرحباً كشف العمل: 100 DH")
        assertNotNull(url)
        assertTrue(url!!.startsWith("https://wa.me/212612345678?text="))
        assertFalse(url.contains(" "))
        assertTrue(url.contains("%20"))
        assertNull(ShareFormatter.buildWhatsAppUrl("bad-input!", "hi"))
    }
}
