package local.swipe.cleaner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

private const val REPOSITORY="https://github.com/nishantprime/StorageFlick"
private val tile=RoundedCornerShape(22.dp)
private val captions=listOf("Alpine light","Blue hour","Golden coast","Moonrise","After the rain","First light")

@Composable
fun SampleArt(seed:Int,modifier:Modifier) {
    Canvas(modifier) {
        val w=size.width
        val h=size.height
        val i=seed%3
        val sky=listOf(Color(0xFF264F69),Color(0xFF613D65),Color(0xFF237675))[i]
        val sun=listOf(Color(0xFFFFAC77),Color(0xFFFFD2AB),Color(0xFFFADA88))[i]
        drawRect(Brush.verticalGradient(listOf(sky,sun),endY=h*.68f))
        val x=w*(.32f+.065f*seed)
        drawCircle(sun,w*.18f,Offset(x,h*.35f))
        for(layer in 0..4) {
            val color=lerp(sky,Color(0xFF0D1417),.16f+layer*.19f)
            val y=h*(.37f+layer*.115f)
            val path=Path().apply {
                moveTo(0f,h)
                for(step in 0..14) {
                    val a=(step*.7+layer*1.6+seed)
                    lineTo(step*w/14,y+h*(.09f*kotlin.math.sin(a).toFloat()+.035f*kotlin.math.cos(a*2.8).toFloat()))
                }
                lineTo(w,h);close()
            }
            drawPath(path,color)
        }
    }
}

@Composable
private fun Label(text:String) {
    Text(text.uppercase(),letterSpacing=1.6.sp,fontSize=11.sp,color=highlight,fontWeight=Bold)
}

@Composable
private fun Primary(text:String, action:()->Unit) {
    Button(onClick=action,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) {
        Text(text,fontSize=16.sp,fontWeight=Bold)
    }
}

@Composable
private fun MenuRow(icon:Mark,title:String,detail:String,external:Boolean=false,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(vertical=12.dp,horizontal=4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.background(surface,CircleShape).padding(11.dp)) { Glyph(icon,highlight) }
        Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
            Text(title,fontWeight=Bold,fontSize=17.sp)
            Text(detail,fontSize=13.sp,lineHeight=18.sp,color=quiet)
        }
        Glyph(if(external) Mark.EXTERNAL else Mark.NEXT,quiet)
    }
}

@Composable
fun Introduction(go:(String)->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            AppMark(34.dp)
            Text("  StorageFlick",fontSize=23.sp,fontWeight=Bold)
        }
        Box(Modifier.fillMaxWidth().height(262.dp),contentAlignment=Alignment.Center) {
            for(i in 0..2) SampleArt(i,Modifier.offset(x=listOf(-58,58,0)[i].dp)
                .rotate(listOf(-14f,14f,0f)[i]).width(166.dp).height(216.dp)
                .border(2.dp,Color.White.copy(.24f),tile).clip(tile))
        }
        Text("Review your gallery,\none card at a time.",fontSize=31.sp,lineHeight=36.sp,fontWeight=Bold)
        for((turn,hue,description) in listOf(
            Triple(0f,Color(0xFFFFA69A),"Left · Add to Bin for review"),
            Triple(90f,highlight,"Up · Keep out of the deck"),
            Triple(180f,Color(0xFFC8BEFF),"Right · Come back in 48 hours")
        )) Row(verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.rotate(turn)) { Glyph(Mark.BACK,hue) }
            Text(description,Modifier.padding(start=12.dp))
        }
        Text("Swipes never delete files. Everything stays on your phone.",color=quiet)
        Primary("Try the gestures") { go("practice") }
        TextButton(onClick={go("access")},modifier=Modifier.fillMaxWidth()) {Text("Choose access")}
    }
}

@Composable
fun Practice(tutorial:Boolean,go:(String)->Unit) {
    val samples=remember { captions.mapIndexed { i,name ->
        Media(i.toLong(),name,1000000L*(i+1),"Sample","","image/jpeg",false,0,0,0,0,100L-i,"sample",0,0)
    } }
    var deck by remember { mutableStateOf(Deck(samples)) }
    var moving by remember { mutableStateOf(false) }
    val action=deck.history.lastOrNull()?.let {deck.decisions[it]}
    val fromIntro=LocalContext.current.browseMode()==Mode.INTRO
    if(tutorial) BackHandler { go(if(fromIntro) "welcome" else "dashboard") }
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp,vertical=10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(if(tutorial) "Try a swipe" else "Demo",Modifier.weight(1f),fontWeight=Bold,fontSize=24.sp)
            TextButton(enabled=deck.history.isNotEmpty()&&!moving,onClick={deck=deck.undo()}){Text("Undo")}
            TextButton(onClick={go(if(tutorial && !fromIntro) "dashboard" else "access")}) { Text(if(tutorial && !fromIntro) "Done" else "Choose access") }
        }
        Text(when(action) {
            Choice.BIN -> "Queued in the sample Bin. The original stays put."
            Choice.KEEP -> "Kept. This card stays hidden until you reset Keep."
            Choice.LATER -> "In your library, Later hides this file for 48 hours."
            null -> "Swipe left to queue, up to keep or right to hide for 48 hours."
        },color=quiet,fontSize=14.sp,lineHeight=20.sp,modifier=Modifier.heightIn(min=48.dp))
        Text("${deck.bin.size} in Bin    ·    ${deck.kept} kept    ·    ${deck.later} later",color=highlight,
            modifier=Modifier.padding(bottom=12.dp))
        if(deck.remaining.isNotEmpty()) {
            val id=deck.remaining.first().id
            SwipeArea(deck.remaining.take(3),false,Modifier.weight(1f),
                demo={deck=deck.decide(id,it)}) { moving=it }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.Center) {
                Text("All six cards reviewed",fontWeight=Bold,fontSize=24.sp)
                Spacer(Modifier.height(16.dp))
                Primary(if(tutorial && !fromIntro) "Done" else "Choose access") { go(if(tutorial && !fromIntro) "dashboard" else "access") }
                TextButton(onClick={deck=Deck(samples)}){Text("Start demo again")}
            }
        }
    }
}

@Composable
internal fun Dashboard(state:Session,mode:Mode,go:(String)->Unit,tone:AppTone,selectTone:(AppTone)->Unit) {
    val deck=state.deck
    val index by GalleryStore.indexStatus.collectAsState()
    val scan by GalleryStore.sourceStatus.collectAsState()
    var folders by remember { mutableStateOf<List<Folder>?>(null) }
    var failure by remember { mutableStateOf(false) }
    LaunchedEffect(state.revision,index.running,scan.running) {
        try { folders=GalleryStore.folders(); failure=false }
        catch(e:CancellationException) { throw e }
        catch(_:Exception) {failure=true}
    }
    BackHandler {GalleryStore.refreshExpired();go("deck")}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp,vertical=10.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        ScreenBar(androidx.compose.ui.res.stringResource(R.string.storage_settings),
            {GalleryStore.refreshExpired();go("deck")}) { Label(mode.title) }
        MenuRow(Mark.FOLDER,"Storage access",if(scan.running) "Scanning · ${scan.files} files found" else
            "${mode.title} · Sources, folders and permissions") {go("access")}
        HorizontalDivider()
        if(deck!=null) {
            MenuRow(Mark.CHECK,"View saved · ${deck.kept}","Files you chose to keep") { go("kept") }
            MenuRow(Mark.UNDO,"View Later · ${deck.later}","See when each file returns") { go("later") }
            MenuRow(Mark.BIN,"Review Bin · ${deck.bin.size} items · ${deck.bin.sumOf { it.bytes }.mb()}",
                "${deck.kept} kept · ${deck.later} later · ${deck.unavailable} unavailable") {go("bin")}
            HorizontalDivider()
        }
        val rows=folders
        if(failure) Text("Storage totals unavailable",color=quiet)
        else if(rows==null) LinearProgressIndicator()
        else Text("${rows.sumOf { it.bytes }.mb()} · ${rows.sumOf { it.count }} files in ${rows.size} folders before filters",
            color=quiet,fontSize=14.sp)
        Label("App color · ${tone.name}")
        ThemePicker(tone,selectTone)
        Label("Review controls")
        Text("Each right swipe hides that file for 48 hours, even after restarting the app.",color=quiet)
        deck?.nextReturn?.let { until ->
            val time=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT)
            Text("Next return · ${time.format(java.util.Date(until))}",color=highlight)
        }
        Text("Showing all Later items now or resetting Keep clears Undo history.",color=quiet)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(enabled=deck!=null && deck.later>0 && !state.busy,onClick={ GalleryStore.update(Deck::revisit);go("deck") }){Text("Show Later now")}
            TextButton(enabled=deck!=null && deck.kept>0 && !state.busy,onClick={ GalleryStore.update(Deck::resetKept);go("deck") }){Text("Reset Keep")}
        }
        HorizontalDivider()
        TextButton(onClick={go("practice")}){Text("Practice gestures")}
        HorizontalDivider()
        ProjectLinks()
    }
}

@Composable
private fun ProjectLinks() {
    val handler=LocalUriHandler.current
    var unavailable by remember { mutableStateOf<String?>(null) }
    fun open(url:String) {
        try { handler.openUri(url) }
        catch(_:IllegalArgumentException) { unavailable=url }
        catch(_:android.content.ActivityNotFoundException) { unavailable=url }
        catch(_:SecurityException) { unavailable=url }
    }
    Label("StorageFlick · v${BuildConfig.VERSION_NAME} installed")
    MenuRow(Mark.DECK,"GitHub repository","nishantprime/StorageFlick",external=true) {
        open(REPOSITORY)
    }
    MenuRow(Mark.INFO,"Latest release","View release notes and download the APK",external=true) {
        open("$REPOSITORY/releases/latest")
    }
    unavailable?.let { url ->
        AlertDialog(onDismissRequest={unavailable=null},title={Text("Couldn’t open link")},
            text={SelectionContainer { Text(url) }},
            confirmButton={TextButton(onClick={unavailable=null}) { Text("Done") }})
    }
}
