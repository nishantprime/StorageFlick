package local.swipe.cleaner

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.File

private fun StructStat.stamp(item: Media): FileStamp? {
    if (!OsConstants.S_ISREG(st_mode) || st_size != item.bytes || st_nlink < 1L) return null
    return FileStamp(st_dev, st_ino, st_ctime, st_nlink)
}

internal fun inspectDirect(context: Context, item: Media): FileStamp? =
    inspectReadable(context,item)?.takeIf { it.links==1L }

internal fun inspectReadable(context: Context, item: Media): FileStamp? {
    if (directBlock(listOf(item)) != null) return null
    val uri = item.sourceUri!!.toUri()
    if (uri.scheme == "file") {
        if (context.browseMode() != Mode.DEEP || !deepGranted()) return null
        val root = sharedRoot()
        val file = File(root, item.relative)
        if (Uri.fromFile(file) != uri || !checkedFile(root, file, item) ||
            !visibleChild(root, file) || file.parentFile?.canWrite() != true) return null
        return Os.lstat(file.path).stamp(item)
    }
    if (context.browseMode() !in listOf(Mode.FOLDERS, Mode.DEEP) ||
        uri.scheme != "content" || uri.authority != "com.android.externalstorage.documents") return null
    val treeId = Docs.getTreeDocumentId(uri)
    val tree = Docs.buildTreeDocumentUri(uri.authority!!, treeId)
    val root = treeId.removePrefix("primary:").trimEnd('/')
    val docId = "primary:" + item.relative
    if (!treeId.startsWith("primary:") || !safeRelative(root) || !item.relative.startsWith("$root/") ||
        Docs.buildDocumentUriUsingTree(tree, docId) != uri) return null
    val resolver = context.contentResolver
    if (resolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission && it.isWritePermission }) return null
    val fields = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_FLAGS, Doc.COLUMN_MIME_TYPE,
        Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED, Doc.COLUMN_DISPLAY_NAME)
    val valid = resolver.query(uri, fields, null, null, null)?.use {
        it.count == 1 && it.moveToFirst() && it.getString(0) == docId &&
            it.getInt(1) and Doc.FLAG_SUPPORTS_DELETE != 0 && it.getString(2) != Doc.MIME_TYPE_DIR &&
            it.getLong(3) == item.bytes && it.getLong(4) == item.modified && it.getString(5) == item.name
    }
    if (valid != true) return null
    return resolver.openFileDescriptor(uri, "r")?.use { Os.fstat(it.fileDescriptor).stamp(item) }
}

internal fun removeDirect(context: Context, item: Media): Boolean {
    val uri = item.sourceUri!!.toUri()
    if (uri.scheme == "file") {
        return deepGranted() && removeCheckedFile(sharedRoot(),item)
    }
    val resolver=context.contentResolver
    return Docs.deleteDocument(resolver,uri)
}

// Query once per parent. The deleted document's URI may already be invalid.
internal fun folderChildren(context:Context,item:Media):Set<String>? {
    val uri=requireNotNull(item.sourceUri).toUri()
    if(uri.authority!="com.android.externalstorage.documents" || !safeRelative(item.relative) ||
        Docs.getDocumentId(uri)!="primary:"+item.relative) return null
    val parent="primary:"+item.path.trimEnd('/')
    val children=Docs.buildChildDocumentsUriUsingTree(uri,parent)
    return context.contentResolver.query(children,arrayOf(Doc.COLUMN_DOCUMENT_ID),null,null,null)?.use { c ->
        val ids=hashSetOf<String>()
        while(c.moveToNext()) {
            val id=c.getString(0) ?: return null
            if(id.substringBeforeLast('/')!=parent) return null
            ids.add(id)
        }
        if(c.extras.getBoolean(Docs.EXTRA_LOADING) || c.extras.containsKey(Docs.EXTRA_ERROR)) null else ids
    }
}
