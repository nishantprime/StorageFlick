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
    @Test fun descriptorSecondsBecomeMilliseconds() {
        assertEquals(1_800_000_000_000L,fileTimeMillis(1_800_000_000L))
        for(value in listOf(0L,-1L,Long.MAX_VALUE)) assertNull(fileTimeMillis(value))
    }
    @Test fun accessAndStatusChangesStaySeparateFromBirthTime() {
        val rows=FileTimes(created=null,modified=1000L,accessed=2000L,changed=3000L).rows().toMap()
        assertEquals(setOf("Created","Modified","Last accessed","Metadata changed"),rows.keys)
        assertNull(rows["Created"])
        assertEquals(1000L,rows["Modified"])
        assertEquals(2000L,rows["Last accessed"])
        assertEquals(3000L,rows["Metadata changed"])
    }
    @Test fun missingAccessTimeDoesNotCopyModificationTime() {
        val rows=FileTimes(null,1500L).rows().toMap()
        assertNull(rows["Last accessed"])
        assertNull(rows["Metadata changed"])
    }
    @Test fun captureDateIsValidated() {
        assertNotNull(captureDate("2024:02:29 14:50:59"))
        assertNull(captureDate("2023:02:29 14:50:59"))
        assertNull(captureDate("0000:00:00 00:00:00"))
    }
}
