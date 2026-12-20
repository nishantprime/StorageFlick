package local.swipe.cleaner

import org.junit.Assert.*
import org.junit.Test

class PinchZoomTest {
    @Test fun pinchPreservesThePointBetweenFingers() {
        val frame=ZoomFrame().move(1000f,1000f,1f,150f,-100f,0f,0f,2f)
        assertEquals(ZoomFrame(2f,-150f,100f),frame)
        assertEquals(150f,150f*frame.scale+frame.x,0f)
    }

    @Test fun wideVideosStayCenteredVerticallyUntilTheyFillTheScreen() {
        val frame=ZoomFrame().move(1000f,2000f,2f,0f,0f,3000f,3000f,2f)
        assertEquals(ZoomFrame(2f,500f,0f),frame)
        val panned=frame.move(1000f,2000f,2f,0f,0f,-120f,12f,1f)
        assertEquals(380f,panned.x,0f)
        assertEquals(0f,panned.y,0f)
    }

    @Test fun limitsAndReleaseAlwaysReturnToFit() {
        val zoom=ZoomFrame().move(900f,900f,1f,0f,0f,30f,30f,20f)
        assertEquals(5f,zoom.scale,0f)
        assertEquals(ZoomFrame(3f,15f,15f),zoom.returning(.5f))
        assertEquals(ZoomFrame(),zoom.returning(0f))
        assertEquals(ZoomFrame(),zoom.move(900f,900f,1f,0f,0f,15f,10f,.1f))
        assertEquals(zoom,zoom.move(900f,900f,1f,0f,0f,0f,0f,Float.NaN))
    }

    @Test fun detailDecodeIsBoundedAndNeverUpscalesSmallPhotos() {
        assertEquals(320 to 240,detailSize(320,240))
        for((width,height) in listOf(12000 to 9000,8000 to 8000,3000 to 8000,65535 to 2)) {
            val (w,h)=detailSize(width,height)
            assertTrue(w in 1..3072 && h in 1..3072 && w*h<=6000000)
        }
    }
}
