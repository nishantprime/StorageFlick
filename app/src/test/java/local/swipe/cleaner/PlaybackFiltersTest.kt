package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class PlaybackFiltersTest {
    private val clip=Media(55,"VID_123.MP4",450000,"WhatsApp Animated Gifs",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Animated Gifs/","video/mp4",
        true,640,480,2300,0,1,"v",1,2)
    private val gifs=Filters(kind=MediaKind.GIFS)

    @Test fun mp4AnimationIsFoundInBothFiltersAndRemainsVideo() {
        assertTrue(gifs.accepts(clip))
        assertTrue(Filters(kind=MediaKind.VIDEOS).accepts(clip))
        assertFalse(clip.gif)
        assertTrue(clip.animationClip)
        assertFalse(Filters(kind=MediaKind.PHOTOS).accepts(clip))
        assertEquals(clip.id,clip.copy(path="DCIM/Camera/").id)
    }

    @Test fun folderMatchIsExactCaseInsensitiveAndIncludesSubfolders() {
        for(path in listOf("WhatsApp Animated GIFs","Media/WHATSAPP ANIMATED GIFS/Sent/",
            "WhatsApp Business Animated Gifs/Private/")) assertTrue(gifs.accepts(clip.copy(path=path)))
        for(path in listOf("Camera/","WhatsApp Video/","Media/My WhatsApp Animated Gifs/",
            "WhatsApp Animated Gifs backup/")) assertFalse(gifs.accepts(clip.copy(path=path)))
        assertFalse(gifs.accepts(clip.copy(name="loop.mov",mime="video/quicktime")))
    }

    @Test fun missingMimeAndActualGifRemainSupported() {
        val image=clip.copy(name="loop.GIF",mime="",video=false,path="Pictures/")
        assertTrue(gifs.accepts(image))
        assertTrue(image.gif)
        assertFalse(Filters(kind=MediaKind.PHOTOS).accepts(image))
        assertTrue(gifs.accepts(clip.copy(mime="application/octet-stream")))
    }

    @Test fun gifFiltersRespectSizePathsAndExistingChoices() {
        assertFalse(gifs.copy(minimumMb=1).accepts(clip))
        assertFalse(gifs.copy(paths=setOf("DCIM/")).accepts(clip))
        assertTrue(Deck(listOf(clip),mapOf(clip.id to Choice.KEEP),filters=gifs).remaining.isEmpty())
        for(indexed in listOf(true,false)) {
            val plan=gifs.copy(paths=setOf(clip.path),minimumMb=10).pageAfter(clip,indexed)
            assertEquals(plan.args.size,plan.where.count { it=='?' })
            assertTrue(plan.where.contains(if(indexed) "filename" else "_display_name"))
        }
    }

    @Test fun speedCyclesBackToNormal() {
        var speed=1f
        val labels=playbackRates.map { speed=nextRate(speed); rateLabel(speed) }
        assertEquals(listOf("1.25×","1.5×","2×","3×","1×"),labels)
    }
}
