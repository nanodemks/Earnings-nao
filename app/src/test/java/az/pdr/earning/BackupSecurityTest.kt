package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSecurityTest {

    @Test
    fun exportThenParseRoundTripsRecordsBatchesPaysJobsAndTrash() {
        val original = Snapshot(
            header = """{"currency":"MAD","carry":12.5,"rate":15}""",
            currency = "MAD",
            carry = 1250L,
            records = listOf(
                RecordRow(0L, 1L, "work", "2026-03-10", "09:00", "17:00", 0.0, 480.0, 15, 0L, false, "عمل بالمحل", 0L, 1L),
                RecordRow(0L, 2L, "work", "2026-03-11", "", "", 0.0, 0.0, 0, 5000L, true, "عن بعد", 0L, 2L),
                RecordRow(0L, 3L, "adv", "2026-03-11", "", "", 0.0, 0.0, 0, 2000L, false, "كريدي", 0L, 3L),
                RecordRow(100L, 4L, "work", "2026-02-01", "10:00", "14:00", 0.0, 240.0, 15, 0L, false, "مؤرشف", 0L, 4L),
                RecordRow(0L, 5L, "adv", "2026-03-09", "", "", 0.0, 0.0, 0, 500L, false, "محذوف", 999L, 5L)
            ),
            payments = listOf(
                PaymentRow(id = 100L, paidAt = "2026-02-15", due = 6000L, received = 5500L, carryIn = 0L, remain = 500L, adj = 0L, n = 1L)
            ),
            pays = listOf(
                PayRow(batch = 100L, oldId = 1L, date = "2026-02-15", cents = 3000L, note = "دفعة 1", n = 1L),
                PayRow(batch = 100L, oldId = 2L, date = "2026-02-16", cents = 2500L, note = "دفعة 2", n = 2L)
            ),
            jobs = listOf(
                JobRow(0L, 10L, "2026-03-11", 1000L, "iPhone 13", "شاشة", 15000L, false, 0L, -1L, 0L, 0L, 10L),
                JobRow(100L, 11L, "2026-02-01", 900L, "HP", "بطارية", 8000L, true, 4L, 6000L, 0L, 0L, 11L),
                JobRow(0L, 12L, "2026-03-08", 800L, "Samsung", "مايك", 4000L, false, 0L, -1L, 777L, 100L, 12L)
            ),
            oddRates = 0
        )

        val json = Backup.export(original)
        assertFalse(Backup.isEncrypted(json))

        val parsed = Backup.parse(json)
        val origSum = Backup.summarize(original)
        val parsedSum = Backup.summarize(parsed)

        assertEquals(origSum.currency, parsedSum.currency)
        assertEquals(origSum.carry, parsedSum.carry)
        assertEquals(origSum.due, parsedSum.due)
        assertEquals(origSum.current.records, parsedSum.current.records)
        assertEquals(origSum.current.work, parsedSum.current.work)
        assertEquals(origSum.current.advances, parsedSum.current.advances)
        assertEquals(origSum.archivedRecords, parsedSum.archivedRecords)
        assertEquals(origSum.items, parsedSum.items)
        assertEquals(origSum.archivedItems, parsedSum.archivedItems)
        assertEquals(origSum.trash, parsedSum.trash)
        assertEquals(1, parsed.payments.size)
        assertEquals(2, parsed.pays.size)
        assertEquals(1, parsed.jobs.count { it.deletedAt > 0L })
        assertEquals(100L, parsed.jobs.first { it.deletedAt > 0L }.ab)
        assertEquals(6000L, parsed.jobs.first { it.oldId == 11L }.wage)
    }

    @Test
    fun encryptAndDecryptRoundTripsWithFreshSaltAndIv() {
        val plain = """{"app":"earnings","version":5,"items":[]}"""
        val enc1 = Backup.encrypt(plain, "secret123", iterations = 100_000)
        val enc2 = Backup.encrypt(plain, "secret123", iterations = 100_000)

        assertTrue(Backup.isEncrypted(enc1))
        assertNotEquals(enc1, enc2) // random salt + IV
        assertEquals(plain, Backup.decrypt(enc1, "secret123"))

        var failed = false
        try {
            Backup.decrypt(enc1, "wrongpass")
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun pinCryptoHashesVerifiesAndLocksOutProperly() {
        assertTrue(PinCrypto.isValidPin("1234"))
        assertTrue(PinCrypto.isValidPin("123456"))
        assertFalse(PinCrypto.isValidPin("123"))
        assertFalse(PinCrypto.isValidPin("12ab"))

        val h1 = PinCrypto.hash("2580", iterations = 50_000)
        val h2 = PinCrypto.hash("2580", iterations = 50_000)
        assertNotEquals(h1, h2) // unique random salt
        assertTrue(h1.startsWith("p2$4$"))
        assertTrue(PinCrypto.verify("2580", h1, iterations = 50_000))
        assertFalse(PinCrypto.verify("2581", h1, iterations = 50_000))
        assertFalse(PinCrypto.verify("258000", h1, iterations = 50_000))
        assertEquals(4, PinCrypto.pinLength(h1))

        val h6 = PinCrypto.hash("135790", iterations = 50_000)
        assertEquals(6, PinCrypto.pinLength(h6))
        assertTrue(PinCrypto.verify("135790", h6, iterations = 50_000))

        assertEquals(0, PinCrypto.computeLockoutSeconds(1))
        assertEquals(0, PinCrypto.computeLockoutSeconds(4))
        assertEquals(30, PinCrypto.computeLockoutSeconds(5))
        assertEquals(60, PinCrypto.computeLockoutSeconds(10))
        assertEquals(600, PinCrypto.computeLockoutSeconds(100))
        assertEquals(600, PinCrypto.computeLockoutSeconds(200)) // capped at 10 min
    }
}
