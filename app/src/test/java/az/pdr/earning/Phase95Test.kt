package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class Phase95Test {
    private fun rec(
        n: Long,
        oldId: Long,
        batch: Long = 0L,
        type: String = "work",
        date: String = "2026-12-20",
        cents: Long = 5000L,
        remote: Boolean = true,
        note: String = "عن بعد",
        deletedAt: Long = 0L
    ) = RecordRow(
        batch = batch,
        oldId = oldId,
        type = type,
        date = date,
        startTime = "",
        endTime = "",
        brk = 0.0,
        mins = if (remote || type != "work") 0.0 else 60.0,
        rate = if (remote || type != "work") 0 else 10,
        cents = cents,
        remote = remote,
        note = note,
        deletedAt = deletedAt,
        n = n
    )

    private fun job(
        n: Long,
        oldId: Long,
        batch: Long = 0L,
        date: String = "2026-12-20",
        dev: String = "iPhone 13",
        pr: String = "شاشة",
        cents: Long = 30000L,
        remote: Boolean = true,
        rid: Long = 100L,
        wage: Long = 2000L,
        deletedAt: Long = 0L,
        ab: Long = 0L
    ) = JobRow(
        batch = batch,
        oldId = oldId,
        date = date,
        t = oldId,
        dev = dev,
        pr = pr,
        cents = cents,
        remote = remote,
        rid = rid,
        wage = wage,
        deletedAt = deletedAt,
        ab = ab,
        n = n
    )

    @Test
    fun remoteTrash_subtractsKnownWageAndKeepsRecord() {
        val r = rec(n = 1, oldId = 100, cents = 5000L)
        val j1 = job(n = 1, oldId = 1, rid = 100, wage = 2000L, dev = "A")
        val j2 = job(n = 2, oldId = 2, rid = 100, wage = 3000L, dev = "B")

        val plan = RemoteWageLogic.planForJobRemovalOrUnlink(j1, listOf(r), listOf(j1, j2))
        assertTrue(plan is RemoteWagePlan.SubtractFromRecord)
        val s = plan as RemoteWagePlan.SubtractFromRecord
        assertEquals(2000L, s.subtractCents)
        assertEquals(3000L, s.nextRecordCents)
        assertFalse(s.trashRecord)
        assertEquals(listOf(j2), s.remainingGroup)
    }

    @Test
    fun remoteTrash_trashesRecordWhenWageHitsZero() {
        val r = rec(n = 1, oldId = 100, cents = 2000L)
        val j1 = job(n = 1, oldId = 1, rid = 100, wage = 2000L)

        val plan = RemoteWageLogic.planForJobRemovalOrUnlink(j1, listOf(r), listOf(j1))
        assertTrue(plan is RemoteWagePlan.SubtractFromRecord)
        val s = plan as RemoteWagePlan.SubtractFromRecord
        assertEquals(0L, s.nextRecordCents)
        assertTrue(s.trashRecord)
    }

    @Test
    fun remoteTrash_unknownWageInGroupPromptsUser() {
        val r = rec(n = 1, oldId = 100, cents = 5000L)
        val j1 = job(n = 1, oldId = 1, rid = 100, wage = -1L)
        val j2 = job(n = 2, oldId = 2, rid = 100, wage = -1L)

        val prompt = RemoteWageLogic.planForJobRemovalOrUnlink(j1, listOf(r), listOf(j1, j2))
        assertTrue(prompt is RemoteWagePlan.NeedsAmountPrompt)
        assertEquals(2, (prompt as RemoteWagePlan.NeedsAmountPrompt).groupCount)

        val resolved = RemoteWageLogic.planForJobRemovalOrUnlink(
            j1,
            listOf(r),
            listOf(j1, j2),
            overrideSubtractCents = 1500L
        )
        assertTrue(resolved is RemoteWagePlan.SubtractFromRecord)
        assertEquals(3500L, (resolved as RemoteWagePlan.SubtractFromRecord).nextRecordCents)
    }

    @Test
    fun remoteTrash_singleUnknownWageSubtractsFullRecord() {
        val r = rec(n = 1, oldId = 100, cents = 4200L)
        val j1 = job(n = 1, oldId = 1, rid = 100, wage = -1L)

        val plan = RemoteWageLogic.planForJobRemovalOrUnlink(j1, listOf(r), listOf(j1))
        assertTrue(plan is RemoteWagePlan.SubtractFromRecord)
        val s = plan as RemoteWagePlan.SubtractFromRecord
        assertEquals(4200L, s.subtractCents)
        assertTrue(s.trashRecord)
    }

    @Test
    fun remoteTrash_protectsArchivedBatchAmounts() {
        val archivedRec = rec(n = 1, oldId = 100, batch = 55L, cents = 5000L)
        val archivedJob = job(n = 1, oldId = 1, batch = 55L, rid = 100, wage = 2000L)

        val plan = RemoteWageLogic.planForJobRemovalOrUnlink(
            archivedJob,
            listOf(archivedRec),
            listOf(archivedJob)
        )
        assertTrue(plan is RemoteWagePlan.ArchivedProtected)
        assertEquals(55L, (plan as RemoteWagePlan.ArchivedProtected).batchId)
    }

    @Test
    fun globalSearch_findsCurrentAndArchivedIgnoringTrash() {
        val snap = Snapshot(
            header = "{}",
            currency = "DH",
            carry = 0L,
            records = listOf(
                rec(n = 1, oldId = 10, batch = 0L, date = "2026-12-20", note = "إصلاح خاص"),
                rec(n = 2, oldId = 20, batch = 7L, date = "2026-11-10", note = "تحديث نظام"),
                rec(n = 3, oldId = 30, batch = 0L, date = "2026-12-19", note = "خاص محذوف", deletedAt = 12345L)
            ),
            payments = listOf(PaymentRow(id = 7L, paidAt = "2026-11-15", due = 5000L, received = 5000L, carryIn = 0L, remain = 0L, adj = 0L)),
            pays = emptyList(),
            jobs = listOf(
                job(n = 1, oldId = 1, batch = 0L, date = "2026-12-21", dev = "Samsung S23", pr = "بطارية"),
                job(n = 2, oldId = 2, batch = 7L, date = "2026-11-12", dev = "iPhone 12", pr = "بطارية")
            ),
            oddRates = 0
        )

        val batteryAll = GlobalSearch.search(snap, "بطارية", GlobalSearchFilter.ALL)
        assertEquals(2, batteryAll.size)

        val batteryArchive = GlobalSearch.search(snap, "بطارية", GlobalSearchFilter.ARCHIVE)
        assertEquals(1, batteryArchive.size)
        assertEquals("2026-11-15", batteryArchive.single().batchPaidAt)

        val noteSearch = GlobalSearch.search(snap, "خاص", GlobalSearchFilter.RECORDS)
        assertEquals(1, noteSearch.size)
        assertEquals(10L, (noteSearch.single() as GlobalSearchResult.Record).row.oldId)
    }

    @Test
    fun trashRetention_expiresAfter30Days() {
        val now = 40L * TrashRetention.ONE_DAY_MS
        val fresh = now - 5L * TrashRetention.ONE_DAY_MS
        val expired = now - 30L * TrashRetention.ONE_DAY_MS

        assertFalse(TrashRetention.isExpired(fresh, now))
        assertEquals(25, TrashRetention.remainingDays(fresh, now))
        assertTrue(TrashRetention.isExpired(expired, now))
        assertEquals(0, TrashRetention.remainingDays(expired, now))

        val recs = listOf(
            rec(n = 1, oldId = 1, deletedAt = fresh),
            rec(n = 2, oldId = 2, deletedAt = expired),
            rec(n = 3, oldId = 3, deletedAt = 0L)
        )
        assertEquals(listOf(2L), TrashRetention.expiredRecordIds(recs, now))
    }

    @Test
    fun backupReminder_triggersAfter7DaysWithNoManualBackup() {
        val dayMs = BackupReminder.ONE_DAY_MS
        val now = 20L * dayMs

        assertFalse(BackupReminder.isManualBackupOverdue(0L, 10L * dayMs, hasData = false, nowMs = now))
        assertFalse(BackupReminder.isManualBackupOverdue(0L, 15L * dayMs, hasData = true, nowMs = now))
        assertTrue(BackupReminder.isManualBackupOverdue(0L, 13L * dayMs, hasData = true, nowMs = now))
        assertFalse(BackupReminder.isManualBackupOverdue(16L * dayMs, 1L * dayMs, hasData = true, nowMs = now))
        assertTrue(BackupReminder.isManualBackupOverdue(12L * dayMs, 1L * dayMs, hasData = true, nowMs = now))

        val earliest = BackupReminder.earliestDataTimestampMs(
            listOf(rec(n = 1, oldId = 1, date = "2026-03-10")),
            listOf(job(n = 1, oldId = 1, date = "2026-03-02")),
            ZoneOffset.UTC
        )
        assertTrue(earliest > 0L)
    }

    @Test
    fun backupSafety_validatesPayloadAndBlocksEmptyOverwrite() {
        assertFalse(BackupSafety.isValidBackupPayload(""))
        assertFalse(BackupSafety.isValidBackupPayload("not-json"))
        assertTrue(BackupSafety.isValidBackupPayload("""{"items":[]}"""))
        assertTrue(BackupSafety.isValidBackupPayload("""{"enc":1,"salt":"a","iv":"b","data":"c"}"""))

        assertTrue(BackupSafety.shouldBlockOverwrite(existingHasData = true, incomingRaw = """{"items":[]}"""))
        assertFalse(BackupSafety.shouldBlockOverwrite(existingHasData = false, incomingRaw = """{"items":[]}"""))
        assertFalse(BackupSafety.shouldBlockOverwrite(existingHasData = true, incomingRaw = """{"items":[{"type":"adv"}]}"""))
    }

    @Test
    fun settingsData_roundTripsThroughHeaderAndDefaultsLegacy() {
        val legacy = SettingsData.fromHeader("""{"currency":"MAD","rate":12,"carry":5.5}""")
        assertEquals("MAD", legacy.currency)
        assertEquals(12, legacy.defaultRate)
        assertEquals(550L, legacy.carry)
        assertTrue(legacy.trashAutoClean)

        val custom = SettingsData(
            currency = "EUR",
            defaultRate = 15,
            carry = -250L,
            alertHours = 20,
            shareDetail = false,
            shareIncludeJobs = true,
            shareIncludeJobPrices = false,
            shareHideCreditScopes = setOf("current"),
            hideDueAmount = true,
            trashAutoClean = false,
            hiddenDevices = setOf("old_dev"),
            hiddenProblems = setOf("old_pr")
        )
        val encoded = custom.applyToHeader("""{"version":5}""")
        val decoded = SettingsData.fromHeader(encoded)
        assertEquals(custom, decoded)
    }

    @Test
    fun migrationSql_definesExpectedTables() {
        assertTrue(MigrationSql.CREATE_ACTIVE_SHIFT_TABLE.contains("`active_shift`"))
        assertTrue(MigrationSql.CREATE_ACTIVE_SHIFT_TABLE.contains("`breakAt`"))
        assertTrue(MigrationSql.CREATE_SETTINGS_TABLE.contains("`settings`"))
        assertTrue(MigrationSql.CREATE_SETTINGS_TABLE.contains("`trashAutoClean`"))
    }
}
