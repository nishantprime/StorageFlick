package local.swipe.cleaner

import android.os.Environment
import android.system.Os
import android.system.OsConstants
import android.net.Uri
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

val deviceRoot=ScanRoot(DEEP_ROOT,"")

fun deepGranted()=BuildConfig.DEEP_SCAN && Environment.isExternalStorageManager()

// Never follow a symlink, cross a storage boundary, or use a write handle.
internal fun visibleChild(base:File,file:File):Boolean {
    if(!file.path.startsWith(base.path+File.separator) || !safeRelative(file.path.removePrefix(base.path+"/"))) return false
    return try {
        !OsConstants.S_ISLNK(Os.lstat(file.path).st_mode) && file.canonicalFile==file
    } catch(_:Exception) { false }
}

@Suppress("DEPRECATION")
internal fun sharedRoot()=Environment.getExternalStorageDirectory().canonicalFile

suspend fun scanDirectory(path:String,emit:suspend (Found)->Unit) {
    check(deepGranted())
    val base=sharedRoot()
    val dir=if(path.isEmpty()) base else File(base,path)
    if(dir!=base && !visibleChild(base,dir)) throw IOException("Directory unavailable")
    val children=dir.listFiles() ?: throw IOException("Cannot read directory")
    val writable=dir.canWrite()
    for(file in children) {
        currentCoroutineContext().ensureActive()
        val relative=file.path.removePrefix(base.path+"/")
        if(!visibleChild(base,file)) continue
        val folder=file.isDirectory
        if(!folder && (!writable || !file.isFile || mediaType(file.name)==null || !file.canRead())) continue
        emit(Found(relative,Uri.fromFile(file).toString(),folder,file.length(),file.lastModified()))
    }
}

fun verifyLocal(item: Media,uri:Uri): Boolean {
    if(!deepGranted()) return false
    return try {
        val file=File(uri.path ?: return false)
        visibleChild(sharedRoot(),file) && file.isFile && file.canRead() && file.parentFile?.canWrite()==true &&
            file.length()==item.bytes && file.lastModified()==item.modified
    } catch(_:Exception) { false }
}
