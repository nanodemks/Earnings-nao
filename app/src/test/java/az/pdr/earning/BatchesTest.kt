package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchesTest {
    private fun job(n: Long, remote: Boolean, rid: Long, deletedAt: Long = 0L) =
        JobRow(0, n, "2026-01-05", n, "dev", "pr", 1000L, remote, rid, -1L, deletedAt, 0L, n)

    private fun rec(n: Long, oldId: Long, deletedAt: Long = 0L) =
        RecordRow(0, oldId, "work", "2026-01-05", "09:00", "17:00", 0.0, 480.0, 10, 0L, false, "", deletedAt, n)

    @Test
    fun jobMigrationMovesNormalAndLinkedRemoteOnly() {
        val records = listOf(rec(1, oldId = 100L), rec(2, oldId = 200L, deletedAt = 1L))
        val jobs = listOf(
            job(1, remote = false, rid = 0L),
            job(2, remote = true, rid = 100L),
            job(3, remote = true, rid = 200L),
            job(4, remote = true, rid = 0L)
        )
        val plan = Batches.planJobMigration(jobs, records)
        assertEquals(setOf(1L, 2L), plan.movedJobIds)
        assertEquals(2, plan.stayingRemoteCount)
    }

    @Test
    fun reconcileSubPaysPropagatesDeltaToLaterBatchesAndCarry() {
        val b1 = PaymentRow(id = 1L, paidAt = "2026-01-10", due = 10000L, received = 8000L, carryIn = 0L, remain = 2000L, adj = 0L, n = 1L)
        val b2 = PaymentRow(id = 2L, paidAt = "2026-01-20", due = 5000L, received = 5000L, carryIn = 2000L, remain = 0L, adj = 0L, n = 2L)
        val b3 = PaymentRow(id = 3L, paidAt = "2026-01-30", due = 4000L, received = 3000L, carryIn = 0L, remain = 1000L, adj = 0L, n = 3L)

        val newPays = listOf(
            PayRow(batch = 1L, oldId = 11L, date = "2026-01-08", cents = 5000L, note = "نقد"),
            PayRow(batch = 1L, oldId = 12L, date = "2026-01-12", cents = 4500L, note = "تحويل")
        )
        val res = Batches.reconcileSubPays(listOf(b1, b2, b3), targetId = 1L, updatedSubPays = newPays, currentCarryCents = 1000L)
        assertNotNull(res)
        res!!
        assertEquals(1500L, res.deltaCents)
        assertEquals("2026-01-08", res.updatedPayment.paidAt)
        assertEquals(9500L, res.updatedPayment.received)
        assertEquals(500L, res.updatedPayment.remain)
        assertEquals(-1500L, res.nextPayments[0].adj)
        assertEquals(-1500L, res.nextPayments[0].remain)
        assertEquals(5000L, res.nextPayments[0].due)
        assertEquals(-1500L, res.nextPayments[1].adj)
        assertEquals(-500L, res.nextPayments[1].remain)
        assertEquals(-500L, res.newCarryCents)
    }

    @Test
    fun remKindAndUndoCarryMatchRules() {
        val b1 = PaymentRow(1L, "2026-01-10", 1000L, 500L, 0L, 500L, 0L, 1L)
        val b2 = PaymentRow(2L, "2026-01-20", 1000L, 1000L, 500L, 0L, 0L, 2L)
        val b3 = PaymentRow(3L, "2026-01-30", 1000L, 900L, 0L, 100L, -200L, 3L)
        val ordered = listOf(b1, b2, b3)
        assertEquals(RemKind.CARRIED, Batches.remKind(ordered, 0))
        assertEquals(RemKind.CARRIED, Batches.remKind(ordered, 1))
        assertEquals(RemKind.LAST, Batches.remKind(ordered, 2))
        assertEquals(-200L, Batches.undoCarryCents(b3))
        assertEquals(500L, Batches.undoCarryCents(b2))
        assertTrue(Batches.formatRemainMessage(0L, "DH").contains("مسدّدة"))
    }
}
