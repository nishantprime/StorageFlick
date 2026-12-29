package local.swipe.cleaner

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.style.TextOverflow
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch

private val coral = Color(0xFFFFA69A)
private val lilac = Color(0xFFC8BEFF)
private val shape = RoundedCornerShape(26.dp)
internal fun Long.mb() = when {
    this >= 1_000_000_000L -> "%.2f GB".format(this/1_000_000_000.0)
    this >= 1_000_000 -> "%.1f MB".format(this/1_000_000.0)
    this >= 1000 -> "%.1f KB".format(this/1000.0)
    else -> "$this B"
}
private val Choice.accent: Color @Composable get() = when (this) {
    Choice.BIN -> coral
    Choice.KEEP -> highlight
    Choice.LATER -> lilac
}
private val Choice.title get() = when (this) {
    Choice.BIN -> "Bin"
    Choice.KEEP -> "Keep"
    Choice.LATER -> "Later"
}

class MainActivity : ComponentActivity() {
    private var requestToken: String? = null
    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        GalleryStore.deletionResult(requestToken, it.resultCode == RESULT_OK)
        requestToken = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("deleteToken", requestToken)
        super.onSaveInstanceState(outState)
    }
    private val frameListener=android.view.Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        if(Performance.swiping) Performance.sample("Swipe frame",frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION))
    }
    internal var openingDocument=false
    override fun onStop() {
        GalleryStore.clearStoppedFrame()
        super.onStop()
    }
    override fun onResume() {
        openingDocument=false
        super.onResume()
        window.addOnFrameMetricsAvailableListener(frameListener,android.os.Handler(mainLooper))
        GalleryStore.resume(this)
    }

    override fun onPause() {
        window.removeOnFrameMetricsAvailableListener(frameListener)
        GalleryStore.pause(keepFrame=openingDocument)
        openingDocument=false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestToken = savedInstanceState?.getString("deleteToken")
        enableEdgeToEdge()
        setContent {
            StorageFlickTheme { tone,selectTone ->
                val state by GalleryStore.session.collectAsState()
                ErrorToast(state.error)
                val deck = state.deck
                val app=this@MainActivity
                var mode by remember { mutableStateOf(app.browseMode()) }
                var page by rememberSaveable { mutableStateOf(if(mode==Mode.INTRO) "welcome" else "deck") }
                var asked by rememberSaveable { mutableStateOf(false) }
                var reconnect by rememberSaveable { mutableStateOf<String?>(null) }
                val folderLauncher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                    if(result.resultCode==RESULT_OK) result.data?.let { data ->
                        data.data?.let {
                            GalleryStore.selected(it,data.flags,reconnect)
                        }
                    }
                    reconnect=null
                }
                val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    asked=true
                    GalleryStore.resume(app)
                }
                val request = { launcher.launch(requestedPermissions()) }
                val settings = {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package",packageName,null)))
                }
                val pick: (ScanRoot?)->Unit = { root ->
                    reconnect=root?.key
                    folderLauncher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(folderFlags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        if(root!=null) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                            android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:"+root.path))
                    })
                }
                val go: (String)->Unit={page=it}
                val choose: (Mode)->Unit={ next ->
                    GalleryStore.switchTo(app,next)
                    mode=next
                    page=when(next) {
                        Mode.INTRO -> "welcome"
                        Mode.DEEP,Mode.FOLDERS,Mode.GALLERY -> "access"
                        else -> "deck"
                    }

                }
                val back={ GalleryStore.refreshExpired(); page="deck" }
                Surface(Modifier.fillMaxSize(), color=ink, contentColor=Color.White) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment=Alignment.Center) {
                        when {
                            page=="welcome" -> Introduction(go)
                            page=="practice" -> Practice(true,go)
                            page=="access" ->
                                StorageAccess(mode,choose,go,pick,request,settings,asked)
                            page=="dashboard" && state.access!=null -> Dashboard(state,mode,go,tone,selectTone)
                            mode==Mode.DEMO -> Practice(false,go)
                            mode==Mode.INTRO -> Introduction(go)
                            state.error!=null -> Column(Modifier.padding(28.dp)) {
                                Text(state.error.orEmpty())
                                Button(onClick={GalleryStore.resume(app)}) {Text("Refresh")}
                                TextButton(onClick={page="access"}){Text("Storage access")}
                            }
                            state.inactive -> Unit
                            state.access==null -> StorageAccess(mode,choose,go,pick,request,settings,asked)
                            deck==null -> CircularProgressIndicator()
                            page=="kept" || page=="later" -> SavedFiles(deck,state.busy,
                                if(page=="kept") Choice.KEEP else Choice.LATER) { go("dashboard") }
                            page=="bin" -> {
                                BackHandler { back() }
                                Bin(deck,state.busy,back) { items, approval ->
                                    GalleryStore.requestDeletion(items,approval) { token, sender ->
                                        if (page != "bin" || requestToken != null ||
                                            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) false
                                        else {
                                            requestToken = token
                                            try {
                                                deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
                                                true
                                            } catch (e: Exception) {
                                                requestToken = null
                                                throw e
                                            }
                                        }
                                    }
                                }
                            }
                            else -> Review(deck,state,{page="access"},{page="dashboard"}) { page="bin" }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Review(deck: Deck, state: Session, request: ()->Unit, dashboard:()->Unit, openBin: () -> Unit) {
    val busy=state.busy
    var filtering by rememberSaveable { mutableStateOf(false) }
    if(filtering) {
        FilterScreen(deck.filters) { filtering=false }
        return
    }
    var moving by remember { mutableStateOf(false) }
    val top = deck.remaining.firstOrNull()
    val enabled = !busy && !moving
    val compact=compactWindow()
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp,vertical=if(compact) 0.dp else 6.dp)) {
        DeckHeader(deck,state.access.orEmpty(),enabled,compact,{filtering=true},openBin,dashboard)
        deck.goalProgress?.let { progress ->
            Row(Modifier.fillMaxWidth().clickable(enabled=enabled,role=Role.Button,onClick=openBin)
                .heightIn(min=40.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(if(progress.reached) "Goal queued · Review Bin" else "${progress.queued.mb()} of ${progress.target.mb()} queued",
                    color=highlight,fontSize=13.sp,fontWeight=Bold)
                LinearProgressIndicator(progress={progress.fraction},modifier=Modifier.weight(1f).padding(horizontal=12.dp),
                    color=highlight,trackColor=surface)
                Glyph(Mark.NEXT,highlight,16.dp)
            }
        }
        Spacer(Modifier.height(if(compact) 2.dp else 6.dp))
        if (top == null) {
            val scan by GalleryStore.sourceStatus.collectAsState()
            val index by GalleryStore.indexStatus.collectAsState()
            val updating=scan.running || index.running
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                if(state.more) CircularProgressIndicator() else {
                    Text(when {
                        updating -> "Looking for media…"
                        deck.filters.restricted -> "No matches left"
                        deck.later>0 -> "Caught up for now"
                        else -> "No more cards"
                    },fontSize=27.sp,fontWeight=Bold)
                    if(updating) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=12.dp))
                        Text(if(scan.running) "${scan.files} files found. New cards appear when the scan finishes."
                            else "Updating your gallery…",color=quiet)
                    }
                    if(deck.filters.restricted) {
                        Text(deck.filters.summary,color=quiet)
                        if(!updating && deck.filters.kind.scanType!=null) Text("Scan again in Storage access to find new files.",color=quiet)
                        Row {
                            TextButton(enabled=enabled,onClick={filtering=true}) { Text("Edit filters") }
                            TextButton(enabled=enabled,onClick={GalleryStore.applyFilters(Filters(order=deck.filters.order))}) { Text("Clear filters") }
                        }
                    } else if(!updating) {
                        val next=deck.nextReturn
                        if(next!=null) {
                            val fmt=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT)
                            Text("Next Later item · ${fmt.format(java.util.Date(next))}",color=quiet)
                        } else Text(if(state.access=="Folders" || state.access=="Deep scan")
                            "Scan again in Storage access to find new files." else "No other accessible items to review.",color=quiet)
                    }
                    TextButton(onClick=request) { Text("Storage access") }
                }
                Spacer(Modifier.height(20.dp))
                Button(onClick=openBin,enabled=enabled){ Text("Review Bin (${deck.binCount})") }
                if (deck.later>0) TextButton(onClick={GalleryStore.update(Deck::revisit)},enabled=enabled) {
                            Text("Show Later now (${deck.later})")
                }
                if (deck.kept>0) TextButton(onClick=dashboard,enabled=enabled) { Text("Manage kept items") }
            }
        } else {
            SwipeArea(deck.remaining.take(3),busy,Modifier.weight(1f)) { moving = it }
        }
    }
}

@Composable
internal fun SwipeArea(cards: List<Media>, busy: Boolean, modifier: Modifier, demo: ((Choice)->Unit)?=null, lock: (Boolean)->Unit) {
    val item = cards.first()
    val zoom=remember(item.id) { PinchZoom() }
    val compact=compactWindow()
    val haptics=LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var playing by remember(item.id) { mutableStateOf(false) }
    var details by remember(item.id) { mutableStateOf(false) }
    if(details) Details(item){details=false}
    BackHandler(enabled=playing) { playing=false }
    val controlsHeight = with(LocalDensity.current) { 116.dp.toPx() }
    var delta by remember(item.id) { mutableStateOf(Offset.Zero) }
    var settling by remember(item.id) { mutableStateOf(false) }
    var dragging by remember(item.id) { mutableStateOf(false) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val illustration=demo!=null && !item.video
    var status by remember(item.id) { mutableStateOf(if(illustration) PreviewStatus.READY else PreviewStatus.LOADING) }
    LaunchedEffect(status,item.id) {
        if(status==PreviewStatus.READY) Performance.firstCard()
    }
    DisposableEffect(dragging || settling) {
        Performance.swiping=dragging || settling
        onDispose { Performance.swiping=false }
    }
    var slow by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(busy,item.id) {
        slow=false
        if(busy) { kotlinx.coroutines.delay(550); slow=true }
    }
    val limit = with(LocalDensity.current) { 76.dp.toPx() }.coerceAtMost(bounds.width*.28f).coerceAtLeast(1f)
    val hint = direction(delta.x,delta.y,limit)?.takeIf { status.allows(it,item.video) }
    LaunchedEffect(hint) {
        if(hint!=null && dragging) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val currentBusy by rememberUpdatedState(busy)
    val currentLimit by rememberUpdatedState(limit)
    DisposableEffect(item.id) { onDispose { lock(false) } }
    fun finish(request: Choice?) {
        if (settling) return
        val choice=request?.takeIf { !currentBusy && status.allows(it,item.video) }
        dragging=false
        if(choice!=null) playing=false
        settling=true
        lock(true)
        val slide=scope.launch {
            val start = delta
            val end = when (choice) {
                Choice.BIN -> Offset(-bounds.width*1.35f,start.y)
                Choice.LATER -> Offset(bounds.width*1.35f,start.y)
                Choice.KEEP -> Offset(start.x,-bounds.height*1.4f)
                null -> Offset.Zero
            }
            animate(0f,1f,animationSpec=tween(if(choice==null) 160 else 220)) { t,_ ->
                delta=start+(end-start)*t
            }
            if (choice==null) { lock(false); settling=false } else demo?.invoke(choice)
        }
        if (choice!=null && demo==null && !GalleryStore.decide(item,choice,slide)) {
            slide.cancel()
            delta=Offset.Zero
            settling=false
            lock(false)
        }
    }
    Box(modifier.fillMaxWidth().onSizeChanged { bounds=it }.clip(RectangleShape).pinch(zoom) {
        if(dragging) {
            dragging=false
            delta=Offset.Zero
            lock(false)
        }
    }) {
        // Keep the same composable, image and pending decode as a card moves to the front.
        cards.forEachIndexed { index, card ->
            key(card.id) {
                val front=index==0
                val gesture=if (!front) Modifier.clearAndSetSemantics {} else Modifier.pointerInput(card.id) {
                    detectDragGestures(
                        onDragStart={ start ->
                            if(!zoom.holding && !settling && !currentBusy && status!=PreviewStatus.LOADING &&
                                (!playing || start.y < size.height-controlsHeight)) {
                                dragging=true; lock(true)
                            }
                        },
                        onDragCancel={if(dragging) finish(null)},
                        onDragEnd={if(dragging) finish(direction(delta.x,delta.y,currentLimit))},
                        onDrag={ change,amount -> if(dragging) { change.consume(); delta+=amount } }
                    )
                }
                Box(Modifier.matchParentSize().zIndex(-index.toFloat()).graphicsLayer {
                    val k=if(front) 1f else .955f + .045f*(delta.getDistance()/limit).coerceAtMost(1f)
                    scaleX=k
                    scaleY=k
                    translationX=if(front) delta.x else 0f
                    translationY=if(front) delta.y else 0f
                    rotationZ=if(front) delta.x/size.width.coerceAtLeast(1f)*11f else 0f
                    alpha=if(index<2) 1f else 0f
                }.clip(shape).then(gesture)) cardContent@{
                    if(demo!=null && !card.video) SampleArt(card.row.toInt(),Modifier.matchParentSize().zoomLayer(if(front) zoom else null)) else Preview(card,Modifier.matchParentSize(),active=front && !dragging && !settling && !playing,
                        zoom=if(front && !playing) zoom else null,
                        report=if(front) { value -> status=value } else null)
                    if(!front || (!playing && !zoom.holding)) Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to Color.Black.copy(.45f),.25f to Color.Transparent,.7f to Color.Transparent,1f to Color.Black.copy(.78f))))
                    if (!front) return@cardContent
                    if (playing) Playback(item,Modifier.matchParentSize(),zoom) {playing=false}
                    else if(!zoom.holding) {
                        Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).padding(end=6.dp)) { Pill(item.folder.ifBlank { "Storage" }) }
                            Pill(item.bytes.mb())
                            if(demo==null) IconButton(onClick={details=true},modifier=Modifier.padding(start=4.dp)
                                .semantics { contentDescription="File details" }) {
                                Box(Modifier.background(Color.Black.copy(.6f),CircleShape).padding(7.dp)) {
                                    Glyph(Mark.INFO,Color.White,19.dp)
                                }
                            }
                        }
                        Column(Modifier.align(Alignment.BottomStart).padding(horizontal=16.dp,vertical=if(compact) 6.dp else 16.dp)) {
                            if(item.externalView) OpenDocument(item,!busy && !dragging && !settling)
                            Text(when {
                                item.animationClip -> "WHATSAPP GIF   ·   MP4"
                                item.video -> if(item.duration>0) "VIDEO   ·   "+durationText(item.duration) else "VIDEO"
                                item.audio -> item.formatLabel+"   ·   AUDIO"
                                item.archive -> item.formatLabel+"   ·   ARCHIVE"
                                item.apk -> "ANDROID INSTALLER"
                                item.textFile -> item.formatLabel+"   ·   PREVIEW"
                                item.gif -> "GIF"
                                item.pdf -> if(status==PreviewStatus.READY) "PDF   ·   PAGE 1" else "PDF"
                                else -> "PHOTO" },letterSpacing=1.sp,fontSize=12.sp,color=highlight,fontWeight=Bold)
                            Text(item.name,fontSize=if(compact) 14.sp else 17.sp,fontWeight=Bold,maxLines=if(compact) 1 else 2,overflow=TextOverflow.Ellipsis)
                        }
                        if(item.playable) Box(Modifier.align(Alignment.Center).clip(CircleShape)
                            .clickable(role=Role.Button,onClickLabel=item.playLabel) {playing=true}
                            .semantics { contentDescription=item.playLabel }) {
                            PlaybackSymbol(false)
                        }
                    }
                    if(hint!=null) Text(hint.title,Modifier.align(Alignment.Center).background(hint.accent,CircleShape)
                        .padding(horizontal=27.dp,vertical=12.dp),fontSize=24.sp,fontWeight=Bold,color=ink)
                }
            }
        }
    }
    Spacer(Modifier.height(if(compact) 6.dp else 14.dp))
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        for (choice in listOf(Choice.BIN,Choice.KEEP,Choice.LATER)) {
            val background=if(choice==Choice.KEEP) MaterialTheme.colorScheme.primaryContainer else choice.accent.copy(alpha=.12f).compositeOver(ink)
            val foreground=if(choice==Choice.KEEP) MaterialTheme.colorScheme.onPrimaryContainer else choice.accent
            val blocked=slow || (status==PreviewStatus.UNAVAILABLE && !status.allows(choice,item.video))
            Button(onClick={if (!dragging && !settling) finish(choice)},
                enabled=!busy && !zoom.holding && !dragging && !settling && status.allows(choice,item.video),
                modifier=Modifier.weight(1f).heightIn(min=if(compact) 48.dp else 56.dp),shape=RoundedCornerShape(18.dp),
                contentPadding=PaddingValues(4.dp),colors=ButtonDefaults.buttonColors(
                    containerColor=background,contentColor=foreground,
                    disabledContainerColor=if(blocked) surface else background,
                    disabledContentColor=if(blocked) quiet else foreground)) {
                Box(Modifier.graphicsLayer {
                    rotationZ=when(choice) {Choice.BIN->0f;Choice.KEEP->90f;Choice.LATER->180f}
                }) { Glyph(Mark.BACK,size=18.dp) }
                Text(" ${choice.title}",fontSize=15.sp,fontWeight=Bold,maxLines=1)
            }
        }
    }
    if(!compact || slow || status==PreviewStatus.UNAVAILABLE) Box(Modifier.fillMaxWidth().padding(vertical=8.dp),contentAlignment=Alignment.Center) {
        Text(when {
            illustration -> "Practice cards · No files accessed"
            slow -> "Saving your choice…"
            status==PreviewStatus.UNAVAILABLE && item.document -> "Open the file to inspect it, or choose Later"
            status==PreviewStatus.UNAVAILABLE && item.video -> "No thumbnail · Play or swipe to review"
            status==PreviewStatus.UNAVAILABLE -> "Preview unavailable · Choose Later to skip"
            item.apk -> "Removing an APK won’t uninstall the app"
            item.archive -> "Open in another app to check the contents"
            item.audio -> if(playing) "Tap to pause or resume" else "Tap play to listen"
            else -> "Pinch to zoom  ·  Later hides for 48h"
        },fontSize=12.sp,color=quiet)
    }
}

@Composable
private fun Pill(text: String) {
    Text(text,Modifier.background(Color.Black.copy(.52f),CircleShape).padding(horizontal=11.dp,vertical=6.dp),
        fontSize=12.sp,fontWeight=Bold,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
}
@Composable
private fun Bin(deck: Deck, busy: Boolean, back: ()->Unit, submit: (List<Media>,DeleteConfirmation)->Unit) {
    val gridState=rememberLazyGridState()
    val listState=key(deck.checked) { androidx.compose.foundation.lazy.rememberLazyListState() }
    var preview by remember(deck.checked) { mutableStateOf(false) }
    var problems by remember(deck.checked) { mutableStateOf(emptyMap<String,String>()) }
    var focused by remember { mutableStateOf<Media?>(null) }
    val notice by GalleryStore.notice.collectAsState()
    ErrorToast(notice?.takeUnless { busy })
    val progress by GalleryStore.directProgress.collectAsState()
    if(progress!=null) {
        BackHandler {}
        Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=Arrangement.Center,
            horizontalAlignment=Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(progress.orEmpty(),Modifier.padding(top=16.dp),fontWeight=Bold)
            Text("Keep StorageFlick open until the report appears.",color=quiet)
        }
        return
    }
    val results by GalleryStore.results.collectAsState()
    if(results.isNotEmpty()) {
        DeletionResults(results) { GalleryStore.results.value=emptyList() }
        return
    }
    BackHandler(enabled=busy) {}
    val item = focused?.takeIf { it in deck.bin }
    if (item != null) {
        BinViewer(item, busy, item.id in deck.selected) { focused = null }
        return
    }
    if (preview) {
        SelectionReview(deck.checked, listState, busy, problems, {problems=it}, { preview=false }, { focused=it }) {
            preview=false
            submit(deck.checked,it)
        }
        return
    }
    val count=deck.checked.size
    val galleryCount=deck.checked.count { it.galleryItem }
    val mixed=BuildConfig.DEEP_SCAN && galleryCount in 1 until count
    val summary="$count selected  ·  ${deck.checked.sumOf { it.bytes }.mb()}"
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp,vertical=8.dp)) {
        ScreenBar("Review Bin",back,!busy) {
            if(deck.bin.isNotEmpty()) Text(deck.bin.sumOf { it.bytes }.mb(),color=quiet,fontSize=14.sp)
        }
        notice?.let { message ->
            TextButton(onClick={GalleryStore.notice.value=null}) { Text("$message  ·  Dismiss") }
        }
        if(deck.unavailable>0) UnavailableBin(deck,busy)
        if (deck.bin.isEmpty()) {
            Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                Glyph(Mark.BIN,highlight,46.dp)
                Spacer(Modifier.height(16.dp))
                Text(if(deck.unavailable>0) "No accessible files" else "Your Bin is empty",fontWeight=Bold,fontSize=24.sp)
                Text(if(deck.unavailable>0) "Files may have been deleted, moved or changed, or access may have expired." else "Swipe left to review a file here.",color=quiet)
                Button(onClick=back,modifier=Modifier.padding(top=20.dp)){Text("Back to deck")}
            }
        } else {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(summary,Modifier.weight(1f),fontWeight=Bold)
                TextButton(onClick={GalleryStore.update(Deck::selectAll)},enabled=!busy) {
                    Text(if(count==deck.bin.size) "Deselect all" else "Select all")
                }
            }
            if(mixed) {
                Text("Review gallery files and scanned files separately.",color=quiet,fontSize=13.sp)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(enabled=!busy,onClick={GalleryStore.update {it.narrowSelection(true)}}) { Text("Gallery only ($galleryCount)") }
                    TextButton(enabled=!busy,onClick={GalleryStore.update {it.narrowSelection(false)}}) { Text("Other files only (${count-galleryCount})") }
                }
            }
            LazyVerticalGrid(GridCells.Adaptive(100.dp),Modifier.weight(1f),state=gridState,
                verticalArrangement=Arrangement.spacedBy(7.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                items(deck.bin,key={it.id}) { item ->
                    val checked=item.id in deck.selected
                    val corner=RoundedCornerShape(15.dp)
                    Box(Modifier.aspectRatio(1f).clip(corner).border(if(checked) 3.dp else 0.dp,
                        if(checked) highlight else Color.Transparent,corner)
                        .clickable(enabled=!busy,onClickLabel="Preview ${item.name}") { focused=item }) {
                        Preview(item,Modifier.matchParentSize(),small=true)
                        if(checked) Box(Modifier.matchParentSize().background(highlight.copy(.12f)))
                        if(item.video) Box(Modifier.align(Alignment.TopStart).padding(4.dp)) {
                            Pill(if(item.duration>0) durationText(item.duration) else "Video")
                        }
                        Checkbox(checked,onCheckedChange={GalleryStore.update {it.toggle(item.id)}},enabled=!busy,
                            modifier=Modifier.align(Alignment.TopEnd).semantics { contentDescription="Select ${item.name}" }
                                .background(ink.copy(.55f),RoundedCornerShape(5.dp)))
                        Box(Modifier.align(Alignment.BottomStart).padding(6.dp)){ Pill(item.bytes.mb()) }
                    }
                }
            }
            TextButton(onClick={GalleryStore.update(Deck::restoreUnchecked)},modifier=Modifier.fillMaxWidth(),
                enabled=!busy && count<deck.bin.size) { Text("Return unchecked to deck (${deck.bin.size-count})") }
            Button(onClick={GalleryStore.checkPreview(deck){problems=it; preview=true}},enabled=!busy && count>0,
                modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) { Text(if(busy) "Checking files…" else "Preview selection ($count)") }
            if(!compactWindow())
                Text(if(count==0) "Tap to preview · Use checkboxes to select" else "Previewing your selection keeps files in place",
                    Modifier.align(Alignment.CenterHorizontally).padding(vertical=8.dp),fontSize=12.sp,color=quiet)
        }
    }
}
@Composable
internal fun Details(item: Media, dismiss: ()->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val times by produceState<FileTimes?>(null,item.id) {
        value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            readFileTimes(context.contentResolver,item)
        }
    }
    AlertDialog(onDismissRequest=dismiss,title={Text("File details")},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val date=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.LONG)
            fun format(ms:Long)=date.format(java.util.Date(ms))
            val entries=mutableListOf("Name" to item.name,"Folder" to item.path.ifBlank {item.folder},
                "Size" to detailBytes(item.bytes),"Format" to item.mime)
            val info=times
            if(info==null) entries.add("File times" to "Checking…")
            else for((label,ms) in info.rows()) {
                entries.add(label to (ms?.let(::format) ?: "Unavailable"))
            }
            if(item.galleryItem) fileTimeMillis(item.added)?.let { entries.add("Added to gallery" to format(it)) }
            if(!item.document && !item.template) {
                val capture=item.taken.takeIf { it>0 }?.let(::format) ?: info?.taken
                if(capture!=null) entries.add("Taken" to capture)
                if(item.width>0 && item.height>0) entries.add("Resolution" to "${item.width} × ${item.height}")
            }
            if(item.video && item.duration>0) entries.add("Duration" to durationText(item.duration))
            for ((label,value) in entries) {
                Text(label,color=highlight,fontWeight=Bold,fontSize=12.sp)
                Text(value,Modifier.padding(bottom=10.dp))
            }
            if(info?.accessed!=null) Text("Android may delay access updates. Previews can also count as access.",
                color=quiet,fontSize=12.sp)
            FolderActions(item)
        }
    },confirmButton={TextButton(onClick=dismiss){Text("Done")}})
}
