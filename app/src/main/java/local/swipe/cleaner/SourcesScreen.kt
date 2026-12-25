package local.swipe.cleaner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role

@Composable
fun StorageAccess(mode:Mode, choose:(Mode)->Unit, go:(String)->Unit, pick:(ScanRoot?)->Unit,
                  request:()->Unit, settings:()->Unit, asked:Boolean) {
    val context=LocalContext.current
    val state by GalleryStore.session.collectAsState()
    if(!GalleryStore.initialized) return
    val scan by GalleryStore.sourceStatus.collectAsState()
    val index by GalleryStore.indexStatus.collectAsState()
    val roots by GalleryStore.roots.collectAsState()
    val connected=roots.count { it.usable }
    val gallery=context.accessLabel()
    val all=deepGranted()
    val current=state.access!=null
    val previous=rememberSaveable { mode.name }
    val close:()->Unit={
        if(!current && mode.name!=previous) {
            val original=Mode.valueOf(previous)
            choose(original)
            go(if(original==Mode.INTRO) "welcome" else "deck")
        } else go(if(mode==Mode.INTRO) "welcome" else "deck")
    }
    val canClose=current || mode.name!=previous || mode==Mode.INTRO || mode==Mode.DEMO
    BackHandler(enabled=canClose,onBack=close)
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp,vertical=8.dp)) {
        if(canClose) ScreenBar("Storage access",close)
        else Text("Storage access",Modifier.padding(vertical=12.dp),fontSize=24.sp,fontWeight=Bold)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("Choose a source for your deck. Switching keeps your existing permissions.",color=quiet)
            val choices=listOf(Mode.GALLERY,Mode.FOLDERS) + if(BuildConfig.DEEP_SCAN) listOf(Mode.DEEP) else emptyList()
            Column(Modifier.fillMaxWidth().background(surface,RoundedCornerShape(20.dp))) {
                for(option in choices) {
                    Row(Modifier.fillMaxWidth().background(if(mode==option) highlight.copy(.08f) else androidx.compose.ui.graphics.Color.Transparent)
                        .selectable(selected=mode==option,role=Role.RadioButton,
                        enabled=!scan.running,onClick={if(mode!=option) choose(option)})
                        .padding(horizontal=14.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(selected=mode==option,onClick=null,enabled=!scan.running)
                        Column(Modifier.weight(1f).padding(start=12.dp)) {
                            Text(option.title,fontWeight=Bold)
                            Text(when(option) {
                                Mode.GALLERY -> when(gallery) {
                                    null -> "Photos and videos · Access off"
                                    "Gallery" -> "All gallery photos and videos"
                                    else -> gallery
                                }
                                Mode.FOLDERS -> when {
                                    roots.isEmpty() -> "Choose one or more folders"
                                    connected<roots.size -> "$connected active · ${roots.size-connected} need access"
                                    connected==1 -> "1 folder · Includes subfolders"
                                    else -> "$connected folders · Includes subfolders"
                                }
                                else -> "Includes hidden media · All Files Access " + if(all) "on" else "off"
                            },fontSize=13.sp,color=quiet)
                        }
                    }
                }
            }
            if(mode==Mode.GALLERY) {
                if(gallery==null || gallery=="Limited access") {
                    Button(onClick=request) { Text(if(gallery==null) "Allow gallery access" else "Change photo selection") }
                    if(asked && gallery==null) Text("If Android no longer asks, open app permissions below.",color=quiet)
                }
                if(gallery!=null) {
                    if(index.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if(index.running) "Updating gallery…" else "Your gallery updates automatically.",color=quiet)
                    TextButton(onClick={ GalleryStore.reload(); GalleryStore.syncIndex() },enabled=!index.running) { Text("Refresh gallery") }
                }
            }
            if(BuildConfig.DEEP_SCAN && (mode==Mode.DEEP || all)) {
                Text(if(all) "All Files Access is on" else "All Files Access is required for deep scan",fontWeight=Bold)
                Text("Android grants broad read and write access. Scanning only reads files. You can turn access off in Android.",color=quiet)
                TextButton(enabled=!scan.running,onClick={
                    val intent=android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.fromParts("package",context.packageName,null))
                    if(runCatching {context.startActivity(intent)}.isFailure) settings()
                }) { Text(if(all) "Manage All Files Access" else "Open All Files Access settings") }
            }
            if(mode==Mode.DEEP && all) {
                Button(enabled=!scan.running && !index.running, onClick={GalleryStore.scan(deviceRoot)}) {
                    Text(if(index.running) "Preparing gallery…" else "Scan or resume device")
                }
                Text("Includes shared storage and accessible hidden folders. Scan again to find new files.",color=quiet)
                TextButton(enabled=!scan.running,onClick={GalleryStore.scan(deviceRoot,true)}) { Text("Clear device listing") }
            }
            if(mode==Mode.FOLDERS || mode==Mode.DEEP) {
                if(scan.running) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Scanning · ${scan.files} files found")
                    TextButton(onClick=GalleryStore::stopScan) { Text("Pause scan") }
                } else if(scan.failed) {
                    ErrorToast(scan.message)
                    Text(scan.message,color=MaterialTheme.colorScheme.error)
                } else if(scan.message!="No additional scan yet") Text(scan.message,color=highlight)
                if(mode==Mode.FOLDERS || roots.isNotEmpty()) {
                    Text("Selected folders",fontWeight=Bold,fontSize=19.sp)
                    Text("Choose one folder at a time in internal storage. Subfolders are included. Use Filters on the deck to narrow the list.",color=quiet)
                    val available=!scan.running && (mode==Mode.FOLDERS || all)
                    if(mode==Mode.FOLDERS) {
                        if(BuildConfig.DEEP_SCAN) Text("Choose a folder with read and write access.",color=quiet,fontSize=13.sp)
                        Button(onClick={pick(null)},enabled=available) { Text("Add folder") }
                    }
                    for(root in roots) {
                        HorizontalDivider()
                        Text(root.path,fontWeight=Bold)
                        if(!root.usable) Text("Paused. Choose this folder again to allow read and write access.",color=quiet)
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            if(root.usable) TextButton(enabled=available,onClick={ GalleryStore.scan(root) }) { Text("Scan or resume") }
                            else TextButton(enabled=available,onClick={pick(root)}) { Text("Reconnect folder") }
                            TextButton(enabled=!scan.running,onClick={ GalleryStore.scan(root,true) }) { Text("Forget folder") }
                        }
                    }
                    if(roots.isNotEmpty()) Text("Forgetting releases the folder grant and clears its listing. Files stay on the phone.",color=quiet,fontSize=13.sp)
                }
                val filters=state.deck?.filters
                if(filters!=null && filters.restricted) TextButton(enabled=!state.busy,onClick={ GalleryStore.applyFilters(Filters(order=filters.order)) }) {
                    Text("Clear active filters · ${filters.summary}")
                }
            }
            HorizontalDivider()
            TextButton(onClick=settings,enabled=!scan.running) { Text("Android app permissions") }
            if(!current && !scan.running) TextButton(onClick={choose(Mode.DEMO)}) { Text("Try demo without storage access") }
        }
        if(current) Button(onClick=close,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)) {
            Text(if(scan.running) "View deck while scanning" else "View deck")
        }
    }
}
