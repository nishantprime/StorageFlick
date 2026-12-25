package local.swipe.cleaner

import android.content.ContentResolver
import android.media.ExifInterface
import android.system.Os
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.ResolverStyle
import java.util.Locale

internal data class FileTimes(
    val created:Long?,
    val modified:Long?,
    val accessed:Long?=null,
    val changed:Long?=null,
    val taken:String?=null
)

internal fun fileTimeMillis(seconds:Long):Long? =
    seconds.takeIf { it in 1..(Long.MAX_VALUE/1000L) }?.times(1000L)

internal fun FileTimes.rows()=listOf(
    "Created" to created,
    "Modified" to modified,
    "Last accessed" to accessed,
    "Metadata changed" to changed
)

internal fun detailBytes(bytes:Long)=if(bytes<1000L) "%,d bytes".format(bytes)
    else "${bytes.mb()} (${"%,d".format(bytes)} bytes)"

// Android may substitute modification time or the epoch for birth time.
// The POSIX ctime tracks metadata changes, not creation.
internal fun distinctBirthTime(birth:Long,modified:Long,changed:Long):Long? =
    birth.takeIf { it>0 && it!=modified && it/1000!=changed/1000 }

internal fun captureDate(raw:String?):String? {
    if(raw==null) return null
    return runCatching {
        val input=DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss",Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)
        LocalDateTime.parse(raw,input).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM))
    }.getOrNull()
}

// Read metadata only when Details is open, through the existing read grant.
internal fun readFileTimes(resolver:ContentResolver,item:Media):FileTimes {
    val fallback=FileTimes(null,item.modified.takeIf { !item.galleryItem && it>0 })
    return try {
        if(item.uri.scheme=="file" && !verifyLocal(item,item.uri)) return fallback
        resolver.openFileDescriptor(item.uri,"r")?.use { input ->
            val stat=Os.fstat(input.fileDescriptor)
            if(!validLength(item.bytes,stat.st_size)) return fallback
            val attrs=runCatching {
                Files.readAttributes(Paths.get("/proc/self/fd/${input.fd}"),BasicFileAttributes::class.java)
            }.getOrNull()
            val modified=attrs?.lastModifiedTime()?.toMillis()?.takeIf { it>0 }
                ?: fileTimeMillis(stat.st_mtime) ?: fallback.modified
            // Read the descriptor snapshot taken before parsing the image.
            val accessed=fileTimeMillis(stat.st_atime)
            val changed=fileTimeMillis(stat.st_ctime)
            val birth=attrs?.creationTime()?.toMillis()?.let {
                distinctBirthTime(it,modified ?: 0L,changed ?: 0L)
            }
            val taken=if(item.taken<=0 && item.mime.startsWith("image/")) runCatching {
                captureDate(ExifInterface(input.fileDescriptor).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            }.getOrNull() else null
            FileTimes(birth,modified,accessed,changed,taken)
        } ?: fallback
    } catch(_:Exception) { fallback }
}
