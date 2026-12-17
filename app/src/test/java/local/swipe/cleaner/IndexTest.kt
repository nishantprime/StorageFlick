package local.swipe.cleaner
import org.junit.Assert.*
import org.junit.Test
class IndexTest {
    val mark=Stamp("gallery",100)
    @Test fun initialAndResume() {
        assertEquals(ScanPlan(-1,0,false),scanPlan(mark,null,null,0,false))
        assertEquals(ScanPlan(-1,789,false),scanPlan(mark,null,mark,789,false))
    }
    @Test fun versionAndGenerationChangesInvalidateCheckpoints() {
        assertEquals(ScanPlan(-1,0,false),scanPlan(mark,Stamp("old",20),Stamp("old",20),700,false))
        assertEquals(ScanPlan(98,0,false),scanPlan(mark,Stamp("gallery",98),Stamp("gallery",99),500,false))
        assertEquals(ScanPlan(-1,0,false),scanPlan(mark,Stamp("gallery",125),null,0,false))
    }
    @Test fun unchangedSkipsAndRebuildStartsFresh() {
        assertTrue(scanPlan(mark,mark,null,0,false).current)
        assertEquals(ScanPlan(-1,0,false),scanPlan(mark,mark,mark,500,true))
    }
}
