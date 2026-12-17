package local.swipe.cleaner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
    BackHandler { if (playing) playing=false else close() }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        ScreenBar("Preview",close) {
            Checkbox(checked, { GalleryStore.update { it.toggle(item.id) } }, enabled=!busy,
                modifier=Modifier.semantics { contentDescription="Select file" })
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment=Alignment.Center) {
            if (playing) Video(item, Modifier.matchParentSize()) { playing=false }
            else {
                Preview(item, Modifier.matchParentSize(), active=true)
                if (item.video) Box(Modifier.clickable(onClickLabel="Play video") { playing=true }) {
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
internal fun SelectionReview(files: List<Media>, listState:LazyListState, busy: Boolean, back: () -> Unit,
                             open: (Media) -> Unit, submit: (DeleteConfirmation) -> Unit) {
    BackHandler(onBack=back)
    val direct = files.any { !it.galleryItem }
    val block = when {
        !BuildConfig.DEEP_SCAN -> "Read-only review build"
        direct -> directBlock(files)
        else -> deletionBlock(files)
    }
    var plan by remember(files) { mutableStateOf<DirectPlan?>(null) }
    var error by remember(files) { mutableStateOf<String?>(null) }
    var finalStep by remember(files) { mutableStateOf(false) }
    val size = files.sumOf { it.bytes }
    val total = (if (files.size == 1) "1 file" else "%,d files".format(files.size)) + " · %,d bytes".format(size)
    val warning = Color(0xFFFFAB9F)
    val session by GalleryStore.session.collectAsState()
    var confirmation by remember(files,session.revision) { mutableStateOf<DeleteConfirmation?>(null) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        ScreenBar("Review selection",back)
        Text(total, color=mint, modifier=Modifier.padding(bottom=8.dp))
        LazyColumn(Modifier.weight(1f),state=listState) {
            items(files, key={it.id}) { item ->
                Row(Modifier.fillMaxWidth().clickable { open(item) }.padding(vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Preview(item, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)), small=true)
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text(item.name)
                        Text(item.path.ifBlank { item.folder }, color=quiet, fontSize=12.sp)
                        Text(when {
                            item.galleryItem -> "Gallery"
                            item.sourceUri?.startsWith("file:")==true -> "Deep scan"
                            else -> "Selected folder"
                        }, color=mint, fontSize=12.sp)
                    }
                    Text(item.bytes.mb(), fontSize=12.sp)
                }
            }
        }
        if (block != null) Text(block, color=quiet, modifier=Modifier.padding(vertical=12.dp))
        else {
            error?.let { Text(it, color=warning) }
            Text("Two confirmations in StorageFlick. Permanent deletion skips trash.", color=warning)
            OutlinedButton(onClick={
                if(direct) GalleryStore.prepareDirect(files) { checked, message ->
                    plan=checked
                    confirmation=checked?.let { DeleteConfirmation(files) }
                    error=message
                    finalStep=false
                } else {
                    finalStep=false
                    confirmation=DeleteConfirmation(files)
                }
            }, enabled=!busy, modifier=Modifier.fillMaxWidth()) {
                Text(if(busy) "Checking files…" else "Review permanent deletion", color=warning)
            }
        }
    }
    confirmation?.let { approval ->
        key(approval,finalStep) {
            var acknowledged by remember { mutableStateOf(false) }
            AlertDialog(onDismissRequest={confirmation=null; plan=null},
                title={Text(if(finalStep) "2 of 2 · Delete now?" else "1 of 2 · Confirm selection")},
                text={Column {
                    Text(total + if(finalStep) "\n\nThis may delete the files immediately. You cannot undo it."
                        else "\n\nCheck the names and folders before continuing. Synced copies may be affected.")
                    if(finalStep) Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(acknowledged,{acknowledged=it})
                        Text("I understand this is permanent")
                    }
                }},
                dismissButton={TextButton(onClick={confirmation=null; plan=null}) { Text("Cancel") }},
                confirmButton={TextButton(enabled=!busy && (!finalStep || acknowledged),onClick={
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
                }) { Text(if(finalStep) "Delete permanently" else "Continue",color=warning) }}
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
        }, color=mint)
        LazyColumn(Modifier.weight(1f)) {
            items(results,key={it.item.id}) { result ->
                Text(result.item.relative,Modifier.padding(top=12.dp))
                Text(result.outcome.label,color=quiet)
            }
        }
        Button(onClick=close,modifier=Modifier.fillMaxWidth()) { Text("Back to Bin") }
    }
}
