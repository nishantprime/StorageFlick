package local.swipe.cleaner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SavedFiles(deck:Deck,busy:Boolean,choice:Choice,close:()->Unit) {
    val later=choice==Choice.LATER
    val ids=remember(deck.decisions,choice) {
        if(later) deck.snoozes.entries.sortedBy { it.value }.map { it.key }
        else deck.decisions.filterValues { it==Choice.KEEP }.keys.toList().asReversed()
    }
    val state=rememberLazyListState()
    val format=remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT) }
    var offset by remember(ids) { mutableIntStateOf(0) }
    var loaded by remember(ids) { mutableStateOf(emptyList<Media>()) }
    var next by remember(ids) { mutableIntStateOf(0) }
    var failed by remember(ids) { mutableStateOf(false) }
    ErrorToast(if(failed) "Couldn’t load files" else null)
    var retry by remember { mutableIntStateOf(0) }
    var focus by remember(ids) { mutableStateOf<Media?>(null) }
    LaunchedEffect(ids,offset,retry) {
        failed=false
        try {
            val end=minOf(offset+60,ids.size)
            val keys=ids.subList(offset,end)
            val byId=GalleryStore.savedItems(keys).associateBy { it.id }
            loaded=loaded+keys.mapNotNull { byId[it] }
            next=end
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { failed=true }
    }
    focus?.let { BinViewer(it,busy,null) { focus=null };return }
    BackHandler(onBack=close)
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        ScreenBar(if(later) "Later" else "Saved",close)
        Text(if(later) "Files return 48 hours after you swipe right." else "Files you chose to keep. Opening a file leaves it saved.",color=quiet)
        Text("${loaded.size} shown · ${ids.size} choices",color=highlight,modifier=Modifier.padding(vertical=8.dp))
        if(next>loaded.size) Text("${next-loaded.size} unavailable in this storage mode or changed since review.",color=quiet)
        LazyColumn(Modifier.weight(1f),state=state) {
            items(loaded,key={ it.id }) { item ->
                Row(Modifier.fillMaxWidth().clickable { focus=item }.padding(vertical=10.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Preview(item,Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)),small=true)
                    Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                        Text(item.name,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(item.path.ifBlank { item.folder },color=quiet,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text("%,d bytes".format(item.bytes),fontSize=13.sp,color=highlight)
                        deck.snoozes[item.id]?.let { Text("Returns "+format.format(Date(it)),color=quiet,fontSize=12.sp) }
                    }
                    Glyph(Mark.NEXT,quiet)
                }
                HorizontalDivider()
            }
            item {
                when {
                    failed -> TextButton(onClick={retry++}) { Text("Couldn’t load files · Retry") }
                    next==ids.size -> if(ids.isEmpty()) Text("No files yet",Modifier.padding(vertical=24.dp))
                    next==offset -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> TextButton(onClick={offset=next},modifier=Modifier.fillMaxWidth()) { Text("Show more") }
                }
            }
        }
    }
}
