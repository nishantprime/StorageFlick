package local.swipe.cleaner

import kotlin.math.abs

enum class Choice { BIN, LATER, KEEP }

const val LATER_WINDOW_MS = 48L * 60 * 60 * 1000

fun activeSnoozes(saved:Map<String,Long>, permanent:Map<String,Choice>, now:Long) =
    saved.filter { (id,until) -> until>now && id !in permanent }

enum class PreviewStatus {
    LOADING, READY, UNAVAILABLE;

    fun allows(choice: Choice, video: Boolean = false): Boolean = when(this) {
        LOADING -> false
        READY -> true
        UNAVAILABLE -> video || choice == Choice.LATER
    }
}

// Never pass an unverified or out-of-order card to the database. A failed
// transaction throws before the new deck can be published.
suspend fun Deck.commitCard(
    card: Media,
    resolve: suspend (Media) -> Media?,
    change: (Deck) -> Deck,
    save: (Deck, Deck) -> Unit
): Deck? {
    if (remaining.firstOrNull() != card || resolve(card) != card) return null
    val next = change(this)
    save(this, next)
    return next
}

// Identity is scoped to the primary volume. An edit or media database rebuild
// requires a fresh review even if Android recycles a row number.
data class Media(
    val row: Long, val name: String, val bytes: Long, val folder: String,
    val path: String, val mime: String, val video: Boolean,
    val width: Int, val height: Int, val duration: Long,
    val taken: Long, val added: Long, val version: String,
    val generation: Long, val modified: Long,
    val sourceUri: String?=null, val externalKey:String?=null
) {
    val pdf get() = mime == PDF_MIME && sourceUri != null
    val textFile get() = sourceUri != null && mime in textTypes
    val audio get() = sourceUri!=null && mime.startsWith("audio/")
    val archive get() = sourceUri!=null && mime in archiveTypes.values
    val apk get() = sourceUri!=null && mime==APK_MIME
    val template get() = audio || archive || apk
    val document get() = pdf || textFile
    val externalView get() = document || archive
    val playable get() = video || audio
    val playLabel get() = if(audio) "Play audio" else "Play video"
    val formatLabel get() = name.substringAfterLast('.').uppercase()
    val id = externalKey ?: mediaKey(row,video,generation,modified,bytes,version)
    val gif get() = !video && (mime.equals("image/gif",true) || name.endsWith(".gif",true))
    val animationClip get() = video && (mime.equals("video/mp4",true) || name.endsWith(".mp4",true)) &&
        path.split('/').any { segment -> animationFolders.any { it.equals(segment,true) } }
}

fun mediaKey(row: Long, video: Boolean, generation: Long, modified: Long, bytes: Long, version: String) =
    "$row:$video:$generation:$modified:$bytes:$version"

fun direction(x: Float, y: Float, threshold: Float): Choice? = when {
    -y >= threshold && -y > abs(x) -> Choice.KEEP
    abs(x) < threshold || abs(x) < abs(y) -> null
    x < 0 -> Choice.BIN
    else -> Choice.LATER
}

data class GoalProgress(val queued:Long,val target:Long) {
    val reached get()=queued>=target
    val fraction get()=(queued.toDouble()/target).coerceIn(0.0,1.0).toFloat()
}

data class Deck(
    val catalog: List<Media>,
    val decisions: Map<String, Choice> = emptyMap(),
    val history: List<String> = emptyList(),
    val selected: Set<String> = emptySet(),
    val filters: Filters = Filters(),
    val snoozes: Map<String,Long> = emptyMap()
) {
    val remaining = catalog.filter { it.id !in decisions && filters.accepts(it) }
        .sortedWith(filters.order.comparator)
    val bin = catalog.filter { decisions[it.id] == Choice.BIN }
    val goalProgress = if(filters.goalMb>0) GoalProgress(bin.sumOf { it.bytes },filters.goalMb*1_000_000L) else null
    val binCount = decisions.values.count { it == Choice.BIN }
    val unavailable = binCount - bin.size
    fun unavailableIds()=decisions.filterValues { it==Choice.BIN }.keys - bin.map { it.id }.toSet()
    fun dismissMissing(ids:Set<String>):Deck {
        val missing=ids.intersect(unavailableIds())
        return copy(decisions=decisions-missing,selected=selected-missing,history=history-missing)
    }
    val checked = bin.filter { it.id in selected }
    val kept = decisions.values.count { it == Choice.KEEP }
    val later = decisions.values.count { it == Choice.LATER }
    val durable get() = decisions.filterValues { it != Choice.LATER }

    val nextReturn = snoozes.values.minOrNull()

    fun decide(id: String, choice: Choice, now: Long = System.currentTimeMillis()): Deck {
        if (remaining.firstOrNull()?.id != id) return this
        val deadlines=if(choice==Choice.LATER) snoozes+(id to now+LATER_WINDOW_MS) else snoozes
        return copy(decisions = decisions + (id to choice), history = (history + id).takeLast(100),
            snoozes=deadlines)
    }

    fun undo(): Deck {
        val last = history.lastOrNull() ?: return this
        return copy(decisions = decisions - last, history = history.dropLast(1), selected = selected - last,
            snoozes=if(last in snoozes) snoozes-last else snoozes)
    }

    fun toggle(id: String): Deck = when {
        bin.none { it.id == id } -> this
        id in selected -> copy(selected = selected - id)
        else -> copy(selected = selected + id)
    }

    fun selectAll() = copy(selected = if (checked.size == bin.size) emptySet() else bin.map { it.id }.toSet())

    fun narrowSelection(gallery:Boolean) = copy(selected=checked.asSequence()
        .filter { it.galleryItem==gallery }.map { it.id }.toSet())

    fun restore(id: String) = if (bin.none { it.id == id }) this else
        copy(decisions = decisions - id, selected = selected - id, history = emptyList())

    fun restoreUnchecked() = copy(
        decisions = decisions - bin.filterNot { it.id in selected }.map { it.id }.toSet(),
        history = emptyList()
    )

    fun resetKept() = copy(decisions = decisions.filterValues { it != Choice.KEEP }, history = emptyList())
    fun revisit() = copy(decisions = durable, history = emptyList(),snoozes=emptyMap())
}
