package local.swipe.cleaner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

@Composable
private fun Option(label: String, selected: Boolean, modifier: Modifier, choose: ()->Unit) {
    FilterChip(selected=selected,onClick=choose,modifier=modifier.heightIn(min=46.dp),
        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=highlight,selectedLabelColor=ink),
        shape=RoundedCornerShape(14.dp),label={Text(label,fontWeight=if(selected) Bold else null)},
        trailingIcon=if(selected) {{ Glyph(Mark.CHECK,ink,15.dp) }} else null)
}

@Composable
private fun Heading(label: String) {
    Text(label,Modifier.padding(top=16.dp,bottom=6.dp),color=quiet,fontSize=14.sp,fontWeight=Bold)
}

@Composable
fun FilterScreen(initial: Filters, close: ()->Unit) {
    var draft by remember { mutableStateOf(initial) }
    var minimum by remember { mutableStateOf(initial.minimumMb.takeIf { it>0 }?.toString().orEmpty()) }
    var picking by remember { mutableStateOf(false) }
    val scroll=rememberScrollState()
    if(picking) {
        FolderPicker(draft.paths,draft.kind.scanType,{ picking=false }) { paths ->
            draft=draft.copy(paths=paths)
            picking=false
        }
        return
    }
    BackHandler { close() }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal=20.dp,vertical=8.dp)) {
        ScreenBar("Filter & sort",close) {
            TextButton(onClick={ draft=Filters(); minimum="" },enabled=draft!=Filters()) {Text("Reset all")}
        }
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            if(BuildConfig.DEEP_SCAN) {
                Heading("Storage goal")
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for(mb in listOf(0L,500L,1000L,2000L,5000L)) {
                        Option(when(mb) {0L->"Off"; 500L->"500 MB"; else->"${mb/1000} GB"},draft.goalMb==mb,Modifier) {
                            draft=draft.withGoal(mb)
                        }
                    }
                }
                Text("Choosing a goal starts with the largest files. Progress counts the available Bin for this source, including earlier choices. No space is freed until deletion.",fontSize=13.sp,color=quiet)
            }
            Heading("Sort by")
            for(pair in Order.entries.chunked(2)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    for(order in pair) Option(order.title+" first",draft.order==order,Modifier.weight(1f)) {
                        draft=draft.copy(order=order)
                    }
                }
            }
            Text("Dates use gallery additions or file modifications for scanned folders.",fontSize=12.sp,color=quiet)
            Heading("File type")
            val scanned=BuildConfig.DEEP_SCAN && androidx.compose.ui.platform.LocalContext.current.browseMode() in listOf(Mode.DEEP,Mode.FOLDERS)
            val kinds=MediaKind.entries.filter { scanned || it.scanType==null }
            for(pair in kinds.chunked(2)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    for(kind in pair) Option(kind.title,draft.kind==kind,Modifier.weight(1f)) {
                        val switch=kind.scanType!=draft.kind.scanType
                        draft=draft.copy(kind=kind,paths=if(switch) emptySet() else draft.paths)
                    }
                }
            }
            if(draft.kind==MediaKind.PDFS) Text("Scan in Storage access to find PDFs. Tap Open PDF to read the full document in another app.",fontSize=12.sp,color=quiet)
            else if(draft.kind==MediaKind.TEXT) Text("Scan in Storage access for TXT, CSV and Markdown files. Open the full file in another app.",fontSize=12.sp,color=quiet)
            else if(draft.kind==MediaKind.AUDIO) Text("Play MP3, WAV, FLAC and M4A files here.",fontSize=12.sp,color=quiet)
            else if(draft.kind==MediaKind.ARCHIVES) Text("Open archives in another app to see their contents.",fontSize=12.sp,color=quiet)
            else if(draft.kind==MediaKind.APKS) Text("Review Android installer files. Removing an APK leaves installed apps in place.",fontSize=12.sp,color=quiet)
            else if(!scanned && BuildConfig.DEEP_SCAN) Text("For more file types, choose Selected folders or Deep scan in Storage access.",fontSize=12.sp,color=quiet)
            if(draft.kind==MediaKind.GIFS) {
                var summary by remember(draft) { mutableStateOf<String?>(null) }
                LaunchedEffect(draft) {
                    kotlinx.coroutines.delay(150)
                    try { summary=GalleryStore.gifSummary(draft) }
                    catch(e:CancellationException) { throw e }
                    catch(_:Exception) { summary=null }
                }
                Text("Includes MP4 clips in WhatsApp Animated Gifs folders. Hidden folders need a folder or device scan.",
                    fontSize=13.sp,color=quiet)
                summary?.let { Text(it,fontSize=13.sp,color=highlight) }
            }
            Heading("Folders")
            Row(Modifier.fillMaxWidth().background(surface,RoundedCornerShape(16.dp))
                .clickable { picking=true }.padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                Glyph(Mark.FOLDER,highlight)
                Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                    Text(when(draft.paths.size) {
                        0 -> "All folders"
                        1 -> draft.paths.first().folderName()
                        else -> "${draft.paths.size} folders"
                    },fontWeight=Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(if(draft.paths.isEmpty()) "Browse by storage used"
                        else draft.paths.joinToString(" · ",limit=3) { it.ifBlank { "Storage" } },
                        fontSize=12.sp,color=quiet,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Glyph(Mark.NEXT,highlight)
            }
            Heading("Minimum file size")
            OutlinedTextField(value=minimum,onValueChange={ input ->
                if(input.length<=6 && input.all { it in '0'..'9' }) {
                    minimum=input
                    draft=draft.copy(minimumMb=input.toLongOrNull() ?: 0)
                }
            },placeholder={Text("Any size")},suffix={Text("MB")},singleLine=true,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for(n in listOf(0L,10L,50L,100L,500L,1000L)) {
                    Option(if(n==0L) "Any" else if(n==1000L) "1 GB+" else "$n MB+",
                        draft.minimumMb==n,Modifier) {
                        minimum=if(n==0L) "" else n.toString()
                        draft=draft.copy(minimumMb=n)
                    }
                }
            }
            Text("Changing filters clears Undo history. Your review choices stay saved.",
                color=quiet,fontSize=13.sp,modifier=Modifier.padding(vertical=14.dp))
        }
        HorizontalDivider()
        Text(draft.summary,Modifier.padding(top=10.dp),color=quiet,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        Button(onClick={GalleryStore.applyFilters(draft); close()},
            modifier=Modifier.fillMaxWidth().padding(vertical=8.dp).heightIn(min=52.dp)) {
            Text(if(draft==initial) "Back to deck" else "Apply to deck",fontWeight=Bold)
        }
    }
}

@Composable
private fun FolderPicker(initial: Set<String>, scanType:Int?, cancel: ()->Unit, done: (Set<String>)->Unit) {
    var paths by remember { mutableStateOf(initial) }
    var search by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<Folder>?>(null) }
    var failure by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var bySize by remember { mutableStateOf(true) }
    BackHandler { cancel() }
    val session by GalleryStore.session.collectAsState()
    LaunchedEffect(attempt,session.revision) {
        failure=false
        try { folders=GalleryStore.folders(scanType) }
        catch(e: CancellationException) { throw e }
        catch(_: Exception) { failure=true }
    }
    val available=folders
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal=18.dp,vertical=8.dp)) {
        ScreenBar("Folders",cancel) {
            TextButton(onClick={paths=emptySet();search=""},enabled=paths.isNotEmpty() || search.isNotBlank()) {Text("Clear")}
        }
        Text("Select subfolders separately. Leave all unchecked to include every folder.",
            fontSize=13.sp,color=quiet,modifier=Modifier.padding(vertical=8.dp))
        OutlinedTextField(value=search,onValueChange={search=it},singleLine=true,
            placeholder={Text("Search folder name or path")},modifier=Modifier.fillMaxWidth(),
            shape=RoundedCornerShape(14.dp))
        if(available==null) {
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                if(failure) TextButton(onClick={attempt++}){Text("Couldn’t load folders. Retry")}
                else CircularProgressIndicator()
            }
        } else {
            val ordered=remember(available,bySize,initial) {
                val missing=initial-available.map { it.path }.toSet()
                val rows=available+missing.map { Folder(it,0,0) }
                if(bySize) rows else rows.sortedBy { it.path.folderName().lowercase() }
            }
            val matching=remember(search,ordered) {
                ordered.filter { it.path.ifBlank { "Storage" }.contains(search.trim(),ignoreCase=true) }
            }
            val selected=remember(paths,available) {
                if(paths.isEmpty()) available else available.filter { it.path in paths }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text((if(paths.isEmpty()) "All · " else "${paths.size} selected · ") + "${selected.sumOf { it.count }} files · ${selected.sumOf { it.bytes }.mb()}",
                    Modifier.weight(1f),fontSize=13.sp,color=quiet)
                TextButton(onClick={bySize=!bySize}){Text(if(bySize) "Size ↓" else "Name A–Z")}
            }
            key(bySize,search) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if(matching.isEmpty()) item { Text(if(search.isBlank()) "No folders found. Check Storage access or scan your folders." else "No matching folders",color=quiet) }
                    items(matching,key={it.path}) { folder ->
                        val path=folder.path
                        val checked=path in paths
                        Row(Modifier.fillMaxWidth().clickable(role=Role.Checkbox) {
                            paths=if(checked) paths-path else paths+path
                        }.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(checked,onCheckedChange=null)
                            Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                                Text(path.folderName(),fontWeight=Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(path.ifBlank { "Primary storage" },color=quiet,fontSize=12.sp,
                                    maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                            Column(horizontalAlignment=Alignment.End) {
                                Text(if(folder.count==0) "Unavailable" else folder.bytes.mb(),color=highlight,fontWeight=Bold)
                                if(folder.count>0) Text("${folder.count} files",fontSize=12.sp,color=quiet)
                            }
                        }
                        HorizontalDivider(color=surface)
                    }
                }
            }
        }
        Button(onClick={done(paths)},enabled=paths.isEmpty() || available?.any { it.path in paths }==true,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)) {
            Text(when(paths.size) { 0 -> "Use all folders"; 1 -> "Use 1 folder"; else -> "Use ${paths.size} folders" })
        }
    }
}
