package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class FileTimesTest {
    @Test fun exactAndReadableBytes() {
        val display=detailBytes(16_676_789L)
        assertTrue(display.contains("MB"))
        assertTrue(display.contains("%,d bytes".format(16_676_789L)))
        assertTrue(detailBytes(5_000_000_000L).contains("GB"))
        assertTrue(detailBytes(1280).contains("KB"))
    }
    @Test fun noFakeCreationTimestamp() {
        assertNull(distinctBirthTime(0,6000,7000))
        assertNull(distinctBirthTime(6000,6000,7000))
        assertNull(distinctBirthTime(7531,6000,7000))
        assertEquals(3000L,distinctBirthTime(3000,6000,7000))
    }
    @Test fun captureDateIsValidated() {
        assertNotNull(captureDate("2024:02:29 14:50:59"))
        assertNull(captureDate("2023:02:29 14:50:59"))
        assertNull(captureDate("0000:00:00 00:00:00"))
    }
}
