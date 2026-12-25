package local.swipe.cleaner

import android.content.ContentResolver
import android.system.Os
import android.system.OsConstants
import java.security.MessageDigest
import java.util.Base64

internal fun pathGuard(relative:String):String = Base64.getEncoder().encodeToString(
    MessageDigest.getInstance("SHA-256").digest(relative.lowercase().toByteArray()))

internal fun validLength(expected:Long,actual:Long)=expected>0 && expected==actual

// A provider's _size alone is not enough for a card or a delete request.
internal fun descriptorStamp(resolver:ContentResolver,item:Media):FileStamp? = try {
    resolver.openFileDescriptor(item.uri,"r")?.use {
        val stat=Os.fstat(it.fileDescriptor)
        if(!OsConstants.S_ISREG(stat.st_mode) || !validLength(item.bytes,stat.st_size)) null
        else FileStamp(stat.st_dev,stat.st_ino,stat.st_ctime,stat.st_nlink)
    }
} catch(_:Exception) { null }

internal fun selectionIssues(items:List<Media>,saved:Map<String,Choice>,guards:Set<String>):Map<String,String> {
    val issues=mutableMapOf<String,String>()
    val seen=mutableSetOf<String>()
    for(item in items) {
        val path=pathGuard(item.relative)
        val issue=when {
            saved[item.id]!=Choice.BIN -> "No longer in the Bin"
            item.name.isBlank() || '/' in item.name || !safeRelative(item.relative) ||
                (item.path.isNotEmpty() && !item.path.endsWith('/')) -> "Cannot verify this location"
            path in guards -> "Protected by Keep or Later. Review your saved choices."
            !seen.add(path) -> "Duplicate of another selected path"
            else -> null
        }
        if(issue!=null) issues[item.id]=issue
    }
    return issues
}

internal fun repeatedSize(items:List<Media>):String? {
    val group=items.groupingBy { it.bytes }.eachCount().maxByOrNull { it.value } ?: return null
    return if(group.value>=3) "${group.value} files are each ${"%,d".format(group.key)} bytes. Matching sizes don’t mean identical contents." else null
}
