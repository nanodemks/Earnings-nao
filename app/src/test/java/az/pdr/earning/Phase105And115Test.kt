package az.pdr.earning

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class Phase105And115Test {
    private val zone = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int, min: Int): Long =
        LocalDateTime.of(year, month, day, hour, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun widgetConfigExportsAndParsesFromLegacyBackupJson() {
        val snap = Snapshot(
            header = JSONObject().put("app", "earnings").put("version", 5).toString(),
            currency = "DH",
            carry = 0L,
            records = emptyList(),
            payments = emptyList(),
            pays = emptyList(),
            jobs = emptyList(),
            oddRates = 0,
            settings = null
        )
        val cfg = WidgetConfig(
            workEnabled = false,
            totalEnabled = true,
            showLabels = false,
            bgStyle = WidgetBgStyle.GLASS,
            fgStyle = WidgetFgStyle.WHITE,
            iconStyle = WidgetIconStyle.ROUNDED,
            liveNotificationEnabled = false,
            overdueAlertEnabled = true
        )
        val exported = Backup.export(snap, cfg)
        val parsed = WidgetConfig.parseFromBackupJson(exported)
        assertNotNull(parsed)
        assertEquals(cfg, parsed)
    }

    @Test
    fun widgetConfigParseReturnsNullWhenPrefsMissing() {
        assertNull(WidgetConfig.parseFromBackupJson("""{"app":"earnings","version":5}"""))
        assertNull(WidgetConfig.parseFromBackupJson("""{"prefs":{}}"""))
    }

    @Test
    fun dayReconciliationDetectsStartEndAndBreakDifferences() {
        val workIds = setOf("Shop-WiFi")
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 12, 0), false, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 12, 45), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 17, 30), false, "Shop-WiFi", "Shop-WiFi")
        )
        val now = ms(2026, 12, 26, 19, 0)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)
        val manual = RecordRow(
            n = 1L,
            batch = 0L,
            oldId = 100L,
            type = "work",
            date = "2026-12-26",
            startTime = "09:20",
            endTime = "17:00",
            brk = 15.0,
            mins = 445.0,
            rate = 10,
            cents = 7417L,
            remote = false,
            note = "",
            deletedAt = 0L
        )
        val recon = WifiLogic.findDayReconciliation(
            day = "2026-12-26",
            daySessions = sessions,
            records = listOf(manual),
            doneKeys = emptySet(),
            skippedKeys = emptySet(),
            zoneId = zone
        )
        assertNotNull(recon)
        assertTrue(recon!!.startDiffers)
        assertTrue(recon.endDiffers)
        assertTrue(recon.breakDiffers)
        assertEquals(45, recon.wifiBreakMins)

        val resWifi = recon.resolve(useWifiStart = true, useWifiEnd = true, useWifiBreak = true)
        assertTrue(resWifi.valid)
        assertEquals(ms(2026, 12, 26, 9, 0), resWifi.startMs)
        assertEquals(ms(2026, 12, 26, 17, 30), resWifi.endMs)
        assertEquals(45, resWifi.breakMins)
        assertEquals(465, resWifi.netMins)
    }

    @Test
    fun dayReconciliationReturnsNullWhenCloseOrMultipleRecords() {
        val workIds = setOf("Shop-WiFi")
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 17, 0), false, "Shop-WiFi", "Shop-WiFi")
        )
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, ms(2026, 12, 26, 18, 0))
        val close = RecordRow(
            n = 1L, batch = 0L, oldId = 1L, type = "work",
            date = "2026-12-26", startTime = "09:05", endTime = "16:55",
            brk = 0.0, mins = 470.0, rate = 10, cents = 7833L,
            remote = false, note = "", deletedAt = 0L
        )
        assertNull(
            WifiLogic.findDayReconciliation("2026-12-26", sessions, listOf(close), emptySet(), emptySet(), zone)
        )

        val far1 = close.copy(n = 1L, startTime = "08:00", endTime = "12:00")
        val far2 = close.copy(n = 2L, startTime = "13:00", endTime = "18:00")
        assertNull(
            WifiLogic.findDayReconciliation("2026-12-26", sessions, listOf(far1, far2), emptySet(), emptySet(), zone)
        )
    }

    @Test
    fun dayReconciliationMarksInvalidWhenBreakExceedsDuration() {
        val recon = WifiReconciliation(
            day = "2026-12-26",
            record = RecordRow(
                n = 1L, batch = 0L, oldId = 1L, type = "work",
                date = "2026-12-26", startTime = "10:00", endTime = "11:00",
                brk = 0.0, mins = 60.0, rate = 10, cents = 1000L,
                remote = false, note = "", deletedAt = 0L
            ),
            manualStartMs = ms(2026, 12, 26, 10, 0),
            manualEndMs = ms(2026, 12, 26, 11, 0),
            manualBreakMins = 0,
            wifiStartMs = ms(2026, 12, 26, 10, 0),
            wifiEndMs = ms(2026, 12, 26, 11, 0),
            wifiBreakMins = 90,
            startDiffers = false,
            endDiffers = false,
            breakDiffers = true,
            keys = listOf("1")
        )
        val res = recon.resolve(useWifiStart = false, useWifiEnd = false, useWifiBreak = true)
        assertFalse(res.valid)
    }

    @Test
    fun openShiftDetectsLateArrivalAndRespectsAskedInKey() {
        val workIds = setOf("Shop-WiFi")
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi")
        )
        val now = ms(2026, 12, 26, 9, 40)
        val sessions = WifiLogic.pairAndMergeSessions(events, workIds, now)
        val shift = Shift(date = "2026-12-26", start = "09:25")

        val prompt = WifiLogic.checkOpenShift(shift, sessions, workIds, emptySet(), emptySet(), now, zone)
        assertTrue(prompt is WifiOpenCheckPrompt.LateArrival)
        prompt as WifiOpenCheckPrompt.LateArrival
        assertEquals("09:00", prompt.wifiHm)
        assertEquals(25, prompt.diffMins)

        val suppressed = WifiLogic.checkOpenShift(shift, sessions, workIds, setOf(prompt.askKey), emptySet(), now, zone)
        assertNull(suppressed)
    }

    @Test
    fun openShiftDetectsForgotCheckoutAfter30MinsAndRespectsAskedOutKey() {
        val workIds = setOf("Shop-WiFi")
        val exitMs = ms(2026, 12, 26, 17, 0)
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(exitMs, false, "Shop-WiFi", "Shop-WiFi")
        )
        val shift = Shift(date = "2026-12-26", start = "09:00", brk = 10.0)

        // Only 20 min since exit -> should NOT prompt yet
        val tooSoon = WifiLogic.pairAndMergeSessions(events, workIds, ms(2026, 12, 26, 17, 20))
        assertNull(WifiLogic.checkOpenShift(shift, tooSoon, workIds, emptySet(), emptySet(), ms(2026, 12, 26, 17, 20), zone))

        // 45 min since exit -> SHOULD prompt
        val nowLate = ms(2026, 12, 26, 17, 45)
        val ready = WifiLogic.pairAndMergeSessions(events, workIds, nowLate)
        val prompt = WifiLogic.checkOpenShift(shift, ready, workIds, emptySet(), emptySet(), nowLate, zone)
        assertTrue(prompt is WifiOpenCheckPrompt.ForgotCheckout)
        prompt as WifiOpenCheckPrompt.ForgotCheckout
        assertEquals("17:00", prompt.wifiHm)
        assertEquals(10, prompt.breakMinsAtExit)

        // Once asked -> suppressed
        assertNull(WifiLogic.checkOpenShift(shift, ready, workIds, emptySet(), setOf(prompt.askKey), nowLate, zone))
    }

    @Test
    fun unknownSuggestionsFiltersUnnamedSessionsOnly() {
        val now = ms(2026, 12, 26, 19, 0)
        val events = listOf(
            WifiEvent(ms(2026, 12, 26, 9, 0), true, NO_NAME, "شبكة غير محدّدة"),
            WifiEvent(ms(2026, 12, 26, 12, 0), false, NO_NAME, "شبكة غير محدّدة"),
            WifiEvent(ms(2026, 12, 26, 13, 0), true, "Shop-WiFi", "Shop-WiFi"),
            WifiEvent(ms(2026, 12, 26, 17, 0), false, "Shop-WiFi", "Shop-WiFi")
        )
        val sessions = WifiLogic.pairAndMergeSessions(events, setOf("Shop-WiFi"), now)
        val unknown = WifiLogic.buildUnknownSuggestions(sessions, emptySet(), emptySet(), now, zoneId = zone)
        assertEquals(1, unknown.size)
        assertEquals(1, unknown[0].sessions.size)
        assertEquals(NO_NAME, unknown[0].sessions[0].networkId)
    }

    @Test
    fun formatDiagTimeHandlesZeroSameDayAndOtherDay() {
        val now = ms(2026, 12, 26, 18, 0)
        assertEquals("لا شيء", WifiLogic.formatDiagTime(0L, now, zone))
        assertEquals("09:15", WifiLogic.formatDiagTime(ms(2026, 12, 26, 9, 15), now, zone))
        assertEquals("25/12 22:30", WifiLogic.formatDiagTime(ms(2026, 12, 25, 22, 30), now, zone))
    }
}
