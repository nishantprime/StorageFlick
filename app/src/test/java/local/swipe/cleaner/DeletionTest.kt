package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class DeletionTest {
    private val photo = Media(1L, "test", 128L, "Camera", "DCIM/", "image/jpeg", false,
        1, 1, 0, 0, 0, "version", 1, 2)
    private val video = photo.copy(row=2, video=true, mime="video/mp4")
    private val items = listOf(photo, video)
    private val saved = items.associate { it.id to Choice.BIN }
    private val deck = Deck(items, saved, selected=saved.keys)

    @Test fun acceptsOnlyTheReviewedSetRegardlessOfQueryOrder() {
        assertTrue(canSubmit(items, deck, saved, items.reversed()))
        assertFalse(canSubmit(items, deck.toggle(photo.id), saved, items))
        assertFalse(canSubmit(items, deck, saved - photo.id, items))
        assertFalse(canSubmit(items, deck, saved + (video.id to Choice.KEEP), items))
    }

    @Test fun rejectsMissingRenamedOrReplacedRows() {
        assertFalse(canSubmit(items, deck, saved, listOf(video)))
        for (changed in listOf(photo.copy(name="changed"), photo.copy(generation=3),
            photo.copy(version="new"), photo.copy(bytes=9999))) {
            assertFalse(canSubmit(items, deck, saved, listOf(changed, video)))
        }
    }

    @Test fun rejectsExternalOrAmbiguousSelections() {
        assertNotNull(deletionBlock(emptyList()))
        for (other in listOf(video.copy(sourceUri="content://example/2"), video.copy(externalKey="x"),
            video.copy(row=-1), video.copy(row=photo.row), photo)) {
            assertNotNull(deletionBlock(listOf(photo, other)))
        }
    }

    @Test fun requestLimitIsInclusive() {
        val batch = (1L..2000L).map { photo.copy(row=it) }
        assertNull(deletionBlock(batch))
        assertNotNull(deletionBlock(batch + photo.copy(row=2001)))
    }

    @Test fun noCleanupForCancellationOrSurvivingRows() {
        assertTrue(verifiedGone(items, false, emptySet()).isEmpty())
        assertTrue(verifiedGone(items, true, setOf(1L,2L)).isEmpty())
        assertEquals(setOf(video.id), verifiedGone(items, true, setOf(1L)))
        assertEquals(saved.keys, verifiedGone(items, true, emptySet()))
    }

    @Test fun mixedBinShortcutsOnlyNarrowCurrentSelection() {
        val external = video.copy(row=-1,externalKey="x:1",sourceUri="file:///sample")
        val mixed=Deck(items+external,saved+(external.id to Choice.BIN),selected=setOf(photo.id,external.id))
        assertEquals(listOf(photo),mixed.narrowSelection(true).checked)
        assertEquals(listOf(external),mixed.narrowSelection(false).checked)
        assertEquals(mixed.bin,mixed.narrowSelection(false).bin)
        assertEquals(mixed.decisions,mixed.narrowSelection(true).decisions)
    }

    @Test fun restoreOnlyTouchesOneBinItem() {
        val result = deck.restore(photo.id)
        assertEquals(listOf(video), result.checked)
        assertEquals(listOf(photo), result.remaining)
        assertEquals(saved - photo.id, result.decisions)
        assertSame(result, result.restore(photo.id))
    }
}
