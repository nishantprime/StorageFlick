package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class PdfTest {
    private val pdf=Media(-7,"Notes.PDF",500_000,"Docs","Docs/",PDF_MIME,false,
        0,0,0,0,123,"external",0,123000,"file:///storage/emulated/0/Docs/Notes.PDF","x:notes")
    @Test fun onlyPdfExtensionAdded() {
        assertEquals(PDF_MIME,mediaType(pdf.relative))
        for(ext in listOf("doc","docx","xls","ppt","tmp","exe","pdf.bak","pdfx","bin"))
            assertNull(mediaType("docs/example.$ext"))
    }
    @Test fun documentsStayOutOfMediaDeck() {
        for(kind in MediaKind.entries) assertEquals(kind==MediaKind.PDFS,Filters(kind=kind).accepts(pdf))
        assertFalse(Filters(kind=MediaKind.PDFS,minimumMb=1).accepts(pdf))
        assertFalse(Filters(kind=MediaKind.PDFS,paths=setOf("Camera/")).accepts(pdf))
        assertTrue(Filters().pageAfter(null,true).where.contains("media_type IN (1,3)"))
        assertTrue(Filters(kind=MediaKind.PDFS).pageAfter(pdf,true).where.contains("media_type=6"))
    }
    @Test fun reviewRequiresValidScannedPdf() {
        assertNull(directIssue(pdf))
        assertNotNull(directIssue(pdf.copy(path="Android/.Trash/")))
        assertNotNull(directIssue(pdf.copy(name="Notes.exe")))
        assertNotNull(directIssue(pdf.copy(modified=0)))
        assertNotNull(directIssue(pdf.copy(sourceUri=null)))
        assertFalse(PreviewStatus.UNAVAILABLE.allows(Choice.BIN))
    }
    @Test fun firstPageStaysBounded() {
        assertEquals(960 to 1280,pageSize(600,800,1280))
        assertEquals(320 to 240,pageSize(800,600,320))
        assertEquals(1 to 2048,pageSize(1,Int.MAX_VALUE,2048))
        assertTrue(runCatching { pageSize(0,100,320) }.isFailure)
    }
}
