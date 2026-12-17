package local.swipe.cleaner

// Both storage routes require an in-memory, single-use approval tied to the exact reviewed files.
internal class DeleteConfirmation(files: List<Media>) {
    private val snapshot = files.toList()
    private enum class Stage { REVIEW, FINAL, APPROVED, CLOSED }
    private var stage=Stage.REVIEW

    fun advance() {
        if(stage==Stage.REVIEW) stage=Stage.FINAL
    }

    fun approve(acknowledged: Boolean): Boolean {
        if(!acknowledged || stage!=Stage.FINAL) return false
        stage=Stage.APPROVED
        return true
    }

    fun consume(files: List<Media>): Boolean {
        val accepted=stage==Stage.APPROVED && snapshot.isNotEmpty() && snapshot==files
        stage=Stage.CLOSED
        return accepted
    }
}

const val MAX_DELETE = 2000
val Media.galleryItem get() = row > 0 && externalKey == null && sourceUri == null

fun deletionBlock(items: List<Media>): String? = when {
    items.isEmpty() -> "Select gallery items first."
    items.size > MAX_DELETE -> "Select up to $MAX_DELETE files at a time."
    items.any { !it.galleryItem } -> "Review gallery items separately from files found by scanning."
    items.distinctBy { it.row }.size != items.size -> "Duplicate gallery entries. Refresh the Bin."
    else -> null
}

fun canSubmit(items: List<Media>, current: Deck, saved: Map<String,Choice>, live: List<Media>): Boolean =
    deletionBlock(items) == null && items == current.checked &&
        items.all { saved[it.id] == Choice.BIN } &&
        live.size == items.size && live.toSet() == items.toSet()

fun verifiedGone(items: List<Media>, approved: Boolean, present: Set<Long>): Set<String> =
    if (!approved || deletionBlock(items) != null) emptySet()
    else items.filterNot { it.row in present }.mapTo(mutableSetOf()) { it.id }
