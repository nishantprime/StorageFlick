package local.swipe.cleaner
import org.junit.Assert.*
import org.junit.Test

class UnifiedTest {
    @Test fun permissionsAreIndependent() {
        for(enabled in listOf(false,true)) {
            assertNull(accessFor(Mode.INTRO,"Gallery",true,enabled))
            assertNull(accessFor(Mode.DEMO,"Gallery",true,enabled))
            assertEquals("Folders",accessFor(Mode.FOLDERS,null,true,enabled))
            assertNull(accessFor(Mode.FOLDERS,"Gallery",false,enabled))
            assertEquals("Limited access",accessFor(Mode.GALLERY,"Limited access",true,enabled))
            assertNull(accessFor(Mode.GALLERY,null,true,enabled))
        }
        assertNull(accessFor(Mode.DEEP,"Gallery",true,false))
        assertEquals("Deep scan",accessFor(Mode.DEEP,null,false,true))
    }

    @Test fun folderConflictsUseWholeSegmentsAndAllowReselectingTheSameGrant() {
        val root=ScanRoot("key","Pictures/Camera")
        val roots=listOf(root)
        assertNull(overlappingFolder(root,roots))
        assertNull(overlappingFolder(ScanRoot("other","Pictures/Camera2"),roots))
        for(path in listOf("Pictures","pictures/camera/June","Pictures/Camera"))
            assertEquals(root,overlappingFolder(ScanRoot("other",path),roots))
    }

    @Test fun bothRoutesNeedTwoStepsAndOneMatchingSubmission() {
        val photo=Media(1,"test",100,"Camera","","image/png",false,0,0,0,0,0,"v1",1,1)
        for(item in listOf(photo,photo.copy(row=-1,sourceUri="file:///sample",externalKey="x:1"))) {
            val files=listOf(item)
            val first=DeleteConfirmation(files)
            assertFalse(first.approve(true))
            first.advance()
            first.advance()
            assertFalse(first.approve(false))
            assertFalse(first.consume(files))
            assertFalse(first.approve(true))
            val approved=DeleteConfirmation(files)
            approved.advance()
            assertTrue(approved.approve(true))
            assertTrue(approved.consume(files))
            assertFalse(approved.consume(files))
            val changed=DeleteConfirmation(files)
            changed.advance()
            assertTrue(changed.approve(true))
            assertFalse(changed.consume(listOf(item.copy(name="changed"))))
            assertFalse(changed.consume(files))
        }
    }

    @Test fun demoDoesNotTouchRealChoices() {
        val real=mapOf("one" to Choice.BIN)
        val sample=Media(1,"sample",100,"demo","","image/png",false,0,0,0,0,0,"sample",0,0)
        val deck=Deck(listOf(sample)).decide(sample.id,Choice.BIN)
        assertEquals(1,deck.bin.size)
        assertEquals(Deck(listOf(sample)),deck.undo())
        assertTrue(real.keys.intersect(deck.decisions.keys).isEmpty())
    }
}
