package local.swipe.cleaner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

internal const val APK_MIME="application/vnd.android.package-archive"
internal val archiveTypes=mapOf(
    "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
    "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
    "bz2" to "application/x-bzip2", "tbz2" to "application/x-bzip2",
    "xz" to "application/x-xz", "txz" to "application/x-xz"
)

// Illustrations use only the file type. No archive parsing or APK loading.
@Composable
internal fun FileArtwork(item:Media,modifier:Modifier,small:Boolean=false) {
    val accent=highlight
    Box(modifier.background(Brush.radialGradient(listOf(lerp(ink,accent,.24f),ink))),
        contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val u=size.minDimension/100f
            val c=center
            fun point(x:Float,y:Float)=c+Offset(x*u,y*u)
            for(i in 1..4) drawCircle(accent.copy(alpha=.09f),(21+i*7)*u,c,style=Stroke(.34f*u))
            if(item.audio) {
                for(i in -21..21) {
                    val height=(.8f+abs(sin(i*1.71f)*cos(i*.44f))*14f)*(1-abs(i)/32f)
                    drawLine(accent.copy(alpha=.76f),point(i*2f,-height),point(i*2f,height),1.05f*u,StrokeCap.Round)
                }
            } else {
                val line=Stroke(1.6f*u,cap=StrokeCap.Round,join=StrokeJoin.Round)
                val y=if(small) 0f else -7f
                if(item.archive) {
                    drawRoundRect(accent,point(-13f,y-16),Size(26*u,32*u),CornerRadius(4*u),style=line)
                    for(i in 0..6) drawRect(accent,point(if(i%2==0) -3f else 0f,y-16+i*2.35f),Size(3*u,2.35f*u))
                    drawRoundRect(accent,point(-2.5f,y+2),Size(5*u,7*u),CornerRadius(1.2f*u),style=line)
                } else {
                    val box=Path().apply {
                        for(i in 0..5) {
                            val angle=i*PI/3
                            val p=point(17*sin(angle).toFloat(),y-17*cos(angle).toFloat())
                            if(i==0) moveTo(p.x,p.y) else lineTo(p.x,p.y)
                        }
                        close()
                    }
                    drawPath(box,accent,style=line)
                    for(x in listOf(-14.72f,14.72f)) drawLine(accent,point(0f,y),point(x,y-8.5f),1.6f*u)
                    drawLine(accent,point(0f,y),point(0f,y+17),1.6f*u)
                    drawLine(accent,point(-7.36f,y-12.75f),point(7.36f,y-4.25f),1.6f*u)
                }
            }
        }
        if(!small && !item.audio) BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            Text(item.formatLabel,Modifier.offset(y=minOf(maxWidth,maxHeight)*.17f),
            color=Color.White,fontSize=18.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)
        }
        if(small) Text(item.formatLabel,Modifier.align(Alignment.TopStart).padding(6.dp),
            color=Color.White,fontSize=11.sp,fontWeight=FontWeight.Bold)
    }
}
