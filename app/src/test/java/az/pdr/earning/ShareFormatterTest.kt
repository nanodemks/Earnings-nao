package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareFormatterTest {

    private fun workRec(
        date: String = "2026-03-10",
        oldId: Long = 1L,
        start: String = "09:00",
        end: String = "17:00",
        mins: Double = 480.0,
        rate: Int = 10,
        remote: Boolean = false,
        cents: Long = 0L,
        note: String = "",
        batch: Long = 0L,
        deletedAt: Long = 0L,
        n: Long = 1L
    ) = RecordRow(batch, oldId, "work", date, start, end, 0.0, mins, rate, cents, remote, note, deletedAt, n)

    private fun advRec(
        date: String = "2026-03-10",
        oldId: Long = 2L,
        cents: Long = 2000L,
        note: String = "سلفة",
        batch: Long = 0L,
        deletedAt: Long = 0L,
        n: Long = 2L
    ) = RecordRow(batch, oldId, "adv", date, "", "", 0.0, 0.0, 0, cents, false, note, deletedAt, n)

    private fun jobRow(
        date: String = "2026-03-11",
        oldId: Long = 10L,
        dev: String = "iPhone 13",
        pr: String = "شاشة",
        cents: Long = 15000L,
        remote: Boolean = false,
        rid: Long = 0L,
        batch: Long = 0L,
        deletedAt: Long = 0L,
        n: Long = 10L
    ) = JobRow(batch, oldId, date, 1000L, dev, pr, cents, remote, rid, -1L, deletedAt, 0L, n)

    @Test
    fun currentTextIncludesCarryDueAndSanitizesNotes() {
        val recs = listOf(
            workRec(note = "عمل *هام* _جداً_"),
            advRec(cents = 2500L, note = "سلفة ~سريعة~")
        )
        val req = ShareRequest(
            scope = ShareScope.CURRENT,
            title = "الفترة الحالية (غير مدفوعة)",
            subtitle = "سجلات الفترة الحالية",
            currency = "DH",
            records = recs,
            jobs = emptyList(),
            liveOldIds = setOf(1L, 2L),
            carryCents = 1000L,
            fileName = "test.pdf"
        )

        val text = ShareFormatter.buildText(req, ShareOptions(withDetail = true, hideCreditNet = false))
        assertTrue(text.contains("\u200F"))
        assertTrue(text.contains("المستحق الآن"))
        assertTrue(text.contains("65 DH")) // 80 + 10 - 25 = 65
        assertTrue(text.contains("مرحّل من الدفعة السابقة"))
        assertTrue(text.contains("عمل ×هام× ـجداًـ"))
        assertTrue(text.contains("سلفة ∼سريعة∼"))
        assertFalse(text.contains("—"))
    }

    @Test
    fun hideCreditNetOmitsCreditDueAndCreditRowsInTextAndPdf() {
        val recs = listOf(workRec(), advRec(cents = 2500L, note = "سلفة سرية"))
        val req = ShareRequest(
            scope = ShareScope.CURRENT,
            title = "الفترة الحالية",
            subtitle = "اختبار",
            currency = "DH",
            records = recs,
            jobs = emptyList(),
            liveOldIds = setOf(1L, 2L),
            carryCents = 500L,
            fileName = "test.pdf"
        )

        val opts = ShareOptions(withDetail = true, hideCreditNet = true)
        val text = ShareFormatter.buildText(req, opts)
        assertFalse(text.contains("الكريدي"))
        assertFalse(text.contains("المستحق الآن"))
        assertFalse(text.contains("سلفة سرية"))
        assertTrue(text.contains("80 DH"))

        val pdf = ShareFormatter.buildPdfData(req, opts)
        assertNull(pdf.keyLabel)
        assertTrue(pdf.extraRows.isEmpty())
        assertEquals(1, pdf.entries.size)
        assertFalse(pdf.metrics.any { it.label == "الكريدي" })
    }

    @Test
    fun jobsRespectIncludePricesAndJobOnlyDatesAndUncountedTag() {
        val recs = listOf(workRec(date = "2026-03-10", oldId = 1L))
        val jobs = listOf(
            jobRow(date = "2026-03-12", oldId = 11L, dev = "Samsung A52", pr = "بطارية", cents = 9000L, remote = false, n = 11L),
            jobRow(date = "2026-03-12", oldId = 12L, dev = "HP Laptop", pr = "بيوس", cents = 12000L, remote = true, rid = 0L, n = 12L)
        )
        val req = ShareRequest(
            scope = ShareScope.SUMMARY,
            title = "ملخص العمل",
            subtitle = "مارس 2026",
            currency = "DH",
            records = recs,
            jobs = jobs,
            liveOldIds = setOf(1L),
            fileName = "summary.pdf"
        )

        val withPrices = ShareFormatter.buildText(
            req,
            ShareOptions(withDetail = true, includeJobs = true, includeJobPrices = true)
        )
        assertTrue(withPrices.contains("Samsung A52"))
        assertTrue(withPrices.contains("غير محسوب"))
        assertTrue(withPrices.contains("90 DH"))
        assertTrue(withPrices.contains("210 DH"))

        val withoutPrices = ShareFormatter.buildText(
            req,
            ShareOptions(withDetail = true, includeJobs = true, includeJobPrices = false)
        )
        assertTrue(withoutPrices.contains("Samsung A52"))
        assertFalse(withoutPrices.contains("90 DH"))
        assertFalse(withoutPrices.contains("210 DH"))

        val pdf = ShareFormatter.buildPdfData(
            req,
            ShareOptions(withDetail = true, includeJobs = true, includeJobPrices = false)
        )
        assertEquals(2, pdf.jobEntries.size)
        assertTrue(pdf.jobEntries.all { it.amount.isEmpty() })
        assertNotNull(pdf.keyValue)
    }

    @Test
    fun allBatchesIgnoresHideCreditNetAndSumsReceived() {
        val b1 = PaymentRow(id = 100L, paidAt = "2026-02-01", due = 5000L, received = 5000L, carryIn = 0L, remain = 0L, adj = 0L, n = 1L)
        val b2 = PaymentRow(id = 101L, paidAt = "2026-03-01", due = 7000L, received = 6500L, carryIn = 0L, remain = 500L, adj = 0L, n = 2L)
        val req = ShareRequest(
            scope = ShareScope.ALL_BATCHES,
            title = "كشف الدفعات",
            subtitle = "2",
            currency = "DH",
            records = emptyList(),
            jobs = emptyList(),
            liveOldIds = emptySet(),
            allBatches = listOf(b2, b1),
            fileName = "batches.pdf"
        )

        val text = ShareFormatter.buildText(req, ShareOptions(withDetail = false, hideCreditNet = true))
        assertTrue(text.contains("مجموع المستلم"))
        assertTrue(text.contains("115 DH"))
        assertTrue(text.contains("بقي لك"))
    }

    @Test
    fun csvCellNeutralizesFormulaInjectionAndPreservesNumbers() {
        assertEquals("'=SUM(A1:A2)", ShareFormatter.csvCell("=SUM(A1:A2)"))
        assertEquals("'+cmd", ShareFormatter.csvCell("+cmd"))
        assertEquals("'@danger", ShareFormatter.csvCell("@danger"))
        assertEquals("'-notnum", ShareFormatter.csvCell("-notnum"))
        assertEquals("-42.5", ShareFormatter.csvCell("-42.5"))
        assertEquals("42", ShareFormatter.csvCell("42"))
        assertEquals("\"مرحبا, \"\"صديقي\"\"\"", ShareFormatter.csvCell("مرحبا, \"صديقي\""))
    }

    @Test
    fun buildCsvOutputsBomCrlfAndThreeSectionsExcludingTrash() {
        val snapshot = Snapshot(
            header = "{}",
            currency = "DH",
            carry = 0L,
            records = listOf(
                workRec(date = "2026-03-01", oldId = 1L, batch = 100L, n = 1L),
                advRec(date = "2026-03-05", oldId = 2L, cents = 1000L, note = "=evil", n = 2L),
                workRec(date = "2026-03-06", oldId = 3L, deletedAt = 999L, note = "deleted", n = 3L)
            ),
            payments = listOf(PaymentRow(100L, "2026-03-02", 8000L, 8000L, 0L, 0L, 0L, 1L)),
            pays = listOf(PayRow(100L, 1L, "2026-03-02", 8000L, "كاش", 1L)),
            jobs = listOf(
                jobRow(date = "2026-03-05", oldId = 10L, dev = "iPhone 12", pr = "شاشة", cents = 20000L, n = 10L),
                jobRow(date = "2026-03-05", oldId = 11L, dev = "Trashed", pr = "x", cents = 100L, deletedAt = 999L, n = 11L)
            ),
            oddRates = 0
        )

        assertTrue(ShareFormatter.hasCsvContent(snapshot))
        val csv = ShareFormatter.buildCsv(snapshot)
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\r\n\r\n"))
        assertTrue(csv.contains("التاريخ,النوع,البداية,النهاية"))
        assertTrue(csv.contains("تاريخ الاستلام,المبلغ المستلم (DH),الدفعة"))
        assertTrue(csv.contains("التاريخ,الجهاز,المشكلة,النوع,المبلغ (DH),الحالة,الفترة"))
        assertTrue(csv.contains("'=evil"))
        assertTrue(csv.contains("iPhone 12"))
        assertFalse(csv.contains("deleted"))
        assertFalse(csv.contains("Trashed"))
    }
}
