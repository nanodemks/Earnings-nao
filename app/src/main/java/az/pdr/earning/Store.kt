package az.pdr.earning

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.sqlite.driver.AndroidSQLiteDriver
import org.json.JSONObject
import java.io.File

@Entity(tableName = "records")
data class RecordRow(
    val batch: Long, val oldId: Long, val type: String, val date: String,
    val startTime: String, val endTime: String, val brk: Double, val mins: Double,
    val rate: Int, val cents: Long, val remote: Boolean, val note: String, val deletedAt: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "payments")
data class PaymentRow(
    val id: Long, val paidAt: String, val due: Long, val received: Long,
    val carryIn: Long, val remain: Long, val adj: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "pays")
data class PayRow(
    val batch: Long, val oldId: Long, val date: String, val cents: Long, val note: String,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "jobs")
data class JobRow(
    val batch: Long, val oldId: Long, val date: String, val t: Long, val dev: String, val pr: String,
    val cents: Long, val remote: Boolean, val rid: Long, val wage: Long, val deletedAt: Long, val ab: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "meta")
data class MetaRow(val header: String, @PrimaryKey val n: Int = 0)

data class Snapshot(
    val header: String,
    val currency: String,
    val carry: Long,
    val records: List<RecordRow>,
    val payments: List<PaymentRow>,
    val pays: List<PayRow>,
    val jobs: List<JobRow>,
    val oddRates: Int
) {
    val defaultRate: Int
        get() = runCatching { JSONObject(header).optInt("rate", 10) }.getOrDefault(10).takeIf { it > 0 } ?: 10
}

@Dao
abstract class StoreDao {
    @Query("SELECT * FROM records ORDER BY n") abstract suspend fun records(): List<RecordRow>
    @Query("SELECT * FROM payments ORDER BY n") abstract suspend fun payments(): List<PaymentRow>
    @Query("SELECT * FROM pays ORDER BY n") abstract suspend fun pays(): List<PayRow>
    @Query("SELECT * FROM jobs ORDER BY n") abstract suspend fun jobs(): List<JobRow>
    @Query("SELECT header FROM meta WHERE n = 0") abstract suspend fun header(): String?

    @Query("DELETE FROM records") abstract suspend fun clearRecords()
    @Query("DELETE FROM payments") abstract suspend fun clearPayments()
    @Query("DELETE FROM pays") abstract suspend fun clearPays()
    @Query("DELETE FROM jobs") abstract suspend fun clearJobs()
    @Query("DELETE FROM meta") abstract suspend fun clearMeta()

    @Insert abstract suspend fun addRecords(rows: List<RecordRow>)
    @Insert abstract suspend fun addPayments(rows: List<PaymentRow>)
    @Insert abstract suspend fun addPays(rows: List<PayRow>)
    @Insert abstract suspend fun addJobs(rows: List<JobRow>)
    @Insert abstract suspend fun addMeta(row: MetaRow)

    @Insert abstract suspend fun addRecord(row: RecordRow): Long
    @Update abstract suspend fun updateRecord(row: RecordRow)
    @Query("DELETE FROM records WHERE n = :n") abstract suspend fun removeRecord(n: Long)
    @Query("UPDATE records SET deletedAt = 0 WHERE n = :n") abstract suspend fun restoreRecord(n: Long)
    @Query("DELETE FROM records WHERE deletedAt > 0") abstract suspend fun clearTrash()

    @Insert abstract suspend fun addPayment(row: PaymentRow): Long
    @Update abstract suspend fun updatePayment(row: PaymentRow)
    @Query("DELETE FROM payments WHERE n = :n") abstract suspend fun removePayment(n: Long)
    @Insert abstract suspend fun addPay(row: PayRow): Long
    @Query("DELETE FROM pays WHERE batch = :batch") abstract suspend fun removePaysForBatch(batch: Long)
    @Query("UPDATE records SET batch = :batch WHERE batch = 0 AND deletedAt = 0") abstract suspend fun moveCurrentRecordsToBatch(batch: Long)
    @Query("UPDATE records SET batch = 0 WHERE batch = :batch") abstract suspend fun restoreRecordsFromBatch(batch: Long)
    @Query("UPDATE jobs SET batch = :batch WHERE n = :n") abstract suspend fun moveJobToBatch(n: Long, batch: Long)
    @Query("UPDATE jobs SET batch = 0 WHERE batch = :batch") abstract suspend fun restoreJobsFromBatch(batch: Long)
    @Insert abstract suspend fun addJob(row: JobRow): Long
    @Update abstract suspend fun updateJob(row: JobRow)
    @Query("DELETE FROM jobs WHERE n = :n") abstract suspend fun removeJob(n: Long)
    @Query("DELETE FROM jobs WHERE deletedAt > 0") abstract suspend fun clearJobsTrash()

    @Transaction
    open suspend fun replace(s: Snapshot) {
        clearRecords()
        clearPayments()
        clearPays()
        clearJobs()
        clearMeta()
        addRecords(s.records)
        addPayments(s.payments)
        addPays(s.pays)
        addJobs(s.jobs)
        addMeta(MetaRow(s.header))
    }

    @Transaction
    open suspend fun setHeader(header: String) {
        clearMeta()
        addMeta(MetaRow(header))
    }

    @Transaction
    open suspend fun closeBatch(paidAt: String, receivedCents: Long, note: String, nowId: Long): Long {
        val rawHeader = header() ?: "{}"
        val (_, carry) = Backup.headerValues(rawHeader)
        val allRecords = records()
        val allJobs = jobs()
        val existingPayments = payments()
        val currentRecords = allRecords.filter { it.batch == 0L && it.deletedAt == 0L }
        val due = Money.dueCents(carry, currentRecords)
        val remain = due - receivedCents
        val batchId = maxOf(nowId, (existingPayments.maxOfOrNull { it.id } ?: 0L) + 1L)
        val migration = Batches.planJobMigration(allJobs, allRecords)

        addPayment(
            PaymentRow(
                id = batchId,
                paidAt = paidAt,
                due = due,
                received = receivedCents,
                carryIn = carry,
                remain = remain,
                adj = 0L
            )
        )
        addPay(PayRow(batch = batchId, oldId = batchId, date = paidAt, cents = receivedCents, note = note.trim()))
        moveCurrentRecordsToBatch(batchId)
        migration.movedJobIds.forEach { jobN -> moveJobToBatch(jobN, batchId) }

        val updatedHeader = runCatching { JSONObject(rawHeader) }.getOrDefault(JSONObject())
            .apply { put("carry", Batches.centsToHeaderDouble(remain)) }
            .toString()
        setHeader(updatedHeader)
        return batchId
    }

    @Transaction
    open suspend fun updateBatchPays(batchId: Long, nextPays: List<PayRow>) {
        val rawHeader = header() ?: "{}"
        val (_, carry) = Backup.headerValues(rawHeader)
        val ordered = Batches.sortPayments(payments())
        val update = Batches.reconcileSubPays(ordered, batchId, nextPays, carry) ?: return

        removePaysForBatch(batchId)
        addPays(Batches.sortSubPays(nextPays).map { it.copy(batch = batchId, n = 0L) })
        updatePayment(update.updatedPayment)
        if (update.deltaCents != 0L) {
            update.nextPayments.forEach { updatePayment(it) }
            val updatedHeader = runCatching { JSONObject(rawHeader) }.getOrDefault(JSONObject())
                .apply { put("carry", Batches.centsToHeaderDouble(update.newCarryCents)) }
                .toString()
            setHeader(updatedHeader)
        }
    }

    @Transaction
    open suspend fun undoLastBatch(): Boolean {
        val ordered = Batches.sortPayments(payments())
        val last = ordered.lastOrNull() ?: return false
        val rawHeader = header() ?: "{}"

        restoreRecordsFromBatch(last.id)
        restoreJobsFromBatch(last.id)
        removePaysForBatch(last.id)
        removePayment(last.n)

        val restoredCarry = Batches.undoCarryCents(last)
        val updatedHeader = runCatching { JSONObject(rawHeader) }.getOrDefault(JSONObject())
            .apply { put("carry", Batches.centsToHeaderDouble(restoredCarry)) }
            .toString()
        setHeader(updatedHeader)
        return true
    }

    @Transaction
    open suspend fun saveJob(
        draft: JobRow,
        inlineRemoteWageCents: Long?,
        updatedRwCents: Long?,
        rwProvided: Boolean,
        nowId: Long
    ): Pair<Long, String> {
        if (header() == null) addMeta(MetaRow("{}"))
        val allJobs = jobs()
        val allRecs = records()
        val normalized = if (!draft.remote) draft.copy(rid = 0L, wage = -1L) else draft
        val savedJob: JobRow
        if (normalized.n == 0L) {
            val nextOldId = maxOf(nowId, (allJobs.maxOfOrNull { it.oldId } ?: 0L) + 1L)
            val created = normalized.copy(oldId = nextOldId, t = nowId, deletedAt = 0L, ab = 0L)
            val newN = addJob(created)
            savedJob = created.copy(n = newN)
        } else {
            updateJob(normalized)
            savedJob = normalized
        }

        var message = ""
        if (inlineRemoteWageCents != null && inlineRemoteWageCents > 0L && savedJob.remote) {
            val existingLinkedIds = allJobs.asSequence().filter { it.deletedAt == 0L && it.rid != 0L }.map { it.rid }.toSet()
            val targetRec = allRecs
                .filter {
                    it.batch == 0L && it.deletedAt == 0L && it.type == "work" && it.remote &&
                        it.mins == 0.0 && it.date == savedJob.date && it.oldId in existingLinkedIds
                }
                .maxByOrNull { it.oldId }

            if (targetRec != null) {
                val linkedJob = savedJob.copy(rid = targetRec.oldId, wage = inlineRemoteWageCents)
                updateJob(linkedJob)
                val group = (allJobs.filter { it.n != savedJob.n && it.deletedAt == 0L && it.rid == targetRec.oldId }) + linkedJob
                val nextTotal = targetRec.cents + inlineRemoteWageCents
                updateRecord(targetRec.copy(cents = nextTotal, note = Jobs.remoteNote(group)))
                message = "أُضيفت ${Money.formatNum(inlineRemoteWageCents)} إلى أجرة عن بعد (المجموع ${Money.formatNum(nextTotal)})"
            } else {
                val usedIds = allRecs.map { it.oldId }.toSet()
                var recOldId = nowId
                while (recOldId in usedIds) recOldId++
                val linkedJob = savedJob.copy(rid = recOldId, wage = inlineRemoteWageCents)
                updateJob(linkedJob)
                addRecord(
                    RecordRow(
                        batch = 0L,
                        oldId = recOldId,
                        type = "work",
                        date = savedJob.date,
                        startTime = "",
                        endTime = "",
                        brk = 0.0,
                        mins = 0.0,
                        rate = 0,
                        cents = inlineRemoteWageCents,
                        remote = true,
                        note = Jobs.remoteNote(listOf(linkedJob)),
                        deletedAt = 0L
                    )
                )
                message = "سُجّلت أجرة عن بعد ${Money.formatNum(inlineRemoteWageCents)}"
            }
        } else if (rwProvided && savedJob.remote && savedJob.rid != 0L) {
            val nextWage = updatedRwCents ?: -1L
            val updated = savedJob.copy(wage = nextWage)
            updateJob(updated)
            val rec = allRecs.firstOrNull { it.oldId == savedJob.rid && it.batch == 0L && it.deletedAt == 0L }
            val group = allJobs.filter { it.deletedAt == 0L && it.rid == savedJob.rid && it.n != savedJob.n } + updated
            if (rec != null && group.all { it.wage >= 0L }) {
                val total = group.sumOf { it.wage }
                if (total > 0L && total != rec.cents) {
                    updateRecord(rec.copy(cents = total))
                    message = "أجرة السجل صارت ${Money.formatNum(total)}"
                }
            }
        }
        return savedJob.n to message
    }

    @Transaction
    open suspend fun convertRemoteJobs(jobWages: Map<Long, Long>, date: String, nowId: Long): Long {
        if (jobWages.isEmpty()) return 0L
        if (header() == null) addMeta(MetaRow("{}"))
        val allJobs = jobs()
        val allRecs = records()
        val selected = allJobs.filter { it.n in jobWages.keys && it.deletedAt == 0L }
        if (selected.isEmpty()) return 0L
        val total = jobWages.values.sum()
        if (total <= 0L) return 0L

        val usedIds = allRecs.map { it.oldId }.toSet()
        var recOldId = nowId
        while (recOldId in usedIds) recOldId++

        addRecord(
            RecordRow(
                batch = 0L,
                oldId = recOldId,
                type = "work",
                date = date,
                startTime = "",
                endTime = "",
                brk = 0.0,
                mins = 0.0,
                rate = 0,
                cents = total,
                remote = true,
                note = Jobs.remoteNote(selected),
                deletedAt = 0L
            )
        )
        selected.forEach { j ->
            val w = jobWages[j.n] ?: 0L
            updateJob(j.copy(rid = recOldId, wage = w))
        }
        return recOldId
    }

    @Transaction
    open suspend fun trashJob(n: Long, deletedAt: Long): JobRow? {
        val row = jobs().firstOrNull { it.n == n } ?: return null
        val trashed = row.copy(deletedAt = deletedAt, ab = row.batch, batch = 0L)
        updateJob(trashed)
        return row
    }

    @Transaction
    open suspend fun restoreJob(n: Long): Boolean {
        val row = jobs().firstOrNull { it.n == n } ?: return false
        val targetBatch = if (row.ab != 0L && payments().any { it.id == row.ab }) row.ab else 0L
        updateJob(row.copy(batch = targetBatch, deletedAt = 0L, ab = 0L))
        return true
    }

    @Transaction
    open suspend fun renameOrMergeTag(kind: TagKind, targetKey: String, newName: String): Int {
        var changed = 0
        jobs().filter { it.deletedAt == 0L }.forEach { j ->
            val updated = Jobs.renameOrMergeJob(j, kind, targetKey, newName)
            if (updated != null && updated != j) {
                updateJob(updated)
                changed++
            }
        }
        return changed
    }

    @Transaction
    open suspend fun clearAllTrash() {
        clearTrash()
        clearJobsTrash()
    }
}

@Database(
    entities = [RecordRow::class, PaymentRow::class, PayRow::class, JobRow::class, MetaRow::class],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): StoreDao
}

object Store {
    private var database: AppDatabase? = null

    @Synchronized
    private fun dao(c: Context): StoreDao {
        val db = database ?: Room.databaseBuilder<AppDatabase>(c.applicationContext, "earning.db")
            .setDriver(AndroidSQLiteDriver())
            .build()
            .also { database = it }
        return db.dao()
    }

    suspend fun save(c: Context, snapshot: Snapshot, original: String) {
        dao(c).replace(snapshot)
        File(c.filesDir, "import-original.json").writeText(original)
    }

    suspend fun put(c: Context, row: RecordRow): Long {
        val dao = dao(c)
        if (row.n != 0L) {
            dao.updateRecord(row)
            return row.n
        }
        if (dao.header() == null) dao.addMeta(MetaRow("{}"))
        return dao.addRecord(row)
    }

    suspend fun updateHeader(c: Context, mutate: JSONObject.() -> Unit) {
        val dao = dao(c)
        val obj = runCatching { JSONObject(dao.header() ?: "{}") }.getOrDefault(JSONObject())
        obj.mutate()
        dao.setHeader(obj.toString())
    }

    suspend fun closeBatch(c: Context, paidAt: String, receivedCents: Long, note: String): Long =
        dao(c).closeBatch(paidAt, receivedCents, note, System.currentTimeMillis())

    suspend fun updateBatchPays(c: Context, batchId: Long, nextPays: List<PayRow>) =
        dao(c).updateBatchPays(batchId, nextPays)

    suspend fun undoLastBatch(c: Context): Boolean = dao(c).undoLastBatch()

    suspend fun saveJob(
        c: Context,
        draft: JobRow,
        inlineRemoteWageCents: Long? = null,
        updatedRwCents: Long? = null,
        rwProvided: Boolean = false
    ): Pair<Long, String> =
        dao(c).saveJob(draft, inlineRemoteWageCents, updatedRwCents, rwProvided, System.currentTimeMillis())

    suspend fun putJob(c: Context, row: JobRow) = dao(c).updateJob(row)

    suspend fun convertRemoteJobs(c: Context, jobWages: Map<Long, Long>, date: String): Long =
        dao(c).convertRemoteJobs(jobWages, date, System.currentTimeMillis())

    suspend fun trashJob(c: Context, n: Long, deletedAt: Long = System.currentTimeMillis()): JobRow? =
        dao(c).trashJob(n, deletedAt)

    suspend fun restoreJob(c: Context, n: Long): Boolean = dao(c).restoreJob(n)

    suspend fun removeJob(c: Context, n: Long) = dao(c).removeJob(n)

    suspend fun renameOrMergeTag(c: Context, kind: TagKind, targetKey: String, newName: String): Int =
        dao(c).renameOrMergeTag(kind, targetKey, newName)

    suspend fun restore(c: Context, n: Long) = dao(c).restoreRecord(n)

    suspend fun clearTrash(c: Context) = dao(c).clearAllTrash()

    suspend fun remove(c: Context, n: Long) = dao(c).removeRecord(n)

    suspend fun load(c: Context): Snapshot? {
        val dao = dao(c)
        val header = dao.header() ?: return null
        val (currency, carry) = Backup.headerValues(header)
        val records = dao.records()
        val oddRates = records.count { Money.isRateOdd(it) }
        return Snapshot(header, currency, carry, records, dao.payments(), dao.pays(), dao.jobs(), oddRates)
    }
}
