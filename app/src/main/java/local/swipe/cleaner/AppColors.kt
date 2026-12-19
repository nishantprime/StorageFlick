package local.swipe.cleaner

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.core.content.edit
import androidx.core.graphics.PathParser

internal enum class AppTone(val fill:Color, val light:Color) {
    Cobalt(Color(0xFF2047C4),Color(0xFF9DBBFF)),
    Violet(Color(0xFF7040BD),Color(0xFFD3AFFF)),
    Rose(Color(0xFFB32967),Color(0xFFFFA9D0)),
    Amber(Color(0xFF995100),Color(0xFFFFC673)),
    Teal(Color(0xFF006B79),Color(0xFF77E4F1)),
    Mint(Color(0xFF127050),Color(0xFFA4F6D0));

    fun scheme():ColorScheme {
        val base=lerp(Color(0xFF101115),fill,.075f)
        val panel=lerp(Color(0xFF20232B),fill,.12f)
        val high=lerp(Color(0xFF292D36),fill,.18f)
        return darkColorScheme(
            primary=light,onPrimary=base,primaryContainer=fill,onPrimaryContainer=Color.White,
            secondary=light,onSecondary=base,secondaryContainer=high,onSecondaryContainer=light,
            background=base,onBackground=Color.White,surface=panel,onSurface=Color.White,
            surfaceVariant=high,onSurfaceVariant=lerp(Color(0xFFC3C5CB),light,.14f),
            surfaceContainerLowest=base,surfaceContainerLow=panel,surfaceContainer=panel,
            surfaceContainerHigh=high,surfaceContainerHighest=high,surfaceTint=light,
            outline=lerp(Color(0xFF686B76),light,.16f),outlineVariant=lerp(panel,light,.15f),
            error=Color(0xFFFFA69A))
    }
}

internal fun savedTone(value:String?)=AppTone.entries.firstOrNull { it.name==value } ?: AppTone.Cobalt
internal val highlight:Color @Composable get()=MaterialTheme.colorScheme.primary
internal val ink:Color @Composable get()=MaterialTheme.colorScheme.background
internal val surface:Color @Composable get()=MaterialTheme.colorScheme.surface
internal val quiet:Color @Composable get()=MaterialTheme.colorScheme.onSurfaceVariant

@Composable
internal fun StorageFlickTheme(content:@Composable (AppTone,(AppTone)->Unit)->Unit) {
    val context=LocalContext.current
    val prefs=remember(context) { context.getSharedPreferences("appearance",Context.MODE_PRIVATE) }
    var tone by remember(prefs) { mutableStateOf(savedTone(prefs.getString("tone",null))) }
    MaterialTheme(colorScheme=remember(tone) {tone.scheme()}) {
        content(tone) { next ->
            tone=next
            prefs.edit { putString("tone",next.name) }
        }
    }
}

@Composable
internal fun ThemePicker(tone:AppTone, select:(AppTone)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement=Arrangement.SpaceBetween) {
        for(option in AppTone.entries) {
            val chosen=option==tone
            Box(Modifier.size(48.dp).clip(CircleShape)
                .selectable(chosen,role=Role.RadioButton,onClick={select(option)})
                .semantics { contentDescription=option.name },contentAlignment=Alignment.Center) {
                Box(Modifier.size(40.dp).border(2.dp,if(chosen) option.light else Color.Transparent,CircleShape)
                    .padding(4.dp).background(option.fill,CircleShape),contentAlignment=Alignment.Center) {
                    if(chosen) Glyph(Mark.CHECK,Color.White,19.dp)
                }
            }
        }
    }
}

// The same stacked photos as the launcher, tinted only inside the app.
@Composable
internal fun AppMark(size:Dp) {
    val fill=MaterialTheme.colorScheme.primaryContainer
    val back=if(fill==AppTone.Cobalt.fill) Color(0xFF779BFA) else lerp(fill,Color.White,.46f)
    val paths=remember { listOf("M10,21L40,12L51,51L21,60Z","M26,12L61,19L53,60L18,53Z",
        "M26,47L36,35L41,42L47,38L49,51Z").map { requireNotNull(PathParser.createPathFromPathData(it)).asComposePath() } }
    Canvas(Modifier.size(size).background(fill,RoundedCornerShape(26))) {
        scale(this.size.width/72f,pivot=Offset.Zero) {
            drawPath(paths[0],back)
            drawPath(paths[1],Color(0xFFFFFDF7))
            drawPath(paths[2],fill)
            drawCircle(fill,4f,Offset(48f,28f))
        }
    }
}
