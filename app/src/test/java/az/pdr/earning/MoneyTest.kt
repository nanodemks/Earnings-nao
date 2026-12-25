package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {
    private fun work(n: Long, date: String, start: String, end: String, mins: Double, rate: Int = 10, deletedAt: Long = 0) =
        RecordRow(0, n, "work", date, start, end, 0.0, mins, rate, 0, false, "", deletedAt, n)

    private fun remote(n: Long, date: String, cents: Long) =
        RecordRow(0, n, "work", date, "", "", 0.0, 0.0, 0, cents, true, "", 0, n)

    private fun adv(n: Long, date: String, cents: Long) =
        RecordRow(0, n, "adv", date, "", "", 0.0, 0.0, 0, cents, false, "", 0, n)

    @Test
    fun sumThenRoundMatchesBackup() {
        val list = listOf(
            work(1, "2026-01-01", "09:00", "09:25", 25.0, 10),
            work(2, "2026-01-01", "10:00", "10:25", 25.0, 10),
            remote(3, "2026-01-02", 3000L),
            adv(4, "2026-01-02", 550L)
        )
        assertEquals(833L, Money.hourlyWorkCents(list))
        assertEquals(3833L, Money.workTotalCents(list))
        assertEquals(3483L, Money.dueCents(200L, list))
        assertEquals(417L, Money.recordPayCents(list[0]))
    }

    @Test
    fun overlapDetectionHandlesTouchingAndDeleted() {
        val records = listOf(
            work(1, "2026-01-05", "09:00", "13:00", 240.0),
            work(2, "2026-01-05", "14:00", "16:00", 120.0, deletedAt = 12345L)
        )
        assertNull(Money.findOverlap(records, null, "2026-01-05", "13:00", "17:00", null, "18:00"))
        assertNull(Money.findOverlap(records, null, "2026-01-05", "14:00", "16:00", null, "18:00"))
        assertNull(Money.findOverlap(records, 1L, "2026-01-05", "10:00", "12:00", null, "18:00"))
        assertNotNull(Money.findOverlap(records, null, "2026-01-05", "12:00", "15:00", null, "18:00"))
        val shift = Shift("2026-01-05", "15:00")
        assertNotNull(Money.findOverlap(emptyList(), null, "2026-01-05", "14:00", "16:00", shift, "18:00"))
    }

    @Test
    fun overnightAndSameTimeSpan() {
        assertEquals(1440, workedMins("09:00", "09:00", 0))
        val records = listOf(work(1, "2026-01-05", "23:00", "02:00", 180.0))
        assertNotNull(Money.findOverlap(records, null, "2026-01-06", "01:00", "03:00", null, "10:00"))
        assertNull(Money.findOverlap(records, null, "2026-01-06", "02:00", "05:00", null, "10:00"))
    }

    @Test
    fun detectsOddRatesAndSignedFormat() {
        assertTrue(Money.isRateOdd(work(1, "2026-01-05", "09:00", "10:00", 60.0, rate = 0)))
        assertEquals(ltr("+15.5 DH"), Money.formatSigned(1550L, "DH"))
        assertEquals(ltr("−5.25 DH"), Money.formatSigned(-525L, "DH"))
    }
}
