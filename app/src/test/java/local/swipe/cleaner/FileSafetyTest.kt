package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class FileSafetyTest {
    private fun image(row:Long)=Media(row,"photo$row.jpg",16_676_789,"Images","Pictures/Images/",
        "image/jpeg",false,1280,800,0,0,1,"v",1,1)
    private val items=(1L..228L).map(::image)
    @Test fun identicalLengthsNeverSelectAnotherFile() {
        val saved=items.associate { it.id to when(it.row) {
            1L,2L -> Choice.BIN
            3L -> Choice.LATER
            else -> Choice.KEEP
        } }
        val deck=Deck(items,saved).selectAll()
        assertEquals(items.take(2),deck.checked)
        assertTrue(canSubmit(deck.checked,deck,saved,deck.checked))
        assertFalse(canSubmit(items,deck,saved,items))
        assertEquals(226,selectionIssues(items,saved,emptySet()).size)
        assertEquals(setOf(items.first().id),verifiedGone(deck.checked,true,setOf(2L)))
        assertTrue(repeatedSize(items)!!.contains("228"))
        assertNull(repeatedSize(deck.checked))
    }
    @Test fun protectedPathAcrossSourcesAndCaseIsBlocked() {
        val a=image(1)
        val b=image(2)
        val saved=mapOf(a.id to Choice.BIN,b.id to Choice.BIN)
        val protectedPaths=setOf(pathGuard(a.relative.uppercase()))
        assertEquals(setOf(a.id),selectionIssues(listOf(a,b),saved,protectedPaths).keys)
        assertTrue(selectionIssues(listOf(b),saved,protectedPaths).isEmpty())
        assertEquals(setOf(a.id),selectionIssues(listOf(a),emptyMap(),emptySet()).keys)
    }
    @Test fun equalRoundedLabelsAreNotSizeChecks() {
        assertFalse(validLength(16_676_789,16_676_788))
        assertFalse(validLength(16_676_789,-1))
        assertFalse(validLength(0,0))
        assertTrue(validLength(5_000_000_000,5_000_000_000))
    }
    @Test fun replacementWithSameSizeCannotPassFinalStamp()=runBlocking {
        val a=image(1).copy(row=-1,externalKey="x:sample",sourceUri="file:///Pictures/Images/photo1.jpg")
        val old=FileStamp(1,111,3)
        val plan=DirectPlan(listOf(a),mapOf(a.id to old))
        val results=mutableListOf<FileResult>()
        runDirect(plan,{old.copy(inode=222)},{error("Unexpected deletion")},{results+=it})
        assertEquals(Outcome.SKIPPED,results.single().outcome)
    }
}
