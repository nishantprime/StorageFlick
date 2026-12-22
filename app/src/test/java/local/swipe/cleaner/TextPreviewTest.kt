package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class TextPreviewTest {
    @Test fun onlyApprovedTypesEnterTextDeck() {
        for((name,mime) in mapOf("a.TXT" to "text/plain","b.csv" to "text/csv","notes.Md" to "text/markdown")) {
            assertEquals(mime,mediaType(name))
            val item=Media(-1,name,100,"Docs","Docs/",mime,false,0,0,0,0,1,"external",0,1000,
                "file:///storage/emulated/0/Docs/$name","x:$name")
            assertNull(directIssue(item))
            for(kind in MediaKind.entries) assertEquals(kind==MediaKind.TEXT,Filters(kind=kind).accepts(item))
            assertNotNull(directIssue(item.copy(name="malformed.exe")))
            assertNotNull(directIssue(item.copy(path="Android/.Trash/")))
        }
        for(ext in listOf("doc","docx","log","tsv","markdown","rtf","txt.tmp")) assertNull(mediaType("file.$ext"))
        assertTrue(Filters(kind=MediaKind.TEXT).pageAfter(null,true).where.contains("media_type=7"))
    }

    @Test fun readsUnicodeAndNormalizesNewlines() {
        for(charset in listOf(Charsets.UTF_8,Charsets.UTF_16LE,Charsets.UTF_16BE))
            assertEquals("नमस्ते 🌱\nnext",previewText("\uFEFFनमस्ते 🌱\r\nnext".byteInputStream(charset)))
    }

    @Test fun capsBytesEvenWhenCharacterCrossesBoundary() {
        val input=("a".repeat(TEXT_LIMIT-1)+"✨"+"z".repeat(5000)).byteInputStream()
        val before=input.available()
        assertEquals(4096,previewText(input)?.length)
        assertEquals(TEXT_LIMIT,before-input.available())
    }

    @Test fun treatsMarkupAndFormulasAsPlainText() {
        val sample="# Budget\n=SUM(A1:A2),[link](https://example.org)"
        assertEquals(sample,previewText(sample.byteInputStream()))
    }

    @Test fun binaryAndBlankHaveNoPreview() {
        assertNull(previewText("a\u0000b".byteInputStream()))
        assertNull(previewText(byteArrayOf(0xc3.toByte(),0x28).inputStream()))
        assertNull(previewText("  \n".byteInputStream()))
    }
}
