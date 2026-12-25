package local.swipe.cleaner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// The scanner and gallery both use primary storage. Never pass a file URI,
// a writable grant or an instruction to delete to an external app.
internal fun folderDocumentId(path:String):String? {
    if(path.isEmpty()) return "primary:"
    if(!path.endsWith('/') || path.endsWith("//") || !safeRelative(path)) return null
    return "primary:"+path.dropLast(1)
}

@Composable
internal fun FolderActions(item:Media,enabled:Boolean=true) {

    if(!safeRelative(item.relative) || '/' in item.name) return
    PathActions(item.relative,enabled)
}

@Composable
internal fun ErrorToast(message:String?) {
    val context=LocalContext.current
    LaunchedEffect(message) {
        if(!message.isNullOrBlank()) Toast.makeText(context,message,Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun PathActions(path:String,enabled:Boolean) {
    if(!safeRelative(path)) return
    val folder=folderDocumentId(path.take(path.lastIndexOf('/')+1)) ?: return
    val context=LocalContext.current
    var failed by remember(path) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled=enabled,modifier=Modifier.weight(1f),contentPadding=PaddingValues(6.dp),onClick={
            val uri=DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",folder)
            val view=Intent(Intent.ACTION_VIEW).setDataAndType(uri,DocumentsContract.Document.MIME_TYPE_DIR)
            failed=try {
                context.startActivity(view)
                false
            } catch(_:android.content.ActivityNotFoundException) { true }
              catch(_:SecurityException) { true }
        }) { Text("Open folder") }
        TextButton(enabled=enabled,modifier=Modifier.weight(1f),contentPadding=PaddingValues(6.dp),onClick={
            failed=false
            try {
            val clipboard=requireNotNull(context.getSystemService(ClipboardManager::class.java))

                clipboard.setPrimaryClip(ClipData.newPlainText("Path in internal storage",path))
                if(android.os.Build.VERSION.SDK_INT<33)
                    Toast.makeText(context,"Path copied",Toast.LENGTH_SHORT).show()
            }
            catch(_:RuntimeException) { failed=true }
        }) { Text("Copy path") }
        TextButton(enabled=enabled,modifier=Modifier.weight(1f),contentPadding=PaddingValues(6.dp),onClick={
            failed=false
            try {
                val clipboard=requireNotNull(context.getSystemService(ClipboardManager::class.java))
                clipboard.setPrimaryClip(ClipData.newPlainText("Filename",path.substringAfterLast('/')))
                if(android.os.Build.VERSION.SDK_INT<33)
                    Toast.makeText(context,"Name copied",Toast.LENGTH_SHORT).show()
            } catch(_:RuntimeException) { failed=true }
        }) { Text("Copy name") }
    }
    ErrorToast(if(failed) "Couldn’t complete that action. Check the path in Files." else null)
    if(failed) Text("Open Internal storage in your file manager and follow the folder path above.",color=quiet)
}
