package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Test

class ShiftTest {
    @Test
    fun minutes() {
        assertEquals(273, workedMins("14:07", "18:40", 0))
        assertEquals(105, workedMins("23:30", "01:30", 15))
        assertEquals("02:14", clock(134))
    }
}
