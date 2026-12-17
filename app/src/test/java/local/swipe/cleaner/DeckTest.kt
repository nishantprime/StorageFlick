package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class DeckTest {
    private val samples = listOf(48,37,62,84,23,56,29,41,79,57,36,64).mapIndexed { index,size ->
        Media(index+1L,"image$index",size*100000L,"Camera","DCIM/Camera/","image/jpeg",false,
            1280,960,0,0,200L-index,"version1",1,2)
    }
    private fun id(n: Int) = samples[n-1].id
    private fun deck() = Deck(samples)
    @Test fun goalOnlyCountsAvailableBinFilesAndDoesNotSelectThem() {
        assertNull(deck().goalProgress)
        val filters=Filters().withGoal(5)
        assertEquals(Order.LARGEST,filters.order)
        val start=Deck(samples,mapOf("missing" to Choice.BIN),filters=filters)
        assertEquals(0L,start.goalProgress!!.queued)
        val biggest=start.remaining.first()
        val queued=start.decide(biggest.id,Choice.BIN)
        assertTrue(queued.goalProgress!!.reached)
        assertEquals(1f,queued.goalProgress.fraction,0f)
        assertTrue(queued.checked.isEmpty())
        assertEquals(0L,queued.undo().goalProgress!!.queued)
        assertEquals(0L,queued.restore(biggest.id).goalProgress!!.queued)
        assertNull(queued.copy(filters=filters.withGoal(0)).goalProgress)
    }
    @Test fun externalTailUsesTheGallerySnapshotForNextPage() {
        val file=samples.first().copy(row=-2,version="external",externalKey="x:unlisted")
        val cursor=PageAnchor(file,0,true,"gallery-v5")
        assertEquals("gallery-v5",cursor.galleryVersion)
        assertNotEquals(cursor.item.version,cursor.galleryVersion)
        assertEquals(samples.first().version,PageAnchor(samples.first(),1).galleryVersion)
    }
    @Test fun pageAfterExcludedRowsOverlapsOnlyTheLastRawItem() {
        val anchor=PageAnchor(samples[9],10)
        assertEquals(samples.drop(10),continuePage(samples.drop(9),anchor,true))
        assertTrue(continuePage(listOf(samples[9]),anchor,true).isEmpty())
        assertTrue(runCatching { continuePage(samples,anchor,true) }.isFailure)
        assertEquals(samples,continuePage(samples,null,false))
    }
    @Test fun previewGuardBlocksBlindChoices() {
        for (choice in Choice.entries) {
            assertFalse(PreviewStatus.LOADING.allows(choice))
            assertTrue(PreviewStatus.READY.allows(choice))
            assertEquals(choice==Choice.LATER,PreviewStatus.UNAVAILABLE.allows(choice))
        }
    }

    @Test fun videoWithoutStillCanBeQueuedKeptOrDeferred() {
        for(choice in Choice.entries) {
            assertFalse(PreviewStatus.LOADING.allows(choice,video=true))
            assertTrue(PreviewStatus.UNAVAILABLE.allows(choice,video=true))
            assertTrue(PreviewStatus.READY.allows(choice,video=true))
        }
    }

    @Test fun videoWithoutStillMustStillMatchBeforeSaving() = runBlocking {
        val clip=samples.first().copy(video=true,mime="video/mp4")
        val old=Deck(listOf(clip))
        val changed=old.commitCard(clip,{it.copy(modified=99)},{it.decide(clip.id,Choice.BIN)}) { _,_ -> fail() }
        assertNull(changed)
        val queued=old.commitCard(clip,{it},{it.decide(clip.id,Choice.BIN)}) { _,_ -> }
        assertEquals(listOf(clip),queued?.bin)
        assertEquals(old,queued?.undo())
    }

    @Test fun staleInaccessibleAndReplacedCardsCannotBeSaved() = runBlocking {
        val card=samples.first()
        val original=deck()
        for (resolved in listOf(null,card.copy(modified=7),card.copy(name="changed"))) {
            val next=original.commitCard(card,{resolved},{it.decide(card.id,Choice.BIN)}) { _,_ ->
                fail("Saved invalid item")
            }
            assertNull(next)
        }
        val moved=original.decide(card.id,Choice.LATER)
        assertNull(moved.commitCard(card,{error("Stale event queried media")},{it}) { _,_ -> fail() })
    }

    @Test fun failedSaveLeavesCurrentCardAndUndoHistoryIntact() = runBlocking {
        val original=deck().decide(id(1),Choice.BIN)
        val card=samples[1]
        val result=runCatching {
            original.commitCard(card,{it},{it.decide(card.id,Choice.KEEP)}) { _,_ ->
                throw java.io.IOException("Simulated full disk")
            }
        }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertEquals(card,original.remaining.first())
        assertEquals(listOf(id(1)),original.history)
        assertEquals(deck(),original.undo())
    }

    @Test fun rapidInputsAdvanceOnlyOneCardPerIdentity() = runBlocking {
        var current=deck()
        val writes=mutableListOf<String>()
        for ((index,card) in samples.withIndex()) {
            val choice=Choice.entries[index%3]
            val prior=current.remaining.take(3)
            repeat(4) {
                current=current.commitCard(card,{it},{it.decide(card.id,choice)}) { _,_ ->
                    writes.add(card.id)
                } ?: current
            }
            assertEquals(prior.drop(1),current.remaining.take(2))
        }
        assertEquals(12,writes.size)
        assertEquals(12,writes.distinct().size)
        assertEquals(4,current.later)
        assertTrue(current.remaining.isEmpty())
    }

    @Test fun gesturesRespectThresholdAndDominantAxis() {
        assertNull(direction(40f,-40f,50f))
        assertNull(direction(-70f,100f,50f))
        assertEquals(Choice.BIN,direction(-50f,-2f,50f))
        assertEquals(Choice.LATER,direction(80f,10f,50f))
        assertEquals(Choice.KEEP,direction(80f,-90f,50f))
    }

    @Test fun undoEachDirectionRestoresExactOrderAndTotal() {
        val initial = deck()
        val one = initial.decide(id(1),Choice.BIN)
        val two = one.decide(id(2),Choice.KEEP)
        val three = two.decide(id(3),Choice.LATER)
        assertEquals(4_800_000L,three.bin.sumOf {it.bytes})
        assertEquals(two,three.undo())
        assertEquals(one,three.undo().undo())
        assertEquals(initial,three.undo().undo().undo())
        assertEquals(initial,initial.undo())
    }

    @Test fun repeatedAndStaleEventsAreIgnored() {
        val one = deck().decide(id(1),Choice.BIN)
        assertSame(one,one.decide(id(1),Choice.KEEP))
        assertSame(one,one.decide(id(3),Choice.BIN))
        assertSame(one,one.toggle(id(2)))
        assertTrue(one.checked.isEmpty())
    }

    private fun restart(deck: Deck, now: Long):Deck {
        val active=activeSnoozes(deck.snoozes,deck.durable,now)
        return Deck(samples,deck.durable+active.mapValues { Choice.LATER },snoozes=active)
    }

    @Test fun restartRetainsAllDecisionsUntilEachDeadline() {
        val deck = deck().decide(id(1),Choice.BIN).decide(id(2),Choice.LATER,100).decide(id(3),Choice.KEEP).selectAll()
        val next = restart(deck,100+LATER_WINDOW_MS-1)
        assertEquals(4,next.remaining.first().row.toInt())
        assertEquals(listOf(1),next.bin.map { it.row.toInt() })
        assertEquals(1,next.kept)
        assertTrue(next.history.isEmpty())
        assertTrue(next.checked.isEmpty())
        assertEquals(3,next.resetKept().remaining.first().row.toInt())
        val expired=restart(next,100+LATER_WINDOW_MS)
        assertEquals(id(2),expired.remaining.first().id)
        assertEquals(deck.durable,expired.decisions)
    }

    @Test fun eachRightSwipeGetsItsOwn48Hours() {
        val deck=deck().decide(id(1),Choice.LATER,0).decide(id(2),Choice.LATER,3600000)
        assertEquals(172800000L,deck.nextReturn)
        val halfway=restart(deck,172800000)
        assertEquals(1,halfway.later)
        assertEquals(id(1),halfway.remaining.first().id)
        assertEquals(176400000L,halfway.nextReturn)
        assertEquals(0,restart(halfway,176400000).later)
    }

    @Test fun binAndFiltersDoNotResetTimers() {
        val deck=deck().decide(id(1),Choice.LATER,200).decide(id(2),Choice.BIN)
        val back=deck.selectAll().selectAll().restoreUnchecked().copy(filters=Filters(Order.LARGEST))
        assertEquals(deck.snoozes,back.snoozes)
        assertFalse(back.remaining.any { it.id==id(1) })
        assertEquals(id(2),restart(back,300).remaining.first().id)
    }

    @Test fun undoAndEarlyReturnClearOnlyTheIntendedSnoozes() {
        val deck=deck().decide(id(1),Choice.KEEP).decide(id(2),Choice.LATER,10).decide(id(3),Choice.LATER,20)
        assertEquals(setOf(id(2)),deck.undo().snoozes.keys)
        assertTrue(deck.revisit().snoozes.isEmpty())
        assertEquals(1,restart(deck.revisit(),30).kept)
        val replaced=samples[1].copy(modified=301)
        assertEquals(replaced,deck.copy(catalog=listOf(replaced)).remaining.single())
    }

    @Test fun failedLaterWriteDoesNotAdvance() = runBlocking {
        val before=deck()
        val result=runCatching {
            before.commitCard(samples.first(),{it},{it.decide(id(1),Choice.LATER,0)}) { _,_ ->
                throw java.io.IOException("Simulated full disk")
            }
        }
        assertTrue(result.isFailure)
        assertEquals(deck(),before)
    }

    @Test fun permanentChoicesTakePriorityOverStaleDeadlines() {
        val permanent=mapOf(id(1) to Choice.BIN,id(2) to Choice.KEEP)
        assertEquals(emptyMap<String,Long>(),activeSnoozes(mapOf(id(1) to 100L,id(2) to 200L),permanent,50L))
    }

    @Test fun onlyCheckedItemsEnterPreview() {
        val deck = (1..3).fold(deck()) { state,id -> state.decide(id(id),Choice.BIN) }
        val partial = deck.selectAll().toggle(id(2))
        assertEquals(listOf(1,3),partial.checked.map { it.row.toInt() })
        assertEquals(11_000_000L,partial.checked.sumOf { it.bytes })
        val restored=partial.restoreUnchecked()
        assertEquals(2,restored.remaining.first().row.toInt())
        assertEquals(partial.checked,restored.bin)
        assertTrue(restored.history.isEmpty())
        assertTrue(restored.selectAll().checked.isEmpty())
    }

    @Test fun completeDeckAndRevisit() {
        val all=samples.fold(deck()) { state,item -> state.decide(item.id,Choice.LATER) }
        assertTrue(all.remaining.isEmpty())
        assertEquals(deck(),all.revisit())
    }

    @Test fun partialAccessKeepsInaccessibleDecisionsOffTheChecklist() {
        val full=deck().decide(id(1),Choice.BIN).decide(id(2),Choice.BIN)
        val partial=Deck(samples.drop(1),full.durable).selectAll()
        assertEquals(1,partial.unavailable)
        assertEquals(setOf(id(2)),partial.selected)
        assertTrue(partial.toggle(id(2)).restoreUnchecked().decisions.containsKey(id(1)))
        assertEquals(full.bin,Deck(samples,partial.durable).bin)
    }

    @Test fun replacedAndEditedItemsRequireFreshReview() {
        val first=samples.first()
        val queued=deck().decide(first.id,Choice.BIN)
        for (other in listOf(first.copy(modified=9),first.copy(version="v2"),first.copy(generation=10),
            first.copy(video=true),first.copy(bytes=73))) {
            val reloaded=Deck(listOf(other),queued.durable)
            assertTrue(reloaded.bin.isEmpty())
            assertEquals(other,reloaded.remaining.single())
            assertEquals(1,reloaded.unavailable)
        }
    }

    @Test fun restorationOnlyAffectsVisibleUncheckedItems() {
        val d=deck().decide(id(1),Choice.KEEP).decide(id(2),Choice.BIN).decide(id(3),Choice.LATER)
        val result=d.restoreUnchecked()
        assertEquals(1,result.kept)
        assertEquals(1,result.later)
        assertEquals(id(2),result.remaining.first().id)
        assertTrue(result.history.isEmpty())
    }
}
