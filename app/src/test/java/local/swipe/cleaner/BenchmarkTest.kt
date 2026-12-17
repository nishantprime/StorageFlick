package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class BenchmarkTest {
    @Test fun summariesUseNearestRankAndHandleNoSamples() {
        assertNull(percentile(emptyList(),.95))
        assertEquals(42L,percentile(listOf(42L),.95))
        assertEquals(15L,percentile(listOf(30L,15L,10L),.5))
        assertEquals(95L,percentile((100L downTo 1L).toList(),.95))
    }

    @Test fun trialAndDeckExcludeTheSameReviewedMedia() {
        val item=Media(1,"image",100,"camera","DCIM/","image/jpeg",false,320,320,0,0,10,"v",12,13)
        val key=mediaKey(1,false,12,13,100,"v")
        assertEquals(item.id,key)
        assertNotEquals(item.copy(modified=14).id,key)
        assertNotEquals(item.copy(version="new").id,key)
        for(choice in Choice.entries) {
            val deck=Deck(listOf(item)).decide(item.id,choice)
            assertTrue(key in deck.decisions)
            assertTrue(deck.remaining.isEmpty())
        }
    }
}
