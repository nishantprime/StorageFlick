package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class FiltersTest {
    private val a = Media(1,"P",100_000_000,"Camera","DCIM/Camera/","image/jpeg",
        false,200,100,0,1,300,"v1",1,1)
    private val b = a.copy(row=2,mime="video/mp4",video=true,added=200)
    private val c = b.copy(row=3,path="Archive/Camera/",bytes=5_000_000_000L,added=200)
    private val d = a.copy(row=4,path="Downloads/",mime="IMAGE/GIF",bytes=99999999,added=100)
    private val items=listOf(a,b,c,d)

    @Test fun allOrdersAreStableForTiesAndLongSizes() {
        val expected=mapOf(
            Order.NEWEST to listOf(1L,3L,2L,4L),
            Order.OLDEST to listOf(4L,2L,3L,1L),
            Order.LARGEST to listOf(3L,2L,1L,4L),
            Order.SMALLEST to listOf(4L,1L,2L,3L)
        )
        for ((order,rows) in expected) {
            val deck=Deck(items.reversed(),filters=Filters(order))
            assertEquals(rows,deck.remaining.map{it.row})
            val top=deck.remaining.first()
            assertEquals(rows,deck.decide(top.id,Choice.BIN).undo().remaining.map{it.row})
        }
    }

    @Test fun foldersUseExactPathsAndComposeWithKindAndSize() {
        val filter=Filters(Order.LARGEST,MediaKind.VIDEOS,setOf(a.path),100)
        assertEquals(listOf(b),items.filter(filter::accepts))
        val both=filter.copy(paths=setOf(a.path,c.path))
        assertEquals(listOf(c,b),Deck(items,filters=both).remaining)
        assertEquals(listOf(c),items.filter(both.copy(minimumMb=101)::accepts))
        assertTrue(items.none(both.copy(minimumMb=6000)::accepts))
    }

    @Test fun gifDoesNotAppearAsStillPhoto() {
        assertEquals(listOf(a),items.filter(Filters(kind=MediaKind.PHOTOS)::accepts))
        assertEquals(listOf(d),items.filter(Filters(kind=MediaKind.GIFS)::accepts))
    }

    @Test fun restoringWhileFilteredDoesNotLeakOtherFoldersOrLoseBinChoices() {
        val deck=Deck(items,mapOf(a.id to Choice.BIN,c.id to Choice.BIN),
            selected=setOf(a.id),filters=Filters(paths=setOf(a.path)))
        assertEquals(listOf(b),deck.remaining)
        assertEquals(listOf(a,c),deck.bin)
        val restored=deck.restoreUnchecked()
        assertEquals(listOf(b),restored.remaining)
        assertEquals(listOf(a),restored.checked)
        // Same date added, so the larger row ID comes first for newest-first.
        assertEquals(listOf(c,b,d),restored.copy(filters=Filters()).remaining)
    }

    @Test fun sqlCursorAndComparatorHaveMatchingDirection() {
        for(order in Order.entries) {
            val q=Filters(order).pageAfter(c)
            val op=if(order.descending) "<" else ">"
            val value=order.value(c).toString()
            assertEquals(listOf(value,value,"3"),q.args)
            assertTrue(q.where.contains("${order.column} $op ? OR (${order.column} = ? AND _id $op ?)"))
            assertEquals(order.sql,q.sort)
        }
    }

    @Test fun folderNamesAreBoundAndVariableCountStaysBounded() {
        val path="DCIM/Sam's 100%_photos/"
        val filter=Filters(paths=setOf(path))
        val q=filter.pageAfter(null)
        assertFalse(q.where.contains(path))
        assertEquals(listOf(path),q.args)
        val many=filter.copy(paths=(1..1200).map { "DCIM/$it/" }.toSet())
        assertTrue(many.pageAfter(c).args.size<=3)
        assertFalse(many.accepts(a))
        assertTrue(many.accepts(a.copy(path="DCIM/2/")))
    }

    @Test fun storageTotalsCombineOnlyIdenticalPathsWithLongPrecision() {
        val totals=FolderTotals()
        items.forEach { totals.add(it.path,it.bytes) }
        assertEquals(listOf(Folder(c.path,1,5000000000L),Folder(a.path,2,200000000),Folder(d.path,1,99999999)),
            totals.sorted())
    }
}
