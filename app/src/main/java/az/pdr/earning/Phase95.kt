package az.pdr.earning

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class GlobalSearchFilter(val label: String) {
    ALL("الكل"),
    CURRENT("الحالية"),
    ARCHIVE("الأرشيف"),
    RECORDS("السجلات"),
    JOBS("العناصر")
}

sealed class GlobalSearchResult {
    abstract val key: String
    abstract val date: String
    abstract val batchId: Long
    abstract val batchPaidAt: String?

    data class Record(
        val row: RecordRow,
        override val batchId: Long,
        override val batchPaidAt: String?
    ) : GlobalSearchResult() {
        override val key: String get() = "rec_${row.n}_${row.oldId}_$batchId"
        override val date: String get() = row.date
    }

    data class Job(
        val row: JobRow,
        override val batchId: Long,
        override val batchPaidAt: String?
    ) : GlobalSearchResult() {
        override val key: String get() = "job_${row.n}_${row.oldId}_$batchId"
        override val date: String get() = row.date
    }
}

object GlobalSearch {
    fun search(
        snapshot: Snapshot?,
        query: String,
        filter: GlobalSearchFilter = GlobalSearchFilter.ALL
    ): List<GlobalSearchResult> {
        if (snapshot == null) return emptyList()
        val q = query.trim().lowercase(Locale.ROOT)
        val batchDates = snapshot.payments.associate { it.id to it.paidAt }

        val results = mutableListOf<GlobalSearchResult>()

        val includeRecords = filter == GlobalSearchFilter.ALL ||
            filter == GlobalSearchFilter.CURRENT ||
            filter == GlobalSearchFilter.ARCHIVE ||
            filter == GlobalSearchFilter.RECORDS

        val includeJobs = filter == GlobalSearchFilter.ALL ||
            filter == GlobalSearchFilter.CURRENT ||
            filter == GlobalSearchFilter.ARCHIVE ||
            filter == GlobalSearchFilter.JOBS

        if (includeRecords) {
            snapshot.records.asSequence()
                .filter { it.deletedAt == 0L }
                .filter {
                    when (filter) {
                        GlobalSearchFilter.CURRENT -> it.batch == 0L
                        GlobalSearchFilter.ARCHIVE -> it.batch != 0L
                        else -> true
                    }
                }
                .filter { r -> matchesRecord(r, q, batchDates[r.batch]) }
                .forEach { r ->
                    results += GlobalSearchResult.Record(r, r.batch, batchDates[r.batch])
                }
        }

        if (includeJobs) {
            snapshot.jobs.asSequence()
                .filter { it.deletedAt == 0L }
                .filter {
                    when (filter) {
                        GlobalSearchFilter.CURRENT -> it.batch == 0L
                        GlobalSearchFilter.ARCHIVE -> it.batch != 0L
                        else -> true
                    }
                }
                .filter { j -> matchesJob(j, q, batchDates[j.batch]) }
                .forEach { j ->
                    results += GlobalSearchResult.Job(j, j.batch, batchDates[j.batch])
                }
        }

        return results.sortedWith(
            compareByDescending<GlobalSearchResult> { it.date }
                .thenBy { if (it.batchId == 0L) 0 else 1 }
                .thenByDescending {
                    when (it) {
                        is GlobalSearchResult.Job -> it.row.t
                        is GlobalSearchResult.Record -> it.row.oldId
                    }
                }
        )
    }

    private fun matchesRecord(r: RecordRow, q: String, batchPaidAt: String?): Boolean {
        if (q.isEmpty()) return true
        val typeLabel = when {
            r.type != "work" -> "كريدي"
            r.remote -> "عمل عن بعد"
            else -> "عمل بالمحل"
        }
        val amountText = Money.formatNum(if (r.type == "work") pay(r) else r.cents).replace(",", "")
        return r.note.lowercase(Locale.ROOT).contains(q) ||
            r.date.lowercase(Locale.ROOT).contains(q) ||
            typeLabel.contains(q) ||
            amountText.contains(q) ||
            (batchPaidAt != null && batchPaidAt.lowercase(Locale.ROOT).contains(q))
    }

    private fun matchesJob(j: JobRow, q: String, batchPaidAt: String?): Boolean {
        if (q.isEmpty()) return true
        val amountText = Money.formatNum(j.cents).replace(",", "")
        return j.dev.lowercase(Locale.ROOT).contains(q) ||
            j.pr.lowercase(Locale.ROOT).contains(q) ||
            j.date.lowercase(Locale.ROOT).contains(q) ||
            (j.remote && q.length >= 2 && "عن بعد".contains(q)) ||
            amountText.contains(q) ||
            (batchPaidAt != null && batchPaidAt.lowercase(Locale.ROOT).contains(q))
    }
}

object TrashRetention {
    const val DAYS_TO_KEEP = 30
    const val ONE_DAY_MS = 86_400_000L
    const val RETENTION_MS = DAYS_TO_KEEP * ONE_DAY_MS

    fun isExpired(deletedAtMs: Long, nowMs: Long): Boolean =
        deletedAtMs > 1L && (nowMs - deletedAtMs) >= RETENTION_MS

    fun remainingDays(deletedAtMs: Long, nowMs: Long): Int {
        if (deletedAtMs <= 1L) return DAYS_TO_KEEP
        val elapsed = (nowMs - deletedAtMs).coerceAtLeast(0L)
        val remainingMs = (RETENTION_MS - elapsed).coerceAtLeast(0L)
        return ((remainingMs + ONE_DAY_MS - 1L) / ONE_DAY_MS).toInt().coerceIn(0, DAYS_TO_KEEP)
    }

    fun expiredRecordIds(records: List<RecordRow>, nowMs: Long): List<Long> =
        records.filter { it.deletedAt > 0L && isExpired(it.deletedAt, nowMs) }.map { it.n }

    fun expiredJobIds(jobs: List<JobRow>, nowMs: Long): List<Long> =
        jobs.filter { it.deletedAt > 0L && isExpired(it.deletedAt, nowMs) }.map { it.n }
}

sealed class RemoteWagePlan {
    data object NoChange : RemoteWagePlan()
    data class ArchivedProtected(val batchId: Long) : RemoteWagePlan()
    data class NeedsAmountPrompt(
        val linkedRecord: RecordRow,
        val groupCount: Int
    ) : RemoteWagePlan()
    data class SubtractFromRecord(
        val linkedRecord: RecordRow,
        val subtractCents: Long,
        val nextRecordCents: Long,
        val trashRecord: Boolean,
        val remainingGroup: List<JobRow>
    ) : RemoteWagePlan()
}

object RemoteWageLogic {
    fun planForJobRemovalOrUnlink(
        job: JobRow,
        allRecords: List<RecordRow>,
        allJobs: List<JobRow>,
        overrideSubtractCents: Long? = null
    ): RemoteWagePlan {
        if (!job.remote || job.rid == 0L) return RemoteWagePlan.NoChange
        if (job.batch != 0L) return RemoteWagePlan.ArchivedProtected(job.batch)

        val linkedRec = allRecords.firstOrNull {
            it.oldId == job.rid && it.deletedAt == 0L
        } ?: return RemoteWagePlan.NoChange

        if (linkedRec.batch != 0L) {
            return RemoteWagePlan.ArchivedProtected(linkedRec.batch)
        }

        val group = allJobs.filter {
            it.deletedAt == 0L && it.rid == job.rid && it.batch == 0L
        }
        val remaining = group.filter { it.n != job.n }

        val subtractCents = when {
            overrideSubtractCents != null -> overrideSubtractCents.coerceIn(0L, linkedRec.cents)
            job.wage >= 0L -> job.wage.coerceIn(0L, linkedRec.cents)
            group.size <= 1 -> linkedRec.cents
            else -> return RemoteWagePlan.NeedsAmountPrompt(linkedRec, group.size)
        }

        val nextCents = (linkedRec.cents - subtractCents).coerceAtLeast(0L)
        return RemoteWagePlan.SubtractFromRecord(
            linkedRecord = linkedRec,
            subtractCents = subtractCents,
            nextRecordCents = nextCents,
            trashRecord = nextCents <= 0L,
            remainingGroup = remaining
        )
    }
}

object BackupReminder {
    const val ONE_DAY_MS = 86_400_000L

    fun isManualBackupOverdue(
        lastManualBackupMs: Long,
        firstDataMs: Long,
        hasData: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        days: Int = 7
    ): Boolean {
        if (!hasData) return false
        val thresholdMs = days * ONE_DAY_MS
        return if (lastManualBackupMs > 0L) {
            (nowMs - lastManualBackupMs) >= thresholdMs
        } else {
            firstDataMs > 0L && (nowMs - firstDataMs) >= thresholdMs
        }
    }

    fun earliestDataTimestampMs(
        records: List<RecordRow>,
        jobs: List<JobRow>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val dates = (records.asSequence().filter { it.deletedAt == 0L }.map { it.date } +
            jobs.asSequence().filter { it.deletedAt == 0L }.map { it.date })
            .filter { it.length >= 10 }
            .mapNotNull { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
        val earliest = dates.minOrNull() ?: return 0L
        return earliest.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }
}

object BackupSafety {
    fun isValidBackupPayload(raw: String): Boolean {
        val clean = raw.removePrefix("\uFEFF").trim()
        if (clean.isEmpty()) return false
        return runCatching {
            val obj = JSONObject(clean)
            if (obj.optInt("enc", 0) != 0) {
                obj.optString("salt").isNotBlank() &&
                    obj.optString("iv").isNotBlank() &&
                    obj.optString("data").isNotBlank()
            } else {
                obj.optJSONArray("items") != null
            }
        }.getOrDefault(false)
    }

    fun hasMeaningfulData(snapshot: Snapshot?): Boolean {
        if (snapshot == null) return false
        return snapshot.records.any { it.deletedAt == 0L } ||
            snapshot.jobs.any { it.deletedAt == 0L } ||
            snapshot.payments.isNotEmpty()
    }

    fun shouldBlockOverwrite(existingHasData: Boolean, incomingRaw: String): Boolean {
        if (!isValidBackupPayload(incomingRaw)) return true
        if (!existingHasData) return false
        val obj = runCatching { JSONObject(incomingRaw.removePrefix("\uFEFF")) }.getOrNull() ?: return true
        if (obj.optInt("enc", 0) != 0) return false
        val items = obj.optJSONArray("items")
        val archive = obj.optJSONArray("archive")
        val jobs = obj.optJSONArray("jobs")
        val incomingEmpty = (items?.length() ?: 0) == 0 &&
            (archive?.length() ?: 0) == 0 &&
            (jobs?.length() ?: 0) == 0
        return incomingEmpty
    }
}

data class SettingsData(
    val currency: String = "DH",
    val defaultRate: Int = 10,
    val carry: Long = 0L,
    val alertHours: Int = 16,
    val shareDetail: Boolean = true,
    val shareIncludeJobs: Boolean = true,
    val shareIncludeJobPrices: Boolean = true,
    val shareHideCreditScopes: Set<String> = emptySet(),
    val hideDueAmount: Boolean = false,
    val trashAutoClean: Boolean = true,
    val hiddenDevices: Set<String> = emptySet(),
    val hiddenProblems: Set<String> = emptySet(),
    // Phase 9.6 customization & feature flags
    val accentMode: String = AccentMode.WARM_PAPER.key,
    val accentColorHex: String = AppColorPalette.DEFAULT_HEX,
    val fontScalePct: Int = FontScaleUtils.DEFAULT_PCT,
    val motionLevel: Int = MotionLevel.FULL.code,
    val hapticsEnabled: Boolean = true,
    val iconFollowsColor: Boolean = true,
    val featureItems: Boolean = true,
    val featureRemote: Boolean = true,
    val featureCredit: Boolean = true,
    val featureBreak: Boolean = true,
    val featureSearch: Boolean = true,
    val featureSwipeTabs: Boolean = true,
    val itemsSearchEnabled: Boolean = true,
    val itemsSuggestionsEnabled: Boolean = true,
    val itemsSuggestionsLimit: Int = SuggestionLimitUtils.DEFAULT,
    val itemsLastPriceHint: Boolean = true
) {
    fun applyToHeader(rawHeader: String): String {
        val obj = runCatching { JSONObject(rawHeader) }.getOrElse { JSONObject() }
        obj.put("currency", currency.ifBlank { "DH" })
        obj.put("rate", defaultRate.coerceIn(1, 10000))
        obj.put("carry", Batches.centsToHeaderDouble(carry))
        obj.put(
            "appSettings",
            JSONObject().apply {
                put("alertHours", alertHours.coerceIn(8, 24))
                put("shareDetail", shareDetail)
                put("shareIncludeJobs", shareIncludeJobs)
                put("shareIncludeJobPrices", shareIncludeJobPrices)
                put("shareHideCreditScopes", JSONArray(shareHideCreditScopes.sorted()))
                put("hideDueAmount", hideDueAmount)
                put("trashAutoClean", trashAutoClean)
                put("hiddenDevices", JSONArray(hiddenDevices.sorted()))
                put("hiddenProblems", JSONArray(hiddenProblems.sorted()))
                put("accentMode", AccentMode.fromKey(accentMode).key)
                put("accentColorHex", AppColorPalette.parseHexColor(accentColorHex)?.let(AppColorPalette::formatHexColor) ?: AppColorPalette.DEFAULT_HEX)
                put("fontScalePct", FontScaleUtils.clamp(fontScalePct))
                put("motionLevel", MotionLevel.fromCode(motionLevel).code)
                put("hapticsEnabled", hapticsEnabled)
                put("iconFollowsColor", iconFollowsColor)
                put("featureItems", featureItems)
                put("featureRemote", featureRemote)
                put("featureCredit", featureCredit)
                put("featureBreak", featureBreak)
                put("featureSearch", featureSearch)
                put("featureSwipeTabs", featureSwipeTabs)
                put("itemsSearchEnabled", itemsSearchEnabled)
                put("itemsSuggestionsEnabled", itemsSuggestionsEnabled)
                put("itemsSuggestionsLimit", SuggestionLimitUtils.clamp(itemsSuggestionsLimit))
                put("itemsLastPriceHint", itemsLastPriceHint)
            }
        )
        return obj.toString()
    }

    companion object {
        fun fromHeader(rawHeader: String): SettingsData {
            val obj = runCatching { JSONObject(rawHeader) }.getOrElse { JSONObject() }
            val currency = obj.optString("currency", "DH").ifBlank { "DH" }
            val rate = obj.optInt("rate", 10).takeIf { it > 0 } ?: 10
            val carry = Money.cents(obj.optDouble("carry", 0.0))
            val app = obj.optJSONObject("appSettings")
            if (app == null) {
                val base = SettingsData(
                    currency = currency,
                    defaultRate = rate,
                    carry = carry
                )
                return LegacyAppearanceImport.parseFromBackupJson(rawHeader).applyTo(base)
            }
            val parsedHex = AppColorPalette.parseHexColor(app.optString("accentColorHex", AppColorPalette.DEFAULT_HEX))
                ?.let(AppColorPalette::formatHexColor)
                ?: AppColorPalette.DEFAULT_HEX
            return SettingsData(
                currency = currency,
                defaultRate = rate,
                carry = carry,
                alertHours = app.optInt("alertHours", 16).coerceIn(8, 24),
                shareDetail = app.optBoolean("shareDetail", true),
                shareIncludeJobs = app.optBoolean("shareIncludeJobs", true),
                shareIncludeJobPrices = app.optBoolean("shareIncludeJobPrices", true),
                shareHideCreditScopes = app.optJSONArray("shareHideCreditScopes").toStringSet(),
                hideDueAmount = app.optBoolean("hideDueAmount", false),
                trashAutoClean = app.optBoolean("trashAutoClean", true),
                hiddenDevices = app.optJSONArray("hiddenDevices").toStringSet(),
                hiddenProblems = app.optJSONArray("hiddenProblems").toStringSet(),
                accentMode = AccentMode.fromKey(app.optString("accentMode", AccentMode.WARM_PAPER.key)).key,
                accentColorHex = parsedHex,
                fontScalePct = FontScaleUtils.clamp(app.optInt("fontScalePct", FontScaleUtils.DEFAULT_PCT)),
                motionLevel = MotionLevel.fromCode(app.optInt("motionLevel", MotionLevel.FULL.code)).code,
                hapticsEnabled = app.optBoolean("hapticsEnabled", true),
                iconFollowsColor = app.optBoolean("iconFollowsColor", true),
                featureItems = app.optBoolean("featureItems", true),
                featureRemote = app.optBoolean("featureRemote", true),
                featureCredit = app.optBoolean("featureCredit", true),
                featureBreak = app.optBoolean("featureBreak", true),
                featureSearch = app.optBoolean("featureSearch", true),
                featureSwipeTabs = app.optBoolean("featureSwipeTabs", true),
                itemsSearchEnabled = app.optBoolean("itemsSearchEnabled", true),
                itemsSuggestionsEnabled = app.optBoolean("itemsSuggestionsEnabled", true),
                itemsSuggestionsLimit = SuggestionLimitUtils.clamp(app.optInt("itemsSuggestionsLimit", SuggestionLimitUtils.DEFAULT)),
                itemsLastPriceHint = app.optBoolean("itemsLastPriceHint", true)
            )
        }

        private fun JSONArray?.toStringSet(): Set<String> {
            if (this == null) return emptySet()
            val out = mutableSetOf<String>()
            for (i in 0 until length()) {
                val s = optString(i).trim()
                if (s.isNotEmpty()) out.add(s)
            }
            return out
        }
    }
}

object MigrationSql {
    const val CREATE_ACTIVE_SHIFT_TABLE =
        "CREATE TABLE IF NOT EXISTS `active_shift` (`n` INTEGER NOT NULL, `date` TEXT NOT NULL, `start` TEXT NOT NULL, `brk` REAL NOT NULL, `breakAt` INTEGER NOT NULL, PRIMARY KEY(`n`))"

    const val CREATE_SETTINGS_TABLE =
        "CREATE TABLE IF NOT EXISTS `settings` (`n` INTEGER NOT NULL, `currency` TEXT NOT NULL, `rate` INTEGER NOT NULL, `carry` INTEGER NOT NULL, `alertHours` INTEGER NOT NULL, `shareDetail` INTEGER NOT NULL, `shareJobs` INTEGER NOT NULL, `shareJobPrices` INTEGER NOT NULL, `shareHideCredit` TEXT NOT NULL, `hideDueAmount` INTEGER NOT NULL, `trashAutoClean` INTEGER NOT NULL, `hiddenDevices` TEXT NOT NULL, `hiddenProblems` TEXT NOT NULL, PRIMARY KEY(`n`))"

    val ALTER_SETTINGS_V2_TO_V3 = listOf(
        "ALTER TABLE `settings` ADD COLUMN `accentMode` TEXT NOT NULL DEFAULT 'warm_paper'",
        "ALTER TABLE `settings` ADD COLUMN `accentColorHex` TEXT NOT NULL DEFAULT '#2C6E69'",
        "ALTER TABLE `settings` ADD COLUMN `fontScalePct` INTEGER NOT NULL DEFAULT 100",
        "ALTER TABLE `settings` ADD COLUMN `motionLevel` INTEGER NOT NULL DEFAULT 2",
        "ALTER TABLE `settings` ADD COLUMN `hapticsEnabled` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `iconFollowsColor` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `featureItems` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `featureRemote` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `featureCredit` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `featureBreak` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `featureSearch` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `featureSwipeTabs` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `itemsSearchEnabled` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `itemsSuggestionsEnabled` INTEGER NOT NULL DEFAULT 1",
        "ALTER TABLE `settings` ADD COLUMN `itemsSuggestionsLimit` INTEGER NOT NULL DEFAULT 8",
        "ALTER TABLE `settings` ADD COLUMN `itemsLastPriceHint` INTEGER NOT NULL DEFAULT 1"
    )
}
