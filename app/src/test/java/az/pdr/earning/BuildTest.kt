package az.pdr.earning

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildTest {
    @Test
    fun packageAndVersion() {
        assertEquals("az.pdr.earning", BuildConfig.APPLICATION_ID)
        assertEquals("0.${BuildConfig.VERSION_CODE}", BuildConfig.VERSION_NAME)
    }
}
