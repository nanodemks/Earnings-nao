package az.pdr.earning

enum class RemKind { LAST, CARRIED, OLD }

data class BatchUpdate(
    val updatedPayment: PaymentRow,
    val nextPayments: List<PaymentRow>,
    val deltaCents: Long,
    val newCarryCents: Long
)

data class BatchMigrationPlan(
    val movedJobIds: Set<Long>,
    val stayingRemoteCount: Int
)

object Batches {
    fun sortPayments(payments: List<PaymentRow>): List<PaymentRow> =
        payments.sortedWith(compareBy<PaymentRow>({ it.paidAt }, { it.id }, { it.n }))

    fun sortSubPays(pays: List<PayRow>): List<PayRow> =
        pays.sortedWith(compareBy<PayRow>({ it.date }, { it.oldId }, { it.n }))

    fun remKind(ordered: List<PaymentRow>, index: Int): RemKind {
        val next = ordered.getOrNull(index + 1) ?: return RemKind.LAST
        return if (next.carryIn != 0L || next.adj != 0L) RemKind.CARRIED else RemKind.OLD
    }

    fun planJobMigration(
        currentJobs: List<JobRow>,
        allRecords: List<RecordRow>
    ): BatchMigrationPlan {
        val liveRecordOldIds = allRecords
            .asSequence()
            .filter { it.deletedAt == 0L && it.oldId != 0L }
            .map { it.oldId }
            .toSet()
        val liveCurrentJobs = currentJobs.filter { it.batch == 0L && it.deletedAt == 0L }
        val moved = liveCurrentJobs
            .filter { !it.remote || (it.rid != 0L && it.rid in liveRecordOldIds) }
            .map { it.n }
            .toSet()
        return BatchMigrationPlan(
            movedJobIds = moved,
            stayingRemoteCount = liveCurrentJobs.size - moved.size
        )
    }

    fun latestWorkDate(records: List<RecordRow>): String? =
        records.asSequence()
            .filter { it.type == "work" && it.deletedAt == 0L && it.date.isNotBlank() }
            .maxOfOrNull { it.date }

    fun reconcileSubPays(
        orderedPayments: List<PaymentRow>,
        targetId: Long,
        updatedSubPays: List<PayRow>,
        currentCarryCents: Long
    ): BatchUpdate? {
        val idx = orderedPayments.indexOfFirst { it.id == targetId }
        if (idx < 0) return null
        val target = orderedPayments[idx]
        val sortedPays = sortSubPays(updatedSubPays)
        val newReceived = sortedPays.sumOf { it.cents }
        val delta = newReceived - target.received
        val newPaidAt = sortedPays.firstOrNull()?.date?.takeIf { it.isNotBlank() } ?: target.paidAt
        val updatedTarget = target.copy(
            paidAt = newPaidAt,
            received = newReceived,
            remain = target.due - newReceived
        )
        val shifted = orderedPayments.drop(idx + 1).map { later ->
            if (delta == 0L) later
            else later.copy(
                adj = later.adj - delta,
                remain = later.remain - delta
            )
        }
        return BatchUpdate(
            updatedPayment = updatedTarget,
            nextPayments = shifted,
            deltaCents = delta,
            newCarryCents = currentCarryCents - delta
        )
    }

    fun undoCarryCents(last: PaymentRow): Long = last.carryIn + last.adj

    fun formatRemainMessage(remainCents: Long, currency: String, prefix: String = ""): String = when {
        remainCents == 0L -> "${prefix}مسدّدة بالكامل، لا يوجد فرق."
        remainCents > 0L -> "${prefix}بقي لك ${Money.format(remainCents, currency)} ويُرحَّل إلى الفترة الجديدة."
        else -> "${prefix}استلمت زيادة ${Money.format(-remainCents, currency)} وتُخصم من الفترة الجديدة."
    }

    fun centsToHeaderDouble(cents: Long): Double = cents / 100.0
}
