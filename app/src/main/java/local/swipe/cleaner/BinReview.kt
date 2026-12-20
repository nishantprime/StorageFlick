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
internal fun BinViewer(item: Media, busy: Boolean, checked: Boolean, close: () -> Unit) {
    var playing by remember(item.id) { mutableStateOf(false) }
    val zoom=remember(item.id) { PinchZoom() }
    BackHandler { if (playing) playing=false else close() }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        ScreenBar("Preview",close) {
            Checkbox(checked, { GalleryStore.update { it.toggle(item.id) } }, enabled=!busy,
                modifier=Modifier.semantics { contentDescription="Select file" })
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(androidx.compose.ui.graphics.RectangleShape).pinch(zoom),
            contentAlignment=Alignment.Center) {
            if (playing) Video(item, Modifier.matchParentSize(),zoom) { playing=false }
            else {
                Preview(item, Modifier.matchParentSize(), active=true,zoom=zoom)
                if (item.video && !zoom.holding) Box(Modifier.clickable(onClickLabel="Play video") { playing=true }) {
                    PlaybackSymbol(false)
                }
            }
        }
        Text(item.name,Modifier.padding(start=8.dp,top=8.dp),maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=Bold)
        Text(item.path.ifBlank { item.folder } + " · " + item.bytes.mb(), Modifier.padding(8.dp),
            maxLines=2, overflow=TextOverflow.Ellipsis, color=quiet)
        Button(onClick={ GalleryStore.update { it.restore(item.id) }; close() },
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
    val block = when {
        !BuildConfig.DEEP_SCAN -> "Read-only review build"
        direct -> directBlock(files)
        else -> deletionBlock(files)
    }
    var plan by remember(files) { mutableStateOf<DirectPlan?>(null) }
    var error by remember(files) { mutableStateOf<String?>(null) }
    var finalStep by remember(files) { mutableStateOf(false) }
    val size = files.sumOf { it.bytes }
    val count = if (files.size == 1) "1 file" else "%,d files".format(files.size)
    val total = "$count · ${size.mb()}"
    val warning = Color(0xFFFFAB9F)
    val session by GalleryStore.session.collectAsState()
    var confirmation by remember(files,session.revision) { mutableStateOf<DeleteConfirmation?>(null) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        ScreenBar("Review selection",back)
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp), verticalAlignment=Alignment.CenterVertically) {
            Text(total, color=highlight,fontWeight=Bold,modifier=Modifier.weight(1f))
            Text("%,d bytes".format(size),color=quiet,fontSize=12.sp)
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f),state=listState) {
            items(ordered, key={it.id}) { item ->
                val reason=problems[item.id]
                Row(Modifier.fillMaxWidth().clickable(enabled=reason==null) { open(item) }.padding(vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    if(reason==null) Preview(item, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)), small=true)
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
                    Text(item.bytes.mb(), fontSize=12.sp)
                }
            }
        }
        if(problems.isNotEmpty()) {
            Text("Unavailable files are listed first. Uncheck them to continue.",color=warning)
            Button(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={
                GalleryStore.update { it.copy(selected=it.selected-problems.keys) }
                back()
            }) { Text("Uncheck blocked files (${problems.size})") }
        }
        else if (block != null) Text(block, color=quiet, modifier=Modifier.padding(vertical=12.dp))
        else {
            error?.let { Text(it, color=warning) }
            HorizontalDivider()
            Text("Deleted files skip the trash.", color=quiet, fontSize=14.sp,modifier=Modifier.padding(top=12.dp))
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
            }, enabled=!busy, modifier=Modifier.fillMaxWidth().padding(top=6.dp).heightIn(min=50.dp)) {
                Text(if(busy) "Checking files…" else "Delete selected files…", color=warning)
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
internal fun DirectResults(results:List<FileResult>, close:()->Unit) {
    BackHandler(onBack=close)
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Deletion results", fontWeight=Bold, fontSize=24.sp)
        Text(Outcome.entries.joinToString(" · ") { kind ->
            "${results.count { it.outcome==kind }} ${kind.name.lowercase()}"
        }, color=highlight)
        LazyColumn(Modifier.weight(1f)) {
            items(results,key={it.item.id}) { result ->
                Text(result.item.relative,Modifier.padding(top=12.dp))
                Text(result.outcome.label,color=quiet)
            }
        }
        Button(onClick=close,modifier=Modifier.fillMaxWidth()) { Text("Back to Bin") }
    }
}
