package local.swipe.cleaner

import androidx.core.graphics.PathParser
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

internal enum class Mark(val path:String) {
    DECK("M6 17L3 16L6 3L15 5 M10 6L21 8L18 21L7 19Z M10 16L13 13L15 16L17 15"),
    BIN("M3 9L6 4H18L21 9V20H3Z M3 10H8L10 13H14L16 10H21"),
    MENU("M3 6H21 M3 12H21 M3 18H15"),
    UNDO("M8 5L3 10L8 15 M3 10H14Q21 10 21 18"),
    FILTER("M3 7H6 M12 7H21 M3 17H12 M18 17H21 M6 7A3 3 0 1 0 12 7A3 3 0 1 0 6 7 M12 17A3 3 0 1 0 18 17A3 3 0 1 0 12 17"),
    FOLDER("M3 19V5H10L12 8H21V19Z M3 10H21"),
    BACK("M20 12H4 M11 5L4 12L11 19"),
    NEXT("M9 6L15 12L9 18"),
    INFO("M12 21A9 9 0 1 0 12 3A9 9 0 1 0 12 21 M12 11V16 M12 7.5V7.8"),
    EXTERNAL("M14 3H21V10 M21 3L10 14 M10 5H4V20H19V14"),
    CHECK("M4 12L10 18L20 6")
}

@Composable
internal fun Glyph(mark:Mark, tint:Color=LocalContentColor.current, size:Dp=21.dp) {
    val outline=remember(mark) { requireNotNull(PathParser.createPathFromPathData(mark.path)).asComposePath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width/24f,pivot=Offset.Zero) {
            drawPath(outline,tint,style=Stroke(1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}

@Composable
internal fun ScreenBar(title:String, back:()->Unit, enabled:Boolean=true,
                       actions:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
        IconButton(onClick=back,enabled=enabled,modifier=Modifier.semantics { contentDescription="Back" }) {
            Glyph(Mark.BACK)
        }
        Text(title,Modifier.weight(1f).semantics { heading() },fontSize=22.sp,fontWeight=Bold,
            maxLines=1,overflow=TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
internal fun compactWindow():Boolean {
    val height=LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) { height.toDp()<500.dp }
}

@Composable
internal fun DeckHeader(deck:Deck,source:String,enabled:Boolean,compact:Boolean,
                        filters:()->Unit,bin:()->Unit,menu:()->Unit) {
    val count=deck.binCount
    val bytes=remember(deck.bin) { deck.bin.sumOf { it.bytes }.mb() }
    val width=LocalWindowInfo.current.containerSize.width
    val showSize=with(LocalDensity.current) { width.toDp()>=360.dp && fontScale<=1.15f }
    val onUndo={ GalleryStore.update(Deck::undo) }
    val canUndo=deck.history.isNotEmpty()
    val active=deck.filters.restricted
    val tools:@Composable RowScope.()->Unit={
        Row(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(16.dp))
            .clickable(enabled=enabled,role=Role.Button,onClick=filters)
            .padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
            Glyph(Mark.FILTER,if(active) highlight else quiet,18.dp)
            Spacer(Modifier.width(8.dp))
            Text("Filters",color=if(active) highlight else Color.White,fontWeight=Bold,fontSize=14.sp)
            Text("  ·  ${deck.filters.summary}",Modifier.weight(1f),fontSize=13.sp,color=quiet,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        TextButton(enabled=enabled && canUndo,onClick=onUndo,
            colors=ButtonDefaults.textButtonColors(disabledContentColor=if(canUndo) highlight else quiet.copy(.55f))) {
            Glyph(Mark.UNDO,size=18.dp)
            Text("  Undo")
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
        if(compact) tools() else {
            AppMark(34.dp)
            Column(Modifier.weight(1f).padding(start=10.dp)) {
                Text(androidx.compose.ui.res.stringResource(R.string.app_name),fontWeight=Bold,
                    fontSize=19.sp,letterSpacing=(-.6).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(source,color=quiet,fontSize=12.sp,lineHeight=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.clip(RoundedCornerShape(18.dp)).background(surface).heightIn(min=48.dp)
            .clickable(enabled=enabled,role=Role.Button,onClick=bin).padding(horizontal=12.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Glyph(Mark.BIN,highlight,19.dp)
            Text("  Bin  $count",fontSize=14.sp,fontWeight=Bold)
            if(deck.bin.isNotEmpty() && !compact && showSize && width>with(LocalDensity.current){420.dp.toPx()}) Text(" · $bytes",color=quiet,fontSize=12.sp)
        }
        IconButton(enabled=enabled,onClick=menu,modifier=Modifier.semantics { contentDescription="Menu" }) {
            Glyph(Mark.MENU,Color.White)
        }
    }
    if(!compact) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,content=tools)
}
