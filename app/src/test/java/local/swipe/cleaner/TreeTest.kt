package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class TreeTest {
    @Test fun deviceWalkNeverDescendsIntoSystemTrash() {
        for(path in listOf("Android/.Trash", "Android/.Trash/com.sec.android.gallery3d/uuid/DCIM/pic.jpg",
            "ANDROID/.tRaSh/clip.mp4","Android/private/hidden.jpg","Pictures/.Trash/item.png",
            "DCIM/Camera/.Trashed-123-photo.jpg","Pictures/.pending-456-video.mp4")) {
            assertFalse(path,safeRelative(path))
        }
        for(path in listOf("Android","Android/media","Android/media/com.whatsapp/WhatsApp/Media/Stickers/a.webp",
            "Camera/.hidden/clip.mp4","Pictures/Trash art/keep.jpg","AndroidBackup/keep.jpg")) {
            assertTrue(path,safeRelative(path))
        }
    }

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
