package az.pdr.earning

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow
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

@Entity(tableName = "active_shift")
data class ActiveShiftRow(
    @PrimaryKey val n: Int = 0,
    val date: String,
    val start: String,
    val brk: Double,
    val breakAt: Long
) {
    fun toShift(): Shift = Shift(date = date, start = start, brk = brk, breakAt = breakAt)

    companion object {
        fun fromShift(s: Shift) = ActiveShiftRow(0, s.date, s.start, s.brk, s.breakAt)
    }
}

@Entity(tableName = "settings")
data class SettingsRow(
    @PrimaryKey val n: Int = 0,
    val currency: String,
    val rate: Int,
    val carry: Long,
    val alertHours: Int,
    val shareDetail: Boolean,
    val shareJobs: Boolean,
    val shareJobPrices: Boolean,
    val shareHideCredit: String,
    val hideDueAmount: Boolean,
    val trashAutoClean: Boolean,
    val hiddenDevices: String,
    val hiddenProblems: String,
    @androidx.room3.ColumnInfo(defaultValue = "'warm_paper'") val accentMode: String = AccentMode.WARM_PAPER.key,
    @androidx.room3.ColumnInfo(defaultValue = "'#2C6E69'") val accentColorHex: String = AppColorPalette.DEFAULT_HEX,
    @androidx.room3.ColumnInfo(defaultValue = "100") val fontScalePct: Int = FontScaleUtils.DEFAULT_PCT,
    @androidx.room3.ColumnInfo(defaultValue = "2") val motionLevel: Int = MotionLevel.FULL.code,
    @androidx.room3.ColumnInfo(defaultValue = "1") val hapticsEnabled: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val iconFollowsColor: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val featureItems: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val featureRemote: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val featureCredit: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val featureBreak: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val featureSearch: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val featureSwipeTabs: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val itemsSearchEnabled: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "1") val itemsSuggestionsEnabled: Boolean = true,
    @androidx.room3.ColumnInfo(defaultValue = "8") val itemsSuggestionsLimit: Int = SuggestionLimitUtils.DEFAULT,
    @androidx.room3.ColumnInfo(defaultValue = "1") val itemsLastPriceHint: Boolean = true
) {
    fun toData(): SettingsData = SettingsData(
        currency = currency.ifBlank { "DH" },
        defaultRate = rate.takeIf { it > 0 } ?: 10,
        carry = carry,
        alertHours = alertHours.coerceIn(8, 24),
        shareDetail = shareDetail,
        shareIncludeJobs = shareJobs,
        shareIncludeJobPrices = shareJobPrices,
        shareHideCreditScopes = decodeSet(shareHideCredit),
        hideDueAmount = hideDueAmount,
        trashAutoClean = trashAutoClean,
        hiddenDevices = decodeSet(hiddenDevices),
        hiddenProblems = decodeSet(hiddenProblems),
        accentMode = AccentMode.fromKey(accentMode).key,
        accentColorHex = AppColorPalette.parseHexColor(accentColorHex)?.let(AppColorPalette::formatHexColor) ?: AppColorPalette.DEFAULT_HEX,
        fontScalePct = FontScaleUtils.clamp(fontScalePct),
        motionLevel = MotionLevel.fromCode(motionLevel).code,
        hapticsEnabled = hapticsEnabled,
        iconFollowsColor = iconFollowsColor,
        featureItems = featureItems,
        featureRemote = featureRemote,
        featureCredit = featureCredit,
        featureBreak = featureBreak,
        featureSearch = featureSearch,
        featureSwipeTabs = featureSwipeTabs,
        itemsSearchEnabled = itemsSearchEnabled,
        itemsSuggestionsEnabled = itemsSuggestionsEnabled,
        itemsSuggestionsLimit = SuggestionLimitUtils.clamp(itemsSuggestionsLimit),
        itemsLastPriceHint = itemsLastPriceHint
    )

    companion object {
        private const val SEP = "\u001F"
        private fun encodeSet(values: Set<String>): String = values.filter { it.isNotBlank() }.sorted().joinToString(SEP)
        private fun decodeSet(raw: String): Set<String> =
            if (raw.isBlank()) emptySet() else raw.split(SEP).filter { it.isNotBlank() }.toSet()

        fun fromData(d: SettingsData): SettingsRow = SettingsRow(
            n = 0,
            currency = d.currency.ifBlank { "DH" },
            rate = d.defaultRate.coerceIn(1, 10000),
            carry = d.carry,
            alertHours = d.alertHours.coerceIn(8, 24),
            shareDetail = d.shareDetail,
            shareJobs = d.shareIncludeJobs,
            shareJobPrices = d.shareIncludeJobPrices,
            shareHideCredit = encodeSet(d.shareHideCreditScopes),
            hideDueAmount = d.hideDueAmount,
            trashAutoClean = d.trashAutoClean,
            hiddenDevices = encodeSet(d.hiddenDevices),
            hiddenProblems = encodeSet(d.hiddenProblems),
            accentMode = AccentMode.fromKey(d.accentMode).key,
            accentColorHex = AppColorPalette.parseHexColor(d.accentColorHex)?.let(AppColorPalette::formatHexColor) ?: AppColorPalette.DEFAULT_HEX,
            fontScalePct = FontScaleUtils.clamp(d.fontScalePct),
            motionLevel = MotionLevel.fromCode(d.motionLevel).code,
            hapticsEnabled = d.hapticsEnabled,
            iconFollowsColor = d.iconFollowsColor,
            featureItems = d.featureItems,
            featureRemote = d.featureRemote,
            featureCredit = d.featureCredit,
            featureBreak = d.featureBreak,
            featureSearch = d.featureSearch,
            featureSwipeTabs = d.featureSwipeTabs,
            itemsSearchEnabled = d.itemsSearchEnabled,
            itemsSuggestionsEnabled = d.itemsSuggestionsEnabled,
            itemsSuggestionsLimit = SuggestionLimitUtils.clamp(d.itemsSuggestionsLimit),
            itemsLastPriceHint = d.itemsLastPriceHint
        )
    }
}

data class TrashJobOutcome(
    val original: JobRow?,
    val message: String = "",
    val previousLinkedRecord: RecordRow? = null,
    val archivedProtected: Boolean = false
)

data class Snapshot(
    val header: String,
    val currency: String,
    val carry: Long,
    val records: List<RecordRow>,
    val payments: List<PaymentRow>,
    val pays: List<PayRow>,
    val jobs: List<JobRow>,
    val oddRates: Int,
    val settings: SettingsData? = null
) {
    val defaultRate: Int
        get() = settings?.defaultRate?.takeIf { it > 0 }
            ?: runCatching { JSONObject(header).optInt("rate", 10) }.getOrDefault(10).takeIf { it > 0 }
            ?: 10
}

@Dao
abstract class StoreDao {
    // Reactive Flow queries for Repository & future Widget/Notification consumers
    @Query("SELECT * FROM records ORDER BY n") abstract fun observeRecords(): Flow<List<RecordRow>>
    @Query("SELECT * FROM payments ORDER BY n") abstract fun observePayments(): Flow<List<PaymentRow>>
    @Query("SELECT * FROM pays ORDER BY n") abstract fun observePays(): Flow<List<PayRow>>
    @Query("SELECT * FROM jobs ORDER BY n") abstract fun observeJobs(): Flow<List<JobRow>>
    @Query("SELECT header FROM meta WHERE n = 0") abstract fun observeHeader(): Flow<String?>
    @Query("SELECT * FROM active_shift WHERE n = 0") abstract fun observeActiveShift(): Flow<ActiveShiftRow?>
    @Query("SELECT * FROM settings WHERE n = 0") abstract fun observeSettings(): Flow<SettingsRow?>

    // One-shot suspend queries
    @Query("SELECT * FROM records ORDER BY n") abstract suspend fun records(): List<RecordRow>
    @Query("SELECT * FROM payments ORDER BY n") abstract suspend fun payments(): List<PaymentRow>
    @Query("SELECT * FROM pays ORDER BY n") abstract suspend fun pays(): List<PayRow>
    @Query("SELECT * FROM jobs ORDER BY n") abstract suspend fun jobs(): List<JobRow>
    @Query("SELECT header FROM meta WHERE n = 0") abstract suspend fun header(): String?
    @Query("SELECT * FROM active_shift WHERE n = 0") abstract suspend fun activeShift(): ActiveShiftRow?
    @Query("SELECT * FROM settings WHERE n = 0") abstract suspend fun settingsRow(): SettingsRow?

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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertActiveShift(row: ActiveShiftRow)
    @Query("DELETE FROM active_shift") abstract suspend fun clearActiveShift()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertSettings(row: SettingsRow)

    @Insert abstract suspend fun addRecord(row: RecordRow): Long
    @Update abstract suspend fun updateRecord(row: RecordRow)
    @Query("DELETE FROM records WHERE n = :n") abstract suspend fun removeRecord(n: Long)
    @Query("UPDATE records SET deletedAt = 0 WHERE n = :n") abstract suspend fun restoreRecord(n: Long)
    @Query("DELETE FROM records WHERE deletedAt > 0") abstract suspend fun clearTrash()
    @Query("DELETE FROM records WHERE deletedAt > 1 AND deletedAt <= :cutoffMs")
    abstract suspend fun purgeExpiredRecords(cutoffMs: Long): Int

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
    @Query("DELETE FROM jobs WHERE deletedAt > 1 AND deletedAt <= :cutoffMs")
    abstract suspend fun purgeExpiredJobs(cutoffMs: Long): Int

    @Transaction
    open suspend fun syncHeaderAndSettings(next: SettingsData) {
        val raw = header() ?: "{}"
        val updatedHeader = next.applyToHeader(raw)
        upsertSettings(SettingsRow.fromData(next))
        clearMeta()
        addMeta(MetaRow(updatedHeader))
    }

    @Transaction
    open suspend fun ensureSettingsInitialized(): SettingsData {
        val existing = settingsRow()
        if (existing != null) return existing.toData()
        val raw = header() ?: return SettingsData()
        val parsed = SettingsData.fromHeader(raw)
        upsertSettings(SettingsRow.fromData(parsed))
        return parsed
    }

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
        val mergedSettings = s.settings ?: SettingsData.fromHeader(s.header)
        upsertSettings(SettingsRow.fromData(mergedSettings))
        addMeta(MetaRow(mergedSettings.applyToHeader(s.header)))
    }

    @Transaction
    open suspend fun setHeader(header: String) {
        clearMeta()
        addMeta(MetaRow(header))
        val parsed = SettingsData.fromHeader(header)
        upsertSettings(SettingsRow.fromData(parsed))
    }

    @Transaction
    open suspend fun closeBatch(paidAt: String, receivedCents: Long, note: String, nowId: Long): Long {
        val rawHeader = header() ?: "{}"
        val (_, carry) = Backup.headerValues(rawHeader)
        val currentSettings = ensureSettingsInitialized()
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

        syncHeaderAndSettings(currentSettings.copy(carry = remain))
        return batchId
    }

    @Transaction
    open suspend fun updateBatchPays(batchId: Long, nextPays: List<PayRow>) {
        val rawHeader = header() ?: "{}"
        val (_, carry) = Backup.headerValues(rawHeader)
        val currentSettings = ensureSettingsInitialized()
        val ordered = Batches.sortPayments(payments())
        val update = Batches.reconcileSubPays(ordered, batchId, nextPays, carry) ?: return

        removePaysForBatch(batchId)
        addPays(Batches.sortSubPays(nextPays).map { it.copy(batch = batchId, n = 0L) })
        updatePayment(update.updatedPayment)
        if (update.deltaCents != 0L) {
            update.nextPayments.forEach { updatePayment(it) }
            syncHeaderAndSettings(currentSettings.copy(carry = update.newCarryCents))
        }
    }

    @Transaction
    open suspend fun undoLastBatch(): Boolean {
        val ordered = Batches.sortPayments(payments())
        val last = ordered.lastOrNull() ?: return false
        val currentSettings = ensureSettingsInitialized()

        restoreRecordsFromBatch(last.id)
        restoreJobsFromBatch(last.id)
        removePaysForBatch(last.id)
        removePayment(last.n)

        val restoredCarry = Batches.undoCarryCents(last)
        syncHeaderAndSettings(currentSettings.copy(carry = restoredCarry))
        return true
    }

    @Transaction
    open suspend fun saveJob(
        draft: JobRow,
        inlineRemoteWageCents: Long?,
        updatedRwCents: Long?,
        rwProvided: Boolean,
        nowId: Long,
        unlinkSubtractCentsOverride: Long? = null,
        trashAtMs: Long = nowId
    ): Pair<Long, String> {
        if (header() == null) {
            addMeta(MetaRow("{}"))
            ensureSettingsInitialized()
        }
        val allJobs = jobs()
        val allRecs = records()
        val existingJob = if (draft.n != 0L) allJobs.firstOrNull { it.n == draft.n } else null

        var message = ""

        // If toggling OFF "remote" on a previously settled remote job
        if (existingJob != null && existingJob.remote && !draft.remote && existingJob.rid != 0L) {
            when (val plan = RemoteWageLogic.planForJobRemovalOrUnlink(existingJob, allRecs, allJobs, unlinkSubtractCentsOverride)) {
                is RemoteWagePlan.SubtractFromRecord -> {
                    if (plan.trashRecord) {
                        updateRecord(plan.linkedRecord.copy(deletedAt = trashAtMs))
                        message = "أُلغي ربط عن بعد ونُقل السجل المرتبط إلى السلة"
                    } else {
                        updateRecord(
                            plan.linkedRecord.copy(
                                cents = plan.nextRecordCents,
                                note = Jobs.remoteNote(plan.remainingGroup)
                            )
                        )
                        message = "أُنقصت ${Money.formatNum(plan.subtractCents)} من أجرة السجل المرتبط"
                    }
                }
                is RemoteWagePlan.ArchivedProtected -> {
                    message = "حُفظ التعديل دون المساس بمبلغ الدفعة المؤرشفة"
                }
                else -> Unit
            }
        }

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
        } else if (rwProvided && savedJob.remote && savedJob.rid != 0L && savedJob.batch == 0L) {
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
        if (header() == null) {
            addMeta(MetaRow("{}"))
            ensureSettingsInitialized()
        }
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
    open suspend fun trashJob(
        n: Long,
        deletedAt: Long,
        overrideSubtractCents: Long? = null
    ): TrashJobOutcome {
        val allJobs = jobs()
        val allRecs = records()
        val row = allJobs.firstOrNull { it.n == n } ?: return TrashJobOutcome(null)

        val plan = RemoteWageLogic.planForJobRemovalOrUnlink(row, allRecs, allJobs, overrideSubtractCents)
        var message = ""
        var prevRec: RecordRow? = null
        var archivedProtected = false
        var effectiveWage = row.wage

        when (plan) {
            is RemoteWagePlan.SubtractFromRecord -> {
                prevRec = plan.linkedRecord
                effectiveWage = plan.subtractCents
                if (plan.trashRecord) {
                    updateRecord(plan.linkedRecord.copy(deletedAt = deletedAt))
                    message = "حُذف العنصر ونُقل السجل المرتبط إلى السلة"
                } else {
                    updateRecord(
                        plan.linkedRecord.copy(
                            cents = plan.nextRecordCents,
                            note = Jobs.remoteNote(plan.remainingGroup)
                        )
                    )
                    message = "حُذف العنصر وأُنقصت ${Money.formatNum(plan.subtractCents)} من أجرة السجل"
                }
            }
            is RemoteWagePlan.ArchivedProtected -> {
                archivedProtected = true
                message = "حُذف العنصر مع حماية مبلغ الدفعة المؤرشفة"
            }
            else -> Unit
        }

        val trashed = row.copy(
            deletedAt = deletedAt,
            ab = row.batch,
            batch = 0L,
            wage = if (overrideSubtractCents != null) effectiveWage else row.wage
        )
        updateJob(trashed)
        return TrashJobOutcome(
            original = row,
            message = message,
            previousLinkedRecord = prevRec,
            archivedProtected = archivedProtected
        )
    }

    @Transaction
    open suspend fun undoTrashJob(original: JobRow, previousLinkedRecord: RecordRow?) {
        updateJob(original)
        if (previousLinkedRecord != null) {
            updateRecord(previousLinkedRecord)
        }
    }

    @Transaction
    open suspend fun restoreJob(n: Long): Boolean {
        val allJobs = jobs()
        val allRecs = records()
        val row = allJobs.firstOrNull { it.n == n } ?: return false
        val targetBatch = if (row.ab != 0L && payments().any { it.id == row.ab }) row.ab else 0L
        val restored = row.copy(batch = targetBatch, deletedAt = 0L, ab = 0L)
        updateJob(restored)

        // Restore linked remote wage ONLY for current period (never mutate archived batch amounts)
        if (targetBatch == 0L && restored.remote && restored.rid != 0L) {
            val linkedRec = allRecs.firstOrNull { it.oldId == restored.rid && it.batch == 0L }
            if (linkedRec != null) {
                val activeGroup = allJobs.filter {
                    it.n != restored.n && it.deletedAt == 0L && it.rid == restored.rid && it.batch == 0L
                } + restored
                if (linkedRec.deletedAt > 0L) {
                    updateRecord(linkedRec.copy(deletedAt = 0L, note = Jobs.remoteNote(activeGroup)))
                } else if (restored.wage > 0L) {
                    updateRecord(
                        linkedRec.copy(
                            cents = linkedRec.cents + restored.wage,
                            note = Jobs.remoteNote(activeGroup)
                        )
                    )
                }
            }
        }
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

    @Transaction
    open suspend fun purgeExpiredTrash(cutoffMs: Long): Int {
        return purgeExpiredRecords(cutoffMs) + purgeExpiredJobs(cutoffMs)
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(MigrationSql.CREATE_ACTIVE_SHIFT_TABLE)
        connection.execSQL(MigrationSql.CREATE_SETTINGS_TABLE)
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        MigrationSql.ALTER_SETTINGS_V2_TO_V3.forEach { sql ->
            connection.execSQL(sql)
        }
    }
}

@Database(
    entities = [
        RecordRow::class,
        PaymentRow::class,
        PayRow::class,
        JobRow::class,
        MetaRow::class,
        ActiveShiftRow::class,
        SettingsRow::class
    ],
    version = 3,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): StoreDao
}

object Store {
    private var database: AppDatabase? = null

    @Synchronized
    fun database(c: Context): AppDatabase =
        database ?: Room.databaseBuilder<AppDatabase>(c.applicationContext, "earning.db")
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
            .also { database = it }

    fun dao(c: Context): StoreDao = database(c).dao()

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
        if (dao.header() == null) {
            dao.addMeta(MetaRow("{}"))
            dao.ensureSettingsInitialized()
        }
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
        rwProvided: Boolean = false,
        unlinkSubtractCentsOverride: Long? = null
    ): Pair<Long, String> =
        dao(c).saveJob(
            draft,
            inlineRemoteWageCents,
            updatedRwCents,
            rwProvided,
            System.currentTimeMillis(),
            unlinkSubtractCentsOverride
        )

    suspend fun putJob(c: Context, row: JobRow) = dao(c).updateJob(row)

    suspend fun convertRemoteJobs(c: Context, jobWages: Map<Long, Long>, date: String): Long =
        dao(c).convertRemoteJobs(jobWages, date, System.currentTimeMillis())

    suspend fun trashJob(
        c: Context,
        n: Long,
        deletedAt: Long = System.currentTimeMillis(),
        overrideSubtractCents: Long? = null
    ): TrashJobOutcome = dao(c).trashJob(n, deletedAt, overrideSubtractCents)

    suspend fun undoTrashJob(c: Context, outcome: TrashJobOutcome) {
        val orig = outcome.original ?: return
        dao(c).undoTrashJob(orig, outcome.previousLinkedRecord)
    }

    suspend fun restoreJob(c: Context, n: Long): Boolean = dao(c).restoreJob(n)

    suspend fun removeJob(c: Context, n: Long) = dao(c).removeJob(n)

    suspend fun renameOrMergeTag(c: Context, kind: TagKind, targetKey: String, newName: String): Int =
        dao(c).renameOrMergeTag(kind, targetKey, newName)

    suspend fun restore(c: Context, n: Long) = dao(c).restoreRecord(n)

    suspend fun clearTrash(c: Context) = dao(c).clearAllTrash()

    suspend fun purgeExpiredTrash(c: Context, nowMs: Long = System.currentTimeMillis()): Int =
        dao(c).purgeExpiredTrash(nowMs - TrashRetention.RETENTION_MS)

    suspend fun remove(c: Context, n: Long) = dao(c).removeRecord(n)

    suspend fun load(c: Context): Snapshot? {
        val dao = dao(c)
        val header = dao.header() ?: return null
        val settingsRow = dao.settingsRow()
        val settingsData = settingsRow?.toData() ?: SettingsData.fromHeader(header)
        val (currency, carry) = Backup.headerValues(header)
        val records = dao.records()
        val oddRates = records.count { Money.isRateOdd(it) }
        return Snapshot(
            header = header,
            currency = settingsData.currency.ifBlank { currency },
            carry = if (settingsRow != null) settingsData.carry else carry,
            records = records,
            payments = dao.payments(),
            pays = dao.pays(),
            jobs = dao.jobs(),
            oddRates = oddRates,
            settings = settingsData
        )
    }
}
