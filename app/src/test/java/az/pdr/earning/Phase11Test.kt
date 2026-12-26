package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class Phase11Test {
    private val zone = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int, min: Int): Long =
        LocalDateTime.of(year, month, day, hour, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun gapMergingCombinesCloseSessionsOnWorkNetworks() {
        val workIds = setOf("Shop-WiFi", "Shop-5G")
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 12, 0), false, "Shop-WiFi", "Shop-WiFi"),
            // 5-minute gap (< 10m) switching to second work network -> should merge!
            WifiEvent(ms(2026, 12, 26, 12, 5), true, "Shop-5G", "Shop-5G"),
            WifiEvent(ms(2026, 12, 26, 17, 0), false, "Shop-5G", "Shop-5G")
        )
        val now = ms(2026, 12, 26, 18, 0)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)

        assertEquals(1, sessions.size)
        assertEquals(2, sessions[0].parts)
        assertEquals(ms(2026, 12, 26, 9, 0), sessions[0].startMs)
        assertEquals(ms(2026, 12, 26, 17, 0), sessions[0].endMs)
        assertFalse(sessions[0].pending)
        assertFalse(sessions[0].open)
    }

    @Test
    fun suggestionsGroupSameDayAndComputeMergeBreak() {
        val workIds = setOf("Shop-WiFi")
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 12, 0), false, "Shop-WiFi", "Shop-WiFi"),
            // 60-minute lunch break (> 10m) -> separate sessions, mergeable for the day!
            WifiEvent(ms(2026, 12, 26, 13, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 18, 0), false, "Shop-WiFi", "Shop-WiFi")
        )
        val now = ms(2026, 12, 26, 19, 0)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)
        val suggestions = WifiLogic.buildSuggestions(
            sessions = sessions,
            workIds = workIds,
            existingWorkDates = setOf("2026-12-26"),
            doneKeys = emptySet(),
            skippedKeys = emptySet(),
            nowMs = now,
            zoneId = zone
        )

        assertEquals(1, suggestions.size)
        val day = suggestions[0]
        assertTrue(day.hasExistingRecord)
        assertTrue(day.canMerge)
        assertEquals(60, day.mergedBreakMins)
        assertEquals(2, day.sessions.size)
        assertEquals(ms(2026, 12, 26, 9, 0), day.mergedStartMs)
        assertEquals(ms(2026, 12, 26, 18, 0), day.mergedEndMs)
    }

    @Test
    fun pendingGraceWindowHidesFreshlyDisconnectedSession() {
        val workIds = setOf("Shop-WiFi")
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 17, 0), false, "Shop-WiFi", "Shop-WiFi")
        )
        val justLeft = ms(2026, 12, 26, 17, 4)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, justLeft)
        assertTrue(sessions[0].pending)
        assertEquals(0, WifiLogic.pendingCount(sessions, workIds, emptySet(), emptySet(), justLeft))

        val later = ms(2026, 12, 26, 17, 15)
        val readySessions = WifiLogic.pairAndMergeSessions(events, workIds, later)
        assertFalse(readySessions[0].pending)
        assertEquals(1, WifiLogic.pendingCount(readySessions, workIds, emptySet(), emptySet(), later))
    }

    @Test
    fun doneAndSkippedSessionsAreExcludedFromSuggestions() {
        val workIds = setOf("Shop-WiFi")
        val startMs = ms(2026, 12, 26, 9, 0)
        val events = listOf(
            WifiEvent(startMs, true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 17, 0), false, "Shop-WiFi", "Shop-WiFi")
        )
        val now = ms(2026, 12, 26, 18, 0)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)
        assertEquals(0, WifiLogic.pendingCount(sessions, workIds, setOf(startMs.toString()), emptySet(), now))
        assertEquals(0, WifiLogic.pendingCount(sessions, workIds, emptySet(), setOf(startMs.toString()), now))
    }

    @Test
    fun exitComparisonFlagsOnlySignificantDifferencesOverTenMinutes() {
        val workIds = setOf("Shop-WiFi")
        val shift = Shift(date = "2026-12-26", start = "09:30", brk = 0.0, breakAt = 0L)
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"), // 30m earlier
            WifiEvent(ms(2026, 12, 26, 17, 0), false, "Shop-WiFi", "Shop-WiFi") // 35m earlier than 17:35
        )
        val now = ms(2026, 12, 26, 17, 35)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)

        val cmp = WifiLogic.compareWithShift(shift, sessions, workIds, "17:35", now, zone)
        assertNotNull(cmp)
        assertEquals("09:00", cmp!!.wifiStart)
        assertEquals(-30, cmp.startDiffMins)
        assertEquals("17:00", cmp.wifiEnd)
        assertEquals(35, cmp.endDiffMins)

        val closeShift = Shift(date = "2026-12-26", start = "09:05", brk = 0.0, breakAt = 0L)
        val noCmp = WifiLogic.compareWithShift(closeShift, sessions, workIds, "17:05", now, zone)
        assertNull(noCmp)
    }

    @Test
    fun recordFromSessionCalculatesExactNetMinutesAndWage() {
        val start = ms(2026, 12, 26, 9, 0)
        val end = ms(2026, 12, 26, 18, 0)
        val rec = WifiLogic.recordFromSession("2026-12-26", start, end, breakMins = 60, rate = 15, zoneId = zone)
        assertEquals("work", rec.type)
        assertEquals("09:00", rec.startTime)
        assertEquals("18:00", rec.endTime)
        assertEquals(480.0, rec.mins, 0.01)
        assertEquals(12000L, rec.cents)
    }

    @Test
    fun eventsAndNetworksJsonRoundTrip() {
        val events = listOf(
            WifiEvent(1000L, true, "Shop", "Shop", approx = false),
            WifiEvent(5000L, false, "Shop", "", approx = true)
        )
        assertEquals(events, WifiLogic.decodeEvents(WifiLogic.encodeEvents(events)))

        val nets = listOf(
            SavedWorkNetwork("Shop", "Shop", isName = true, addedAtMs = 42L),
            SavedWorkNetwork("gw=192.168.1.1/24#", "بصمة راوتر", isName = false, addedAtMs = 99L)
        )
        assertEquals(nets, WifiLogic.decodeNetworks(WifiLogic.encodeNetworks(nets)))
    }
}
