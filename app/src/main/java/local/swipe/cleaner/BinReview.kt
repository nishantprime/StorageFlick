package local.swipe.cleaner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
internal fun BinViewer(item: Media, busy: Boolean, checked: Boolean?, close: () -> Unit) {
    var playing by remember(item.id) { mutableStateOf(false) }
    var details by remember(item.id) { mutableStateOf(false) }
    if(details) Details(item) { details=false }
    val zoom=remember(item.id) { PinchZoom() }
    BackHandler { if (playing) playing=false else close() }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        ScreenBar("Preview",close) {
            IconButton(onClick={details=true},modifier=Modifier.semantics { contentDescription="File details" }) { Glyph(Mark.INFO) }
            if(checked!=null) Checkbox(checked, { GalleryStore.update { it.toggle(item.id) } }, enabled=!busy,
                modifier=Modifier.semantics { contentDescription="Select file" })
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(androidx.compose.ui.graphics.RectangleShape).pinch(zoom),
            contentAlignment=Alignment.Center) {
            if (playing) Playback(item, Modifier.matchParentSize(),zoom) { playing=false }
            else {
                Preview(item, Modifier.matchParentSize(), active=true,zoom=zoom)
                if (item.playable && !zoom.holding) Box(Modifier.clickable(onClickLabel=item.playLabel) { playing=true }) {
                    PlaybackSymbol(false)
                }
            }
        }
        if(item.externalView) OpenDocument(item,!busy)
        Text(item.name,Modifier.padding(start=8.dp,top=8.dp),maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=Bold)
        Text(item.path.ifBlank { item.folder } + " · " + "%,d bytes".format(item.bytes), Modifier.padding(8.dp),
            maxLines=2, overflow=TextOverflow.Ellipsis, color=quiet)
        if(checked!=null) Button(onClick={ GalleryStore.update { it.restore(item.id) }; close() },
            modifier=Modifier.fillMaxWidth(), enabled=!busy) { Text("Return to deck") }
    }
}

@Composable
internal fun SelectionReview(files: List<Media>, listState:LazyListState, busy: Boolean,
                             problems:Map<String,String>, report:(Map<String,String>)->Unit, back: () -> Unit,
                             open: (Media) -> Unit, submit: (DeleteConfirmation) -> Unit) {
    BackHandler(onBack=back)
    val direct = files.any { !it.galleryItem }
    val ordered=remember(files,problems) { files.sortedBy { it.id !in problems } }
    LaunchedEffect(problems) { if(problems.isNotEmpty()) listState.scrollToItem(0) }
    val block = remember(files) { when {
        !BuildConfig.DEEP_SCAN -> "Read-only review build"
        direct -> directBlock(files)
        else -> deletionBlock(files)
    } }
    var plan by remember(files) { mutableStateOf<DirectPlan?>(null) }
    var error by remember(files) { mutableStateOf<String?>(null) }
    LaunchedEffect(error) { if(error!=null) listState.scrollToItem(0) }
    ErrorToast(error ?: when {
        LINKED_FILE in problems.values -> "This file has multiple names. Open its folder to manage it."
        problems.isNotEmpty() -> "Some files can’t be deleted. See the reasons below."
        else -> block
    })
    var finalStep by remember(files) { mutableStateOf(false) }
    val size = files.sumOf { it.bytes }
    val sizeWarning=remember(files) { repeatedSize(files) }
    val count = if (files.size == 1) "1 file" else "%,d files".format(files.size)
    val total = "$count · ${size.mb()}"
    val warning = Color(0xFFFFAB9F)
    val session by GalleryStore.session.collectAsState()
    var confirmation by remember(files,session.revision) { mutableStateOf<DeleteConfirmation?>(null) }
    val allowed=problems.isEmpty() && block==null
    // The activity has already applied safe drawing insets. Measure the action
    // before the list, even in landscape or with enlarged fonts.
    Scaffold(containerColor=Color.Transparent,contentColor=LocalContentColor.current,
        contentWindowInsets=WindowInsets(0,0,0,0),
        bottomBar={
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)) {
                HorizontalDivider()
                OutlinedButton(onClick={
                if(direct) GalleryStore.prepareDirect(files) { checked, failures ->
                    plan=checked
                    confirmation=checked?.let { DeleteConfirmation(files) }
                    report(failures)
                    error=if(checked==null && failures.isEmpty()) "Selection changed. Return to the Bin and review again." else null
                    finalStep=false
                } else {
                    finalStep=false
                    confirmation=DeleteConfirmation(files)
                }
                }, enabled=!busy && allowed, modifier=Modifier.fillMaxWidth().padding(top=6.dp).heightIn(min=50.dp)) {
                    Text(when {
                        busy -> "Checking files…"
                        !allowed -> "Delete unavailable"
                        else -> "Delete selected files…"
                    },color=if(allowed) warning else quiet)
                }
            }
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal=16.dp),state=listState) {
            item {
                ScreenBar("Review selection",back,!busy)
                Text(total,color=highlight,fontWeight=Bold)
                Text("%,d bytes".format(size),color=quiet,fontSize=12.sp)
                sizeWarning?.let { Text(it,color=warning,fontSize=13.sp,modifier=Modifier.padding(vertical=8.dp)) }
                if(problems.isNotEmpty()) {
                    Text("Blocked files are listed first. Uncheck them to continue.",color=warning)
                    Button(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={
                        GalleryStore.update { it.copy(selected=it.selected-problems.keys) }
                        back()
                    }) { Text("Uncheck blocked files (${problems.size})") }
                } else if(block!=null) Text(block,color=warning)
                else Text("Deleted files skip the trash.",color=quiet,fontSize=14.sp)
                error?.let { Text(it,color=warning) }
                HorizontalDivider(Modifier.padding(top=8.dp))
            }
            items(ordered, key={it.id}) { item ->
                val reason=problems[item.id]
                Row(Modifier.fillMaxWidth().clickable(enabled=!busy && previewAllowed(reason)) { open(item) }.padding(vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    if(previewAllowed(reason)) Preview(item, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)), small=true)
                    else Box(Modifier.size(56.dp),contentAlignment=Alignment.Center) { Glyph(Mark.INFO,warning) }
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text(item.name)
                        if(reason!=null) Text(reason,color=warning,fontWeight=Bold,fontSize=13.sp)
                        Text(item.path.ifBlank { item.folder }, color=quiet, fontSize=12.sp,
                            lineHeight=16.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(when {
                            item.galleryItem -> "Gallery"
                            item.sourceUri?.startsWith("file:")==true -> "Deep scan"
                            else -> "Selected folder"
                        }, color=highlight, fontSize=12.sp)
                    }
                    Text("%,d B".format(item.bytes), fontSize=12.sp)
                }
                if(reason==LINKED_FILE) {
                    Text("To manage it yourself, open the folder and check the filename before deleting.",color=quiet,fontSize=13.sp)
                    FolderActions(item,!busy)
                    HorizontalDivider()
                }
            }
        }
    }
    confirmation?.takeIf { problems.isEmpty() && block==null }?.let { approval ->
        key(approval,finalStep) {
            var acknowledged by remember { mutableStateOf(false) }
            AlertDialog(onDismissRequest={confirmation=null; plan=null},
                title={Text(if(finalStep) "Delete $count permanently?" else "Check your selection")},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(total,color=if(finalStep) warning else highlight,fontWeight=Bold,fontSize=17.sp)
                    if(!finalStep) {
                        for(item in files.take(3)) Text(item.name,maxLines=2,overflow=TextOverflow.Ellipsis)
                        if(files.size>3) Text("And ${files.size-3} more",color=quiet)
                        Text("Only the selected files will be deleted. Synced copies may also be affected.",color=quiet)
                    } else {
                        Text("Files deleted here won’t go to the trash.")
                        Row(Modifier.fillMaxWidth().toggleable(value=acknowledged,role=Role.Checkbox,
                            onValueChange={acknowledged=it}).heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(acknowledged,null)
                            Text("I understand this can’t be undone.",Modifier.padding(start=10.dp))
                        }
                    }
                }},
                dismissButton={TextButton(onClick={confirmation=null; plan=null}) { Text("Cancel") }},
                confirmButton={Button(enabled=!busy && (!finalStep || acknowledged),
                    colors=ButtonDefaults.buttonColors(containerColor=if(finalStep) warning else highlight,contentColor=ink),onClick={
                    if(!finalStep) {
                        approval.advance()
                        finalStep=true
                    } else if(approval.approve(acknowledged)) {
                        confirmation=null
                        if(direct) {
                            val checked=checkNotNull(plan)
                            back()
                            GalleryStore.submitDirect(checked,approval)
                        } else submit(approval)
                    }
                }) { Text(if(finalStep) "Delete permanently" else "Continue") }}
            )
        }
    }
}

@Composable
internal fun UnavailableBin(deck:Deck,busy:Boolean) {
    var show by remember { mutableStateOf(false) }
    TextButton(enabled=!busy,onClick={show=true}) {
        Text("${deck.unavailable} unavailable · Check folders")
    }
    if(!show) return
    val ids=remember(deck) { deck.unavailableIds() }
    var rows by remember(ids) { mutableStateOf<List<FileResult>?>(null) }
    LaunchedEffect(ids) {
        rows=try { GalleryStore.checkUnavailable(ids) }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) { emptyList() }
    }
    val absent=rows.orEmpty().filter { it.outcome==Outcome.REMOVED }.map { it.item.id }.toSet()
    AlertDialog(onDismissRequest={show=false},title={Text("Unavailable Bin entries")},text={
        val checked=rows
        if(checked==null) Text("Checking selected folders…")
        else LazyColumn(Modifier.heightIn(max=420.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            item {
                val listed=checked.count { it.outcome==Outcome.PRESENT }
                Text("${absent.size} missing · $listed still listed · ${ids.size-absent.size-listed} unknown")
                Text("A missing name can mean a file moved or was deleted. Only connected selected folders with saved paths can be checked. Clearing missing entries only removes Bin references. It won’t delete files.",color=quiet)
            }
            items(checked) { result ->
                HorizontalDivider()
                Text(result.item.relative)
                Text(when(result.outcome) {
                    Outcome.REMOVED -> "Missing from folder"
                    Outcome.PRESENT -> "Name still listed. Check the file or rescan the folder."
                    else -> "Couldn’t check this folder"
                },color=quiet)
                FolderActions(result.item)
            }
        }
    },confirmButton={
        if(absent.isNotEmpty()) TextButton(enabled=!busy,onClick={
            show=false
            GalleryStore.update { it.dismissMissing(absent) }
        }) { Text("Clear missing entries (${absent.size})") }
    },dismissButton={TextButton(onClick={show=false}) { Text("Close") }})
}

@Composable
internal fun DeletionResults(results:List<FileResult>, close:()->Unit) {
    BackHandler(onBack=close)
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("StorageFlick report", fontWeight=Bold, fontSize=24.sp)
        val gallery=results.firstOrNull()?.item?.galleryItem==true
        Text(if(gallery) "Checked against Android’s gallery after the request. Missing entries don’t prove data was erased."
            else "StorageFlick checked each selected location after requesting deletion.",color=quiet)
        Text(Outcome.entries.filter { kind -> results.any { it.outcome==kind } }.joinToString(" · ") { kind ->
            "${results.count { it.outcome==kind }} ${kind.name.lowercase()}"
        }, color=highlight)
        LazyColumn(Modifier.weight(1f)) {
            items(results,key={it.item.id}) { result ->
                Text(result.item.relative,Modifier.padding(top=12.dp))
                Text(if(gallery && result.outcome==Outcome.REMOVED) "No longer listed in Gallery" else result.outcome.label,color=quiet)
                Text("%,d bytes".format(result.item.bytes),fontSize=12.sp,color=quiet)
                if(result.outcome!=Outcome.REMOVED && !gallery) FolderActions(result.item)
            }
        }
        Button(onClick=close,modifier=Modifier.fillMaxWidth()) { Text("Back to Bin") }
    }
}
