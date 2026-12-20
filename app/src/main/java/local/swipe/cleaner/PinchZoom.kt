package local.swipe.cleaner

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

internal data class ZoomFrame(val scale:Float=1f, val x:Float=0f, val y:Float=0f) {
    // Work in viewport pixels, relative to the centre of the fitted image.
    fun move(width:Float, height:Float, aspect:Float, focusX:Float, focusY:Float,
             dx:Float, dy:Float, factor:Float):ZoomFrame {
        if(width<=0 || height<=0 || !factor.isFinite() || factor<=0) return this
        val next=(scale*factor).coerceIn(1f,5f)
        if(next==1f) return ZoomFrame()
        val ratio=if(aspect>0f) aspect else width/height
        val maxX=max(0f,(min(width,height*ratio)*next-width)/2f)
        val maxY=max(0f,(min(height,width/ratio)*next-height)/2f)
        fun axis(old:Float,focus:Float,pan:Float,bound:Float)=
            (focus+(old-focus)*(next/scale)+pan).coerceIn(-bound,bound)
        return ZoomFrame(next,axis(x,focusX,dx,maxX),axis(y,focusY,dy,maxY))
    }

    fun returning(amount:Float)=ZoomFrame(1f+(scale-1f)*amount,x*amount,y*amount)
}

internal class PinchZoom {
    var frame by mutableStateOf(ZoomFrame())
    var holding by mutableStateOf(false)
    val enlarged by derivedStateOf { frame.scale>1.05f }
    var aspect=0f
}

internal fun Modifier.zoomLayer(zoom:PinchZoom?) = if(zoom==null) this else graphicsLayer {
    val frame=zoom.frame
    scaleX=frame.scale
    scaleY=frame.scale
    translationX=frame.x
    translationY=frame.y
}

// Capture the second pointer before swipe, playback and tap handlers see it.
// Keep ownership until the last pointer lifts, including a one-finger pan.
internal fun Modifier.pinch(zoom:PinchZoom, onClaim:()->Unit={})=pointerInput(zoom) {
    coroutineScope {
        val scope=this
        var reset:Job?=null
        try {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                reset?.cancel()
                zoom.frame=ZoomFrame()
                do {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    val pressed=event.changes.count { it.pressed }
                    if(!zoom.holding && pressed>=2) {
                        zoom.holding=true
                        onClaim()
                    }
                    if(zoom.holding) {
                        val center=event.calculateCentroid(useCurrent=false)
                        if(pressed>0 && center!=Offset.Unspecified) {
                            val pan=event.calculatePan()
                            zoom.frame=zoom.frame.move(size.width.toFloat(),size.height.toFloat(),zoom.aspect,
                                center.x-size.width/2f,center.y-size.height/2f,pan.x,pan.y,event.calculateZoom())
                        }
                        event.changes.forEach { it.consume() }
                    }
                } while(pressed>0)
                if(zoom.holding) {
                    zoom.holding=false
                    val start=zoom.frame
                    reset=scope.launch {
                        animate(1f,0f,animationSpec=tween(170)) { fraction,_ ->
                            zoom.frame=start.returning(fraction)
                        }
                    }
                }
            }
        } finally {
            reset?.cancel()
            zoom.holding=false
            zoom.frame=ZoomFrame()
        }
    }
}
