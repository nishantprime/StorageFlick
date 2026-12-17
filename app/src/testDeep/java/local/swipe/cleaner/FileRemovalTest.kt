package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileRemovalTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun movedFileAndItsReplacementAreLeftAlone() {
        val root=temp.root.canonicalFile
        val original=temp.newFile("before.jpg").apply { writeText("sample") }
        val item=Media(-1,original.name,original.length(),"","","image/jpeg",false,
            0,0,0,0,0,"external",0,original.lastModified(),original.toURI().toString(),"x:moved")
        val moved=File(root,"after.jpg")
        assertTrue(original.renameTo(moved))
        assertFalse(removeCheckedFile(root,item))
        original.writeText("different content")
        assertFalse(removeCheckedFile(root,item))
        assertEquals("sample",moved.readText())
        assertEquals("different content",original.readText())
    }

    @Test fun removesOnlyMatchingDisposableFile() {
        val root=temp.root.canonicalFile
        val dir=temp.newFolder(".hidden")
        val sample=File(dir,"sample.jpg").apply { writeText("dummy") }
        val other=File(dir,"other.jpg").apply { writeText("keep") }
        val card=Media(-1,sample.name,sample.length(),"hidden",".hidden/","image/jpeg",false,
            0,0,0,0,0,"external",0,sample.lastModified(),sample.toURI().toString(),"x:dummy")
        assertFalse(removeCheckedFile(root,card.copy(modified=card.modified+1)))
        assertFalse(removeCheckedFile(root,card.copy(bytes=card.bytes+1)))
        assertFalse(removeCheckedFile(root,card.copy(path="../.hidden/")))
        assertTrue(sample.exists())
        assertTrue(removeCheckedFile(root,card))
        assertFalse(sample.exists())
        assertEquals("keep",other.readText())
    }
}
