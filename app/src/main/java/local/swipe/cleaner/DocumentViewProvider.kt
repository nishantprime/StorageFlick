package local.swipe.cleaner

import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns.*
import android.system.Os
import android.widget.Toast
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.io.FileNotFoundException
import java.util.UUID

// A grant addresses one reviewed document, never a caller-supplied path.
// Android scopes the read grant to the viewer. Opening another invalidates it.
class DocumentViewProvider:ContentProvider() {
    companion object {
        @Volatile private var current:Pair<Uri,Media>?=null
        fun offer(context:Context,item:Media):Uri {
            require(item.externalView && directIssue(item)==null)
            val uri=Uri.Builder().scheme("content").authority(context.packageName+".documents")
                .appendPath(UUID.randomUUID().toString()).appendPath(item.name).build()
            current=uri to item
            return uri
        }
    }

    private fun lookup(uri:Uri)=current?.takeIf { it.first==uri }?.second ?: throw FileNotFoundException()
    override fun onCreate()=true
    override fun getType(uri:Uri)=current?.takeIf { it.first==uri }?.second?.mime
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,args:Array<out String>?,order:String?):MatrixCursor {
        val item=lookup(uri)
        val fields=projection?.toList() ?: listOf(DISPLAY_NAME,SIZE)
        return MatrixCursor(fields.toTypedArray()).apply {
            addRow(fields.map { when(it) { DISPLAY_NAME -> item.name; SIZE -> item.bytes; else -> null } })
        }
    }

    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        if(mode!="r") throw FileNotFoundException()
        val item=lookup(uri)
        val identity=Binder.clearCallingIdentity()
        try {
            val app=requireNotNull(context)
            val stamp=inspectReadable(app,item) ?: throw FileNotFoundException()
            val input=app.contentResolver.openFileDescriptor(item.uri,"r") ?: throw FileNotFoundException()
            try {
                val stat=Os.fstat(input.fileDescriptor)
                if(FileStamp(stat.st_dev,stat.st_ino,stat.st_ctime,stat.st_nlink)!=stamp || stat.st_size!=item.bytes)
                    throw FileNotFoundException()
                return input
            } catch(e:Exception) { input.close(); throw e }
        } catch(_:Exception) { throw FileNotFoundException() }
        finally { Binder.restoreCallingIdentity(identity) }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun update(uri:Uri,values:ContentValues?,selection:String?,args:Array<out String>?)=0
    override fun delete(uri:Uri,selection:String?,args:Array<out String>?)=0
}

@Composable
internal fun OpenDocument(item:Media,enabled:Boolean) {
    val context=LocalContext.current
    val activity=androidx.activity.compose.LocalActivity.current as? MainActivity
    Button(enabled=enabled,onClick={
        try {
            val view=documentIntent(context,item)
            activity?.openingDocument=true
            try {
                context.startActivity(view)
            } catch(e:ActivityNotFoundException) {
                if(!item.textFile || item.mime=="text/plain") throw e
                context.startActivity(view.setDataAndType(view.data,"text/plain"))
            }
        } catch(_:ActivityNotFoundException) {
            activity?.openingDocument=false
            Toast.makeText(context,"No viewer installed for this file",Toast.LENGTH_LONG).show()
        } catch(_:Exception) {
            activity?.openingDocument=false
            Toast.makeText(context,"Couldn’t open this file",Toast.LENGTH_LONG).show()
        }
    }) { Text("Open "+item.formatLabel) }
}

internal fun documentIntent(context:Context,item:Media)=Intent(Intent.ACTION_VIEW)
    .setDataAndType(DocumentViewProvider.offer(context,item),item.mime)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
