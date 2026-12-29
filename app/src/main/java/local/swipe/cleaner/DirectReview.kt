package local.swipe.cleaner

import java.io.File
import kotlinx.coroutines.*

internal data class FileStamp(val device: Long, val inode: Long, val changed: Long, val links:Long=1L)

internal const val LINKED_FILE="Multiple names point to this file (hard links). StorageFlick blocks deletion because removing one name may free no space."
internal fun FileStamp?.reviewIssue():String? = when {
    this==null || links<1L -> "Cannot verify file identity or size"
    links>1L -> LINKED_FILE
    else -> null
}
internal fun previewAllowed(reason:String?)=reason==null || reason==LINKED_FILE
internal data class DirectPlan(val items: List<Media>, val stamps: Map<String, FileStamp>)
internal enum class Outcome(val label: String) {
    REMOVED("Deleted"), SKIPPED("Skipped · changed or inaccessible"), FAILED("Request failed or could not be confirmed"),
    UNVERIFIED("Android accepted the request. Couldn’t verify the folder."),
    PRESENT("Still listed in the folder. Check the file before trying again."),
    DENIED("Access denied. Check Storage access.")
}
internal data class FileResult(val item: Media, val outcome: Outcome)
internal fun folderOutcome(relative:String, children:Set<String>?):Outcome = when {
    children==null -> Outcome.UNVERIFIED
    "primary:$relative" in children -> Outcome.PRESENT
    else -> Outcome.REMOVED
}

internal fun verifiedRemovals(records:List<FileResult>) =
    records.filter { it.outcome==Outcome.REMOVED }.map { it.item }

internal fun deletionProgress(done:Int,total:Int):String = when {
    done==total -> "Verifying results…"
    else -> "Deleting files… $done of $total processed"
}

internal val Media.relative get() = path + name

internal fun directIssue(item:Media):String? = with(item) {
    when {
        !safeRelative(relative) || (relative.startsWith("Android/",true) && !relative.startsWith("Android/media/",true)) ->
            "System trash or protected location"
        row>=0 || externalKey?.startsWith("x:")!=true || sourceUri==null ||
            name.isBlank() || '/' in name || (path.isNotEmpty() && !path.endsWith('/')) ||
            mediaType(name)!=mime -> "Unsupported file or location"
        bytes<=0 || modified<=0 -> "Size or modification date unavailable"
        else -> null
    }
}

internal fun reviewProblems(items:List<Media>, live:Set<Media>):Map<String,String> {
    val problems=linkedMapOf<String,String>()
    val seen=mutableSetOf<String>()
    for(item in items) {
        val reason=when {
            !item.galleryItem && directIssue(item)!=null -> directIssue(item)
            item !in live -> "Moved, changed or no longer accessible"
            !item.galleryItem && !seen.add(item.relative.lowercase()) -> "Duplicate of another selected path"
            else -> null
        }
        if(reason!=null) problems[item.id]=reason
    }
    return problems
}

internal suspend fun inspectBatch(items:List<Media>, inspect:(Media)->FileStamp?):Pair<DirectPlan?,Map<String,String>> {
    val stamps=mutableMapOf<String,FileStamp>()
    val problems=linkedMapOf<String,String>()
    for(item in items) {
        currentCoroutineContext().ensureActive()
        val stamp=try { inspect(item) }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { null }
        if(stamp==null) problems[item.id]=if(item.sourceUri?.startsWith("file:")==true)
            "File changed or write access unavailable" else "File changed or folder no longer allows deletion"
        else if(stamp.reviewIssue()!=null) problems[item.id]=requireNotNull(stamp.reviewIssue())
        else stamps[item.id]=stamp
    }
    return (if(problems.isEmpty()) DirectPlan(items.toList(),stamps) else null) to problems
}

internal fun directBlock(items: List<Media>): String? = when {
    items.isEmpty() || items.size > MAX_DELETE -> "Select between 1 and $MAX_DELETE files."
    items.any { it.galleryItem } -> "Review gallery files and scanned files separately."
    items.any { directIssue(it)!=null } -> "Some files need attention."
    items.distinctBy { it.id }.size != items.size ||
        items.distinctBy { it.relative.lowercase() }.size != items.size -> "Duplicate files. Refresh the Bin."
    else -> null
}

internal fun checkedFile(root: File, file: File, item: Media): Boolean =
    directBlock(listOf(item)) == null && root.isAbsolute && root.canonicalFile == root &&
        file == File(root, item.relative) && file.canonicalFile == file &&
        file.isFile && file.canRead() && file.length() == item.bytes && file.lastModified() == item.modified

internal suspend fun runDirect(plan: DirectPlan, inspect: (Media) -> FileStamp?,
                               remove: (Media) -> Boolean, report: (FileResult) -> Unit) {
    require(directBlock(plan.items) == null && plan.items.all { it.id in plan.stamps })
    for (item in plan.items) {
        currentCoroutineContext().ensureActive()
        val outcome = try {
            if (plan.stamps.getValue(item.id).links!=1L || inspect(item) != plan.stamps.getValue(item.id)) Outcome.SKIPPED
            else {
                currentCoroutineContext().ensureActive()
                when {
                    !remove(item) -> Outcome.FAILED
                    item.sourceUri?.startsWith("content:")==true -> Outcome.UNVERIFIED
                    else -> Outcome.REMOVED
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { Outcome.DENIED }
        catch (_: Exception) { Outcome.FAILED }
        report(FileResult(item, outcome))
    }
}
