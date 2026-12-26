package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class Phase10And11ExtrasTest {
    private val zone = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int, min: Int): Long =
        LocalDateTime.of(year, month, day, hour, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun unifiedNotificationShowsWifiOnlyWithoutPromotionWhenNoShift() {
        val c = ShiftNotificationLogic.buildContent(
            shift = null,
            wifiStatus = "على شبكة العمل",
            nowMs = ms(2026, 12, 26, 9, 0),
            confirming = false,
            liveShiftEnabled = true
        )
        assertEquals("على شبكة العمل", c.title)
        assertFalse(c.requestPromoted)
        assertFalse(c.usesChronometer)
        assertFalse(c.showActions)
        assertNull(c.shortCriticalText)
    }

    @Test
    fun unifiedNotificationCombinesShiftAndWifiAndPromotesWhenActive() {
        val shift = Shift(date = "2026-12-26", start = "09:00")
        val now = ms(2026, 12, 26, 11, 30)
        val running = ShiftNotificationLogic.buildContent(
            shift = shift,
            wifiStatus = "على شبكة العمل",
            nowMs = now,
            confirming = false,
            liveShiftEnabled = true
        )
        assertTrue(running.requestPromoted)
        assertTrue(running.usesChronometer)
        assertTrue(running.showActions)
        assertTrue(running.title.contains("09:00"))
        assertTrue(running.text.contains("على شبكة العمل"))

        val onBreak = ShiftNotificationLogic.buildContent(
            shift = shift.copy(breakAt = ms(2026, 12, 26, 11, 0)),
            wifiStatus = "خارج العمل",
            nowMs = now,
            confirming = false,
            liveShiftEnabled = true
        )
        assertTrue(onBreak.requestPromoted)
        assertFalse(onBreak.usesChronometer)
        assertEquals("استراحة", onBreak.shortCriticalText)
        assertTrue(onBreak.text.contains("خارج العمل"))

        val confirm = ShiftNotificationLogic.buildContent(
            shift = shift,
            wifiStatus = "على شبكة العمل",
            nowMs = now,
            confirming = true,
            liveShiftEnabled = true
        )
        assertTrue(confirm.requestPromoted)
        assertFalse(confirm.usesChronometer)
        assertEquals("تأكيد؟", confirm.shortCriticalText)
    }

    @Test
    fun unifiedNotificationDisablesPromotionWhenLiveShiftSettingIsOff() {
        val shift = Shift(date = "2026-12-26", start = "09:00")
        val c = ShiftNotificationLogic.buildContent(
            shift = shift,
            wifiStatus = "خارج العمل",
            nowMs = ms(2026, 12, 26, 10, 0),
            confirming = false,
            liveShiftEnabled = false
        )
        assertEquals("خارج العمل", c.title)
        assertFalse(c.requestPromoted)
        assertFalse(c.showActions)
    }

    @Test
    fun quickSettingsTileRequiresTwoTapConfirmationForBothClockInAndClockOut() {
        val t0 = ms(2026, 12, 26, 9, 0)

        // Idle
        val idle = WorkTileLogic.computeUiState(null, TileAction.NONE, 0L, t0)
        assertFalse(idle.active)
        assertEquals("دخول العمل", idle.label)

        // First tap arms clock-in
        val armIn = WorkTileLogic.computeUiState(null, TileAction.CLOCK_IN, t0, t0 + 1_000L)
        assertTrue(armIn.active)
        assertEquals("تأكيد الدخول؟", armIn.label)
        assertTrue(WorkTileLogic.isArmedFor(TileAction.CLOCK_IN, TileAction.CLOCK_IN, t0, t0 + 3_500L))

        // Auto-expires after 4 seconds
        assertFalse(WorkTileLogic.isArmedFor(TileAction.CLOCK_IN, TileAction.CLOCK_IN, t0, t0 + 4_500L))
        val expiredIn = WorkTileLogic.computeUiState(null, TileAction.CLOCK_IN, t0, t0 + 4_500L)
        assertFalse(expiredIn.active)
        assertEquals("دخول العمل", expiredIn.label)

        // Open shift
        val shift = Shift(date = "2026-12-26", start = "09:00")
        val open = WorkTileLogic.computeUiState(shift, TileAction.NONE, 0L, t0 + 3_600_000L)
        assertTrue(open.active)
        assertEquals("العمل جارٍ", open.label)

        // Mismatched armed action ignored
        assertFalse(WorkTileLogic.isArmedFor(TileAction.CLOCK_OUT, TileAction.CLOCK_IN, t0, t0 + 500L))

        // Armed clock-out
        val armOut = WorkTileLogic.computeUiState(shift, TileAction.CLOCK_OUT, t0 + 3_600_000L, t0 + 3_601_000L)
        assertTrue(armOut.active)
        assertEquals("تأكيد الخروج؟", armOut.label)

        // Break state
        val brkShift = shift.copy(breakAt = t0 + 3_600_000L)
        val brk = WorkTileLogic.computeUiState(brkShift, TileAction.NONE, 0L, t0 + 3_900_000L)
        assertTrue(brk.active)
        assertEquals("استراحة", brk.label)
    }

    @Test
    fun unloggedWifiDaysExcludesRecordedSkippedDoneOpenAndPendingDays() {
        val workIds = setOf("Shop-WiFi")
        val now = ms(2026, 12, 26, 18, 0)
        val events = listOf(
            // Dec 22: unlogged with 2 sessions (30m break) -> INCLUDE
            WifiEvent(ms(2026, 12, 22, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 22, 12, 0), false, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 22, 12, 30), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 22, 17, 0), false, "Shop-WiFi", "Shop-WiFi"),
            // Dec 23: already recorded -> EXCLUDE
            WifiEvent(ms(2026, 12, 23, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 23, 17, 0), false, "Shop-WiFi", "Shop-WiFi"),
            // Dec 24: skipped -> EXCLUDE
            WifiEvent(ms(2026, 12, 24, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 24, 17, 0), false, "Shop-WiFi", "Shop-WiFi"),
            // Dec 25: non-work network -> EXCLUDE
            WifiEvent(ms(2026, 12, 25, 10, 0), true, "Home-WiFi", "Home-WiFi"),
            WifiEvent(ms(2026, 12, 25, 16, 0), false, "Home-WiFi", "Home-WiFi"),
            // Dec 26: ended 5 min ago (pending merge gap) -> EXCLUDE
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 17, 55), false, "Shop-WiFi", "Shop-WiFi")
        )
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)
        val skippedKeys = sessions
            .filter { WifiLogic.formatYmd(it.startMs, zone) == "2026-12-24" }
            .flatMap { it.keys }
            .toSet()

        val result = WifiLogic.buildUnloggedDaysByDate(
            sessions = sessions,
            workIds = workIds,
            existingWorkDates = setOf("2026-12-23"),
            doneKeys = emptySet(),
            skippedKeys = skippedKeys,
            nowMs = now,
            zoneId = zone
        )

        assertEquals(setOf("2026-12-22"), result.keys)
        val dec22 = result["2026-12-22"]
        assertNotNull(dec22)
        assertTrue(dec22!!.canMerge)
        assertEquals(30, dec22.mergedBreakMins)
        assertEquals(ms(2026, 12, 22, 9, 0), dec22.mergedStartMs)
        assertEquals(ms(2026, 12, 22, 17, 0), dec22.mergedEndMs)

        // Calendar integration check
        val month = Analytics.calendarMonth(
            yearMonth = YearMonth.of(2026, 12),
            allRecords = emptyList(),
            allJobs = emptyList(),
            today = LocalDate.of(2026, 12, 26),
            unloggedWifiByDate = result
        )
        assertEquals(1, month.unloggedWifiCount)
        assertNotNull(month.days.first { it.date == "2026-12-22" }.unloggedWifi)
        assertNull(month.days.first { it.date == "2026-12-26" }.unloggedWifi)
    }

    @Test
    fun unloggedWifiDaysExcludesDayWithOpenSession() {
        val workIds = setOf("Shop-WiFi")
        val now = ms(2026, 12, 26, 16, 0)
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 11, 0), false, "Shop-WiFi", "Shop-WiFi"),
            // Still open
            WifiEvent(ms(2026, 12, 26, 12, 0), true, "Shop-WiFi", "Shop-WiFi")
        )
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)
        val result = WifiLogic.buildUnloggedDaysByDate(
            sessions = sessions,
            workIds = workIds,
            existingWorkDates = emptySet(),
            doneKeys = emptySet(),
            skippedKeys = emptySet(),
            nowMs = now,
            zoneId = zone
        )
        assertTrue(result.isEmpty())
    }
}
