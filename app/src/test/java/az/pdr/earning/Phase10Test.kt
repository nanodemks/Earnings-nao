package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class Phase10Test {
    private val zone = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int, min: Int): Long =
        LocalDateTime.of(year, month, day, hour, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun armTimeoutRespectsThirtySeconds() {
        val base = 1_000_000L
        assertFalse(WidgetLogic.isArmed(0L, base))
        assertTrue(WidgetLogic.isArmed(base, base))
        assertTrue(WidgetLogic.isArmed(base, base + 15_000L))
        assertTrue(WidgetLogic.isArmed(base, base + 30_000L))
        assertFalse(WidgetLogic.isArmed(base, base + 30_001L))
        assertFalse(WidgetLogic.isArmed(base + 5_000L, base))
    }

    @Test
    fun actionLabelsCoverBothCheckInAndCheckOutConfirmation() {
        assertEquals("معطّل", WidgetLogic.resolveActionLabel(open = false, armed = false, enabled = false))
        assertEquals("معطّل", WidgetLogic.resolveActionLabel(open = true, armed = true, enabled = false))
        assertEquals("دخول", WidgetLogic.resolveActionLabel(open = false, armed = false, enabled = true))
        assertEquals("تأكيد الدخول", WidgetLogic.resolveActionLabel(open = false, armed = true, enabled = true))
        assertEquals("خروج", WidgetLogic.resolveActionLabel(open = true, armed = false, enabled = true))
        assertEquals("تأكيد الخروج", WidgetLogic.resolveActionLabel(open = true, armed = true, enabled = true))
    }

    @Test
    fun checkoutRecordSameDayWithBreak() {
        val shift = Shift(date = "2026-12-26", start = "09:00", brk = 30.0, breakAt = 0L)
        val endMs = ms(2026, 12, 26, 17, 30) // 8h30m elapsed - 30m break = 8h net
        val rec = WidgetLogic.computeCheckoutRecord(shift, endMs, rate = 15, zoneId = zone)

        assertEquals("work", rec.type)
        assertEquals("2026-12-26", rec.date)
        assertEquals("09:00", rec.startTime)
        assertEquals("17:30", rec.endTime)
        assertEquals(30.0, rec.brk, 0.01)
        assertEquals(480.0, rec.mins, 0.01)
        assertEquals(15, rec.rate)
        assertEquals(12000L, rec.cents) // 8 * 15 = 120.00 DH
    }

    @Test
    fun checkoutRecordCrossesMidnightAndClampsExcessBreak() {
        val shift = Shift(date = "2026-12-25", start = "22:00", brk = 200.0, breakAt = 0L)
        val endMs = ms(2026, 12, 26, 1, 0) // 3h = 180m; break 200m exceeds duration -> clamped to 180m
        val rec = WidgetLogic.computeCheckoutRecord(shift, endMs, rate = 10, zoneId = zone)

        assertEquals("2026-12-25", rec.date)
        assertEquals("22:00", rec.startTime)
        assertEquals("01:00", rec.endTime)
        assertEquals(180.0, rec.brk, 0.01)
        assertEquals(0.0, rec.mins, 0.01)
        assertEquals(0L, rec.cents)
    }

    @Test
    fun dueTextMasksAmountWhenHidden() {
        assertEquals("••••", WidgetLogic.formatDueText(150000L, "DH", hideAmount = true))
        assertEquals("1,500 DH", WidgetLogic.formatDueText(150000L, "DH", hideAmount = false))
        assertEquals("0 DH", WidgetLogic.formatDueText(0L, "", hideAmount = false))
    }

    @Test
    fun overdueCheckAndNetDurationMatchThreshold() {
        val shift = Shift(date = "2026-12-26", start = "08:00", brk = 15.0, breakAt = 0L)
        val at15h = ms(2026, 12, 26, 23, 0)
        val at16h = ms(2026, 12, 27, 0, 0)

        assertFalse(WidgetLogic.isOverdue(shift, at15h, alertHours = 16))
        assertTrue(WidgetLogic.isOverdue(shift, at16h, alertHours = 16))
        assertEquals("14:45", WidgetLogic.formatNetDuration(shift, at15h))
    }

    @Test
    fun chronometerBaseUsesNetElapsedMinutes() {
        val shift = Shift(date = "2026-12-26", start = "10:00", brk = 30.0, breakAt = 0L)
        val nowMs = ms(2026, 12, 26, 12, 0) // 120m elapsed - 30m break = 90m net
        val elapsedRealtime = 10_000_000L
        assertEquals(elapsedRealtime - 90L * 60_000L, WidgetLogic.chronometerBase(shift, nowMs, elapsedRealtime))
    }

    @Test
    fun shortcutsHideNewItemWhenFeatureItemsIsDisabled() {
        val enabled = ShortcutKind.visibleShortcuts(featureItemsEnabled = true)
        assertEquals(listOf(ShortcutKind.CLOCK_IN, ShortcutKind.CLOCK_OUT, ShortcutKind.NEW_ITEM), enabled)

        val disabled = ShortcutKind.visibleShortcuts(featureItemsEnabled = false)
        assertEquals(listOf(ShortcutKind.CLOCK_IN, ShortcutKind.CLOCK_OUT), disabled)
    }

    @Test
    fun styleEnumsFallbackGracefully() {
        assertEquals(WidgetBgStyle.AUTO, WidgetBgStyle.fromCode(99))
        assertEquals(WidgetFgStyle.AUTO, WidgetFgStyle.fromCode(-1))
        assertEquals(WidgetIconStyle.OUTLINE, WidgetIconStyle.fromCode(42))
    }
}
