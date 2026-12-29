package local.swipe.cleaner

import android.Manifest.permission.*
import android.content.ContentUris
import androidx.core.net.toUri
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.content.ContentResolver
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

fun requestedPermissions() = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
    else -> arrayOf(READ_EXTERNAL_STORAGE)
}

fun Context.accessLabel(): String? {
    fun has(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED
    if (Build.VERSION.SDK_INT < 33) return if (has(READ_EXTERNAL_STORAGE)) "Gallery" else null
    val images = has(READ_MEDIA_IMAGES)
    val videos = has(READ_MEDIA_VIDEO)
    val partial = Build.VERSION.SDK_INT >= 34 && has(READ_MEDIA_VISUAL_USER_SELECTED)
    return when {
        images && videos -> "Gallery"
        partial -> "Limited access"
        images -> "Photos only"
        videos -> "Videos only"
        else -> null
    }
}

private const val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
val libraryUri get() = MediaStore.Files.getContentUri(volume)
val Media.uri get() = sourceUri?.toUri() ?: ContentUris.withAppendedId(
    if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume), row
)

class Library(private val context: android.app.Application) {
    private val columns = arrayOf("_id","_display_name","_size","bucket_display_name","relative_path",
        "mime_type","media_type","width","height","duration","datetaken","date_added",
        "generation_added","generation_modified")
    private val resolver = context.contentResolver
    fun version() = MediaStore.getVersion(context,volume) ?: error("Storage unavailable")
    fun generation() = MediaStore.getGeneration(context,volume)

    private val visible = "media_type IN (1,3) AND is_pending=0 AND is_trashed=0 AND _size>0" +
        " AND (relative_path IS NULL OR ((relative_path NOT LIKE 'Android/%' OR relative_path LIKE 'Android/media/%')" +
        " AND relative_path NOT LIKE '.Trash/%' AND relative_path NOT LIKE '%/.Trash/%'))" +
        " AND (_display_name IS NULL OR (_display_name NOT LIKE '.trashed-%' AND _display_name NOT LIKE '.pending-%'))"

    fun verifiedSize(item:Media)=descriptorStamp(resolver,item)!=null

    fun fullAccess() = context.galleryEnabled() && context.accessLabel()=="Gallery"

    suspend fun visibleIds(): Set<Long> {
        val ids=HashSet<Long>()
        val job=currentCoroutineContext()
        val cursor=resolver.query(libraryUri,arrayOf("_id"),visible,null,null) ?: error("ID scan unavailable")
        cursor.use { c -> while(c.moveToNext()) { job.ensureActive(); ids.add(c.getLong(0)) } }
        return ids
    }

    suspend fun scanChanges(version: String, checkpoint: Long, since: Long,
                            write: suspend (List<Media>)->Unit) {
        val job=currentCoroutineContext()
        val clause=if(since<0) "_id > ?" else "_id > ? AND (generation_added > ? OR generation_modified > ?)"
        val args=if(since<0) arrayOf(checkpoint.toString())
            else arrayOf(checkpoint.toString(),since.toString(),since.toString())
        val cursor=resolver.query(libraryUri,columns,"$visible AND ($clause)",args,"_id ASC")
            ?: error("Metadata unavailable")
        cursor.use { c ->
            val batch=ArrayList<Media>(500)
            var last=checkpoint
            while(c.moveToNext()) {
                job.ensureActive()
                val item=readRow(c,version)
                check(item.row>last)
                last=item.row
                batch+=item
                if(batch.size==500) { write(batch); batch.clear() }
            }
            if(batch.isNotEmpty()) write(batch)
        }
    }

    suspend fun scanKeys(version: String, visit: (Long,Long,Long,String)->Unit) {
        val job=currentCoroutineContext()
        val fields=arrayOf("_id","_size","date_added","media_type","generation_added","generation_modified")
        val cursor=resolver.query(libraryUri,fields,visible,null,null) ?: error("Media unavailable")
        cursor.use { c ->
            while(c.moveToNext()) {
                job.ensureActive()
                val row=c.getLong(0)
                val size=c.getLong(1)
                visit(row,size,c.getLong(2),mediaKey(row,c.getInt(3)==3,c.getLong(4),c.getLong(5),size,version))
            }
        }
    }

    suspend fun folders(): List<Folder> {
        val job=currentCoroutineContext()
        val totals=FolderTotals()
        val cursor=resolver.query(libraryUri,arrayOf("relative_path","_size"),visible,null,null)
            ?: error("Folder list unavailable")
        cursor.use { c ->
            while(c.moveToNext()) {
                job.ensureActive()
                totals.add(c.getString(0).orEmpty(),c.getLong(1))
            }
        }
        return totals.sorted()
    }

    private suspend fun query(version: String, filter: String, args: Array<String>, limit: Int,
                              order: String=Order.NEWEST.sql, offset: Int=0): List<Media> {
        val params = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "$visible AND ($filter)")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,args)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,order)
            putInt(ContentResolver.QUERY_ARG_LIMIT,limit)
            if(offset>0) putInt(ContentResolver.QUERY_ARG_OFFSET,offset)
        }
        val result = ArrayList<Media>()
        val job = currentCoroutineContext()
        job.ensureActive()
        val cursor = resolver.query(libraryUri,columns,params,null) ?: error("Gallery unavailable")
        cursor.use { c ->
            while (result.size < limit && c.moveToNext()) {
                job.ensureActive()
                result += readRow(c,version)
            }
        }
        return result
    }

    private fun readRow(c: android.database.Cursor,version: String) =
        Media(c.getLong(0),c.getString(1) ?: "Untitled",c.getLong(2),
                    c.getString(3) ?: "Storage", c.getString(4).orEmpty(), c.getString(5).orEmpty(),
                    c.getInt(6)==3,c.getInt(7),c.getInt(8),c.getLong(9),c.getLong(10),c.getLong(11),
                    version,c.getLong(12),c.getLong(13))
    // A renamed, pending or trashed row must never count as a verified removal.
    fun presentRows(items: List<Media>): Set<Long> = buildSet {
        for (batch in items.chunked(250)) {
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "_id IN (${batch.joinToString { "?" }})")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, batch.map { it.row.toString() }.toTypedArray())
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            val rows = resolver.query(libraryUri, arrayOf("_id"), args, null) ?: error("Cannot verify gallery")
            rows.use { while (it.moveToNext()) add(it.getLong(0)) }
        }
    }

    suspend fun resolve(version: String, ids: Collection<String>): List<Media> =
        candidatesForInspection(version,ids).filter { verifiedSize(it) }

    // Callers must check each live descriptor before using these rows.
    internal suspend fun candidatesForInspection(version: String, ids: Collection<String>): List<Media> {
        val wanted = ids.toHashSet()
        val result = ArrayList<Media>()
        val rows = ids.map { it.substringBefore(':') }.distinct()
        for (chunk in rows.chunked(250)) {
            val filter = "_id IN ("+chunk.joinToString(",") { "?" }+")"
            result += query(version,filter,chunk.toTypedArray(),chunk.size).filter { it.id in wanted }
        }
        return result
    }

    // Date values exposed by a provider may not round-trip through a numeric
    // comparison. Overlap the last raw row to verify continuity for date pages.
    suspend fun page(version: String, after: PageAnchor?, excluded: Set<String>, target: Int, filters: Filters): Page {
        var cursor = after
        val cards = ArrayList<Media>()
        while (cards.size < target) {
            val last = cursor
            val batch = if (last == null) 32 else 200
            val overlap=last!=null && filters.order.column=="date_added"
            val selection=filters.pageAfter(if(overlap) null else last?.item)
            val raw=query(version,selection.where,selection.args.toTypedArray(),batch,selection.sort,
                if(overlap) requireNotNull(last).consumed-1 else 0)
            val rows=continuePage(raw,last,overlap)
            if (rows.isEmpty()) return Page(cards,null)
            for (item in rows) {
                cursor=PageAnchor(item,(cursor?.consumed ?: 0)+1)
                if (item.id !in excluded && filters.accepts(item) && verifiedSize(item)) cards += item
                if (cards.size == target) return Page(cards,cursor)
            }
            check(cursor?.item != last?.item)
        }
        return Page(cards,cursor)
    }
}
data class PageAnchor(val item: Media, val consumed: Int, val indexed: Boolean=false,
                      val galleryVersion:String=item.version)
data class Page(val cards: List<Media>, val after: PageAnchor?)
fun continuePage(raw: List<Media>, previous: PageAnchor?, overlap: Boolean): List<Media> {
    if(!overlap) return raw
    check(previous!=null && raw.firstOrNull()?.id==previous.item.id) { "Gallery moved during paging" }
    return raw.drop(1)
}
