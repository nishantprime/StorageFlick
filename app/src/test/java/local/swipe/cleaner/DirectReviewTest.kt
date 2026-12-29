package local.swipe.cleaner

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DirectReviewTest {
    @Test fun runningBatchNeverReportsAnInterruption() {
        for(done in 0..117) {
            val status=deletionProgress(done,117)
            assertFalse(status.contains("interrupt",ignoreCase=true))
            if(done<117) assertTrue(status.contains("$done of 117"))
            else assertTrue(status.contains("Verifying"))
        }
    }

    @Test fun cleanupOnlyIncludesConfirmedRemovals() {
        val records=Outcome.entries.map { FileResult(if(it==Outcome.REMOVED) one else two,it) }
        assertEquals(listOf(one),verifiedRemovals(records))
        assertTrue(verifiedRemovals(records.filterNot { it.outcome==Outcome.REMOVED }).isEmpty())
    }

    @Test fun acceptedDocumentRequestStillNeedsVerification() = runBlocking {
        val item=one.copy(sourceUri="content://provider/file")
        val results=mutableListOf<FileResult>()
        runDirect(DirectPlan(listOf(item),mapOf(item.id to stamp)),{stamp},{true},{results.add(it)})
        assertEquals(Outcome.UNVERIFIED,results.single().outcome)
    }

    @Test fun failedRequestDoesNotBecomeVerified() = runBlocking {
        val item=one.copy(sourceUri="content://provider/file")
        val results=mutableListOf<FileResult>()
        runDirect(DirectPlan(listOf(item),mapOf(item.id to stamp)),{stamp},{false},{results.add(it)})
        assertEquals(Outcome.FAILED,results.single().outcome)
    }

    @Test fun unavailableListingCannotProveDeletion() {
        assertEquals(Outcome.UNVERIFIED,folderOutcome(one.relative,null))
        assertEquals(Outcome.PRESENT,folderOutcome(one.relative,setOf("primary:"+one.relative)))
        assertEquals(Outcome.REMOVED,folderOutcome(one.relative,setOf("primary:"+two.relative)))
    }

    @Test fun clearingMissingOnlyAffectsUnavailableBinDecisions() {
        val deck=Deck(listOf(one),mapOf(one.id to Choice.BIN,two.id to Choice.BIN,"saved" to Choice.KEEP,"later" to Choice.LATER))
        assertEquals(2,deck.binCount)
        assertEquals(setOf(two.id),deck.unavailableIds())
        val cleared=deck.dismissMissing(deck.decisions.keys)
        assertEquals(deck.decisions-two.id,cleared.decisions)
        assertEquals(1,cleared.binCount)
        assertEquals(listOf(one),cleared.bin)
    }

    @Test fun folderShortcutUsesOnlyTheParent() {
        assertEquals("primary:DCIM/Camera",folderDocumentId("DCIM/Camera/"))
        assertEquals("primary:My files/100% #1",folderDocumentId("My files/100% #1/"))
        assertEquals("primary:",folderDocumentId(""))
        for(path in listOf("/","../","DCIM//","Android/data/","Android/.Trash/","bad.mp4"))
            assertNull(path,folderDocumentId(path))
    }
    private val one = Media(-1,"one.jpg",12,"Camera","DCIM/","image/jpeg",false,
        0,0,0,0,1,"external",0,15,"file:///DCIM/one.jpg","x:one")
    private val two = one.copy(row=-2,name="two.jpg",externalKey="x:two",sourceUri="file:///DCIM/two.jpg")
    private val stamp=FileStamp(1,23,100)
    private val plan=DirectPlan(listOf(one,two),mapOf(one.id to stamp,two.id to stamp.copy(inode=24)))

    @Test fun linkedVideoIsPreviewableButCannotBeApproved() = runBlocking {
        val video=one.copy(name="sample.mp4",video=true,mime="video/mp4",bytes=590_003_080L)
        val linked=stamp.copy(links=2)
        assertEquals(LINKED_FILE,linked.reviewIssue())
        assertTrue(previewAllowed(linked.reviewIssue()))
        val (batch,issues)=inspectBatch(listOf(video,two)) { if(it==video) linked else stamp }
        assertNull(batch)
        assertEquals(mapOf(video.id to LINKED_FILE),issues)
    }

    @Test fun changedLinkCountSkipsRemoval() = runBlocking {
        var called=false
        val outcomes=mutableListOf<Outcome>()
        runDirect(plan,{stamp.copy(links=2)},{called=true;true},{outcomes.add(it.outcome)})
        assertFalse(called)
        assertEquals(listOf(Outcome.SKIPPED,Outcome.SKIPPED),outcomes)
    }

    @Test fun unknownIdentityStillBlocksPreview() {
        assertFalse(previewAllowed(null.reviewIssue()))
        assertFalse(previewAllowed(stamp.copy(links=0).reviewIssue()))
        assertFalse(previewAllowed("Moved, changed or no longer accessible"))
        assertNull(stamp.reviewIssue())
    }

    @Test fun samsungTrashDoesNotPoisonTheOtherSelections() {
        val trash=one.copy(path="Android/.Trash/com.sec.android.gallery3d/uuid/DCIM/")
        val stickers=(2L..97L).map { two.copy(row=-it,name="sticker$it.webp",mime="image/webp",
            path="Android/media/com.whatsapp/WhatsApp/Media/Stickers/",externalKey="x:$it") }
        val files=stickers+trash
        val issues=reviewProblems(files,files.toSet())
        assertEquals(setOf(trash.id),issues.keys)
        assertNull(directBlock(files.filterNot { it.id in issues }))
        assertNotNull(directBlock(files))
    }

    @Test fun inspectionListsAllFailuresAndNeverBuildsAPartialPlan() = runBlocking {
        val third=two.copy(row=-3,name="three.jpg",externalKey="x:3")
        val items=listOf(one,two,third)
        val (partial,errors)=inspectBatch(items) {
            when(it) { one->null; third->throw SecurityException(); else->stamp }
        }
        assertNull(partial)
        assertEquals(setOf(one.id,third.id),errors.keys)
        assertEquals(setOf(two.id),reviewProblems(items,setOf(one,third)).keys)
        assertEquals(items,inspectBatch(items){stamp}.first!!.items)
    }

    @Test fun blocksAmbiguousAndProtectedFiles() {
        assertNull(directBlock(plan.items))
        assertNotNull(directBlock(listOf(one,one)))
        assertNotNull(directBlock(listOf(one,two.copy(row=2,sourceUri=null,externalKey=null))))
        for (path in listOf("../","Android/data/","Android/obb/","ANDROID/private/","/","a//","DCIM/../")) {
            assertNotNull(path,directBlock(listOf(one.copy(path=path))))
        }
        assertNull(directBlock(listOf(one.copy(path="Android/media/.hidden/"))))
    }

    @Test fun replacedOrInaccessibleNeverCallsRemoval() = runBlocking {
        val results=mutableListOf<FileResult>()
        runDirect(plan,{ if(it==one) stamp.copy(inode=92) else null },
            { error("unexpected removal") },{results.add(it)})
        assertEquals(listOf(Outcome.SKIPPED,Outcome.SKIPPED),results.map { it.outcome })
    }

    @Test fun reportsPartialFailureWithoutRetry() = runBlocking {
        val results=mutableListOf<FileResult>()
        val calls=mutableListOf<Media>()
        runDirect(plan,{plan.stamps[it.id]},{
            calls.add(it)
            if(it==one) throw SecurityException()
            true
        },{results.add(it)})
        assertEquals(plan.items,calls)
        assertEquals(listOf(Outcome.DENIED,Outcome.REMOVED),results.map { it.outcome })
    }

    @Test fun cancellationAfterValidationStopsBeforeRemoval() = runBlocking {
        val calls=mutableListOf<Media>()
        val work=launch {
            runDirect(plan,{ cancel(); plan.stamps[it.id] },{calls.add(it); true},{})
        }
        work.join()
        assertTrue(work.isCancelled)
        assertTrue(calls.isEmpty())
    }

    @Test fun revokedAccessAfterFirstSuccessLeavesRemainingFileAlone() = runBlocking {
        val calls=mutableListOf<Media>()
        val records=mutableListOf<FileResult>()
        runDirect(plan,{
            if(it==two) throw SecurityException("Grant revoked")
            plan.stamps[it.id]
        },{ calls.add(it); true },{records.add(it)})
        assertEquals(listOf(one),calls)
        assertEquals(listOf(FileResult(one,Outcome.REMOVED),FileResult(two,Outcome.DENIED)),records)
    }

    @Test fun interruptionStopsBeforeNextFile() = runBlocking {
        val calls=mutableListOf<Media>()
        val work=launch {
            runDirect(plan,{plan.stamps[it.id]},{calls.add(it); true},{cancel()})
        }
        work.join()
        assertEquals(listOf(one),calls)
    }
}
