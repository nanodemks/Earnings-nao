package az.pdr.earning

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Single data-access layer mediating between Room (v2) and UI/Services/Widgets.
 */
class EarningRepository(private val context: Context) {
    private val appContext = context.applicationContext
    private val dao: StoreDao = Store.dao(appContext)

    val snapshotFlow: Flow<Snapshot?> = combine(
        dao.observeHeader(),
        dao.observeSettings(),
        dao.observeRecords(),
        dao.observePayments(),
        dao.observePays(),
        dao.observeJobs()
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val header = arr[0] as String? ?: return@combine null
        val settingsRow = arr[1] as SettingsRow?
        val records = arr[2] as List<RecordRow>
        val payments = arr[3] as List<PaymentRow>
        val pays = arr[4] as List<PayRow>
        val jobs = arr[5] as List<JobRow>

        val settings = settingsRow?.toData() ?: SettingsData.fromHeader(header)
        val (headerCurrency, headerCarry) = Backup.headerValues(header)
        Snapshot(
            header = settings.applyToHeader(header),
            currency = settings.currency.ifBlank { headerCurrency },
            carry = if (settingsRow != null) settings.carry else headerCarry,
            records = records,
            payments = payments,
            pays = pays,
            jobs = jobs,
            oddRates = records.count { Money.isRateOdd(it) },
            settings = settings
        )
    }

    val settingsFlow: Flow<SettingsData> = dao.observeSettings().map { row ->
        row?.toData() ?: SettingsData()
    }

    val activeShiftFlow: Flow<Shift?> = dao.observeActiveShift().map { it?.toShift() }

    suspend fun bootstrapLegacyData(appPrefs: AppPrefs) {
        // 1. Migrate legacy active shift from SharedPreferences("shift") -> active_shift table
        val legacyShiftPrefs = appContext.getSharedPreferences("shift", Context.MODE_PRIVATE)
        val legacyDate = legacyShiftPrefs.getString("date", null)
        if (legacyDate != null && dao.activeShift() == null) {
            val s = Shift(
                date = legacyDate,
                start = legacyShiftPrefs.getString("start", "").orEmpty(),
                brk = legacyShiftPrefs.getFloat("brk", 0f).toDouble(),
                breakAt = legacyShiftPrefs.getLong("breakAt", 0L)
            )
            dao.upsertActiveShift(ActiveShiftRow.fromShift(s))
            legacyShiftPrefs.edit().clear().apply()
        }

        // 2. Migrate legacy settings (meta header + AppPrefs non-device keys) -> settings table
        val existingSettings = dao.settingsRow()
        if (existingSettings == null) {
            val rawHeader = dao.header()
            val base = if (rawHeader != null) SettingsData.fromHeader(rawHeader) else SettingsData()
            val merged = base.copy(
                alertHours = appPrefs.alertHours,
                shareDetail = appPrefs.shareDetail,
                shareIncludeJobs = appPrefs.shareIncludeJobs,
                shareIncludeJobPrices = appPrefs.shareIncludeJobPrices,
                shareHideCreditScopes = appPrefs.hideCreditScopesSnapshot(),
                hideDueAmount = appPrefs.hideDueAmount,
                trashAutoClean = appPrefs.trashAutoClean,
                hiddenDevices = appPrefs.hiddenDevices,
                hiddenProblems = appPrefs.hiddenProblems
            )
            dao.upsertSettings(SettingsRow.fromData(merged))
            if (rawHeader != null) {
                dao.setHeader(merged.applyToHeader(rawHeader))
            }
        }
    }

    suspend fun readSettings(): SettingsData = dao.ensureSettingsInitialized()

    suspend fun updateSettings(transform: (SettingsData) -> SettingsData): SettingsData {
        val current = dao.ensureSettingsInitialized()
        val next = transform(current)
        dao.syncHeaderAndSettings(next)
        return next
    }

    suspend fun saveActiveShift(shift: Shift?) {
        if (shift == null) dao.clearActiveShift()
        else dao.upsertActiveShift(ActiveShiftRow.fromShift(shift))
    }

    suspend fun readActiveShift(): Shift? = dao.activeShift()?.toShift()

    suspend fun loadSnapshot(): Snapshot? = Store.load(appContext)

    suspend fun replaceAll(snapshot: Snapshot, originalJson: String) =
        Store.save(appContext, snapshot, originalJson)

    suspend fun putRecord(row: RecordRow): Long = Store.put(appContext, row)

    suspend fun removeRecord(n: Long) = Store.remove(appContext, n)

    suspend fun restoreRecord(n: Long) = Store.restore(appContext, n)

    suspend fun saveJob(
        draft: JobRow,
        inlineRemoteWageCents: Long? = null,
        updatedRwCents: Long? = null,
        rwProvided: Boolean = false,
        unlinkSubtractCentsOverride: Long? = null
    ): Pair<Long, String> = Store.saveJob(
        appContext,
        draft,
        inlineRemoteWageCents,
        updatedRwCents,
        rwProvided,
        unlinkSubtractCentsOverride
    )

    suspend fun putJob(row: JobRow) = Store.putJob(appContext, row)

    suspend fun trashJob(
        n: Long,
        overrideSubtractCents: Long? = null
    ): TrashJobOutcome = Store.trashJob(appContext, n, overrideSubtractCents = overrideSubtractCents)

    suspend fun undoTrashJob(outcome: TrashJobOutcome) = Store.undoTrashJob(appContext, outcome)

    suspend fun restoreJob(n: Long): Boolean = Store.restoreJob(appContext, n)

    suspend fun removeJob(n: Long) = Store.removeJob(appContext, n)

    suspend fun convertRemoteJobs(jobWages: Map<Long, Long>, date: String): Long =
        Store.convertRemoteJobs(appContext, jobWages, date)

    suspend fun closeBatch(paidAt: String, receivedCents: Long, note: String): Long =
        Store.closeBatch(appContext, paidAt, receivedCents, note)

    suspend fun updateBatchPays(batchId: Long, nextPays: List<PayRow>) =
        Store.updateBatchPays(appContext, batchId, nextPays)

    suspend fun undoLastBatch(): Boolean = Store.undoLastBatch(appContext)

    suspend fun renameOrMergeTag(kind: TagKind, targetKey: String, newName: String): Int =
        Store.renameOrMergeTag(appContext, kind, targetKey, newName)

    suspend fun clearAllTrash() = Store.clearTrash(appContext)

    suspend fun purgeExpiredTrash(nowMs: Long = System.currentTimeMillis()): Int =
        Store.purgeExpiredTrash(appContext, nowMs)

    companion object {
        @Volatile
        private var instance: EarningRepository? = null

        fun get(context: Context): EarningRepository =
            instance ?: synchronized(this) {
                instance ?: EarningRepository(context).also { instance = it }
            }
    }
}
