package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class TreeTest {
    @Test fun folderGrantsMustMatchTheBuild() {
        val read=android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write=android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        assertFalse(acceptsFolderGrant(0))
        assertFalse(acceptsFolderGrant(write))
        assertTrue(acceptsFolderGrant(read or write or android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
        assertEquals(!BuildConfig.DEEP_SCAN,acceptsFolderGrant(read))
        assertEquals(if(BuildConfig.DEEP_SCAN) read or write else read,folderFlags)
    }
    @Test fun oldGrantsStayListedButCannotSupplyDeletionBatches() {
        val old=ScanRoot("key","DCIM")
        assertEquals(!BuildConfig.DEEP_SCAN,old.usable)
        val updated=old.copy(writable=true)
        assertTrue(updated.usable)
        assertNull(overlappingFolder(updated,listOf(old)))
    }
    @Test fun safeSubtreesOnly() {
        for(path in listOf("../DCIM","/storage/emulated/0","a/../b","Android/data/other","android/OBB","a//b","")) {
            assertFalse(path,safeRelative(path))
        }
        for(path in listOf("DCIM/Camera","Pictures/.hidden","Android/media/com.app","Photos/Private")) {
            assertTrue(path,safeRelative(path))
        }
    }
    @Test fun pathsMustBeCompleteSegments() {
        assertTrue(containsPath("DCIM","DCIM/Camera"))
        assertFalse(containsPath("DCIM","DCIM2"))
        assertTrue(containsPath("Pictures","Pictures"))
    }
    @Test fun hiddenAndMixedCaseMedia() {
        assertEquals("image/jpeg",mediaType(".hidden/A.JPG"))
        assertEquals("video/mp4",mediaType("Folder/M.MP4"))
        assertNull(mediaType(".nomedia"))
        assertNull(mediaType("test.png.tmp"))
    }
}
