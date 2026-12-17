package local.swipe.cleaner

import java.io.File
import kotlinx.coroutines.*

internal data class FileStamp(val device: Long, val inode: Long, val changed: Long)
internal data class DirectPlan(val items: List<Media>, val stamps: Map<String, FileStamp>)
internal enum class Outcome(val label: String) {
    REMOVED("Deleted"), SKIPPED("Skipped · changed or inaccessible"), FAILED("Failed or unverified")
}
internal data class FileResult(val item: Media, val outcome: Outcome)
internal val Media.relative get() = path + name

internal fun directBlock(items: List<Media>): String? = when {
    items.isEmpty() || items.size > MAX_DELETE -> "Select between 1 and $MAX_DELETE files."
    items.any { it.galleryItem } -> "Review gallery files separately. They use Android confirmation."
    items.any { it.row >= 0 || it.externalKey?.startsWith("x:") != true || it.sourceUri == null ||
        it.bytes <= 0 || it.modified <= 0 || it.name.isBlank() || '/' in it.name ||
        (it.path.isNotEmpty() && !it.path.endsWith('/')) || !safeRelative(it.relative) ||
        mediaType(it.name) != it.mime || (it.relative.startsWith("Android/",true) &&
            !it.relative.startsWith("Android/media/",true)) } -> "Unsupported or protected item. Uncheck it to continue."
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
            if (inspect(item) != plan.stamps.getValue(item.id)) Outcome.SKIPPED
            else {
                currentCoroutineContext().ensureActive()
                if (remove(item)) Outcome.REMOVED else Outcome.FAILED
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { Outcome.FAILED }
        report(FileResult(item, outcome))
    }
}
