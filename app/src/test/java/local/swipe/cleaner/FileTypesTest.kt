package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class FileTypesTest {
    private fun sample(name:String)=Media(-1,name,2048,"Samples","Samples/",requireNotNull(mediaType(name)),
        false,0,0,0,0,1,"external",0,1000,"file:///storage/emulated/0/Samples/$name","x:$name")

    private fun checkKind(item:Media,kind:MediaKind) {
        assertNull(directIssue(item))
        assertTrue(item.template)
        for(k in MediaKind.entries) assertEquals(k==kind,Filters(kind=k).accepts(item))
        assertTrue(Filters(kind=kind).pageAfter(null,true).where.contains("media_type=${kind.scanType}"))
        assertFalse(Filters(kind=kind,minimumMb=1).accepts(item))
        assertFalse(Filters(kind=kind,paths=setOf("Other/")).accepts(item))
        assertNotNull(directIssue(item.copy(path="Android/.Trash/")))
        assertNotNull(directIssue(item.copy(path="Android/data/")))
        assertNotNull(directIssue(item.copy(name=item.name+".tmp")))
    }

    @Test fun onlyRequestedAudio() {
        for(ext in listOf("Mp3","WAV","flac","m4a")) {
            val file=sample("demo.$ext")
            checkKind(file,MediaKind.AUDIO)
            assertTrue(file.playable)
            assertFalse(file.externalView)
        }
        for(ext in listOf("aac","opus","ogg","wma","midi","xapk","apks","docx","exe")) assertNull(mediaType("other.$ext"))
    }

    @Test fun archiveViewerOnly() {
        for(ext in listOf("ZIP","rar","7z","tar","tar.gz","tgz","tar.bz2","tbz2","tar.xz","txz")) {
            val file=sample("sample.$ext")
            checkKind(file,MediaKind.ARCHIVES)
            assertTrue(file.externalView)
            assertFalse(file.playable)
        }
    }

    @Test fun apkCannotOpenOrPlay() {
        val file=sample("sample.APK")
        checkKind(file,MediaKind.APKS)
        assertFalse(file.externalView)
        assertFalse(file.playable)
        assertFalse(file.document)
    }
}
