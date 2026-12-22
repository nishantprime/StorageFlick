package local.swipe.cleaner

val animationFolders=listOf("WhatsApp Animated Gifs","WhatsApp Business Animated Gifs")

enum class MediaKind(val title: String, val scanType:Int?=null) {
    ALL("Photos & videos"), PHOTOS("Photos"), VIDEOS("Videos"), GIFS("GIFs"), PDFS("PDFs",6), TEXT("Text files",7),
    AUDIO("Audio",2), ARCHIVES("Archives",8), APKS("APKs",9)
}

enum class Order(val title: String, val column: String, val descending: Boolean) {
    NEWEST("Newest", "date_added", true),
    OLDEST("Oldest", "date_added", false),
    LARGEST("Largest", "_size", true),
    SMALLEST("Smallest", "_size", false);

    fun value(item: Media): Long = if (column=="_size") item.bytes else item.added
    val sql: String get() {
        val dir=if(descending) "DESC" else "ASC"
        return "$column $dir, _id $dir"
    }
    val comparator: Comparator<Media> get() {
        val ascending=compareBy<Media> { value(it) }.thenBy { it.row }
        return if(descending) ascending.reversed() else ascending
    }
}

data class Selection(val where: String, val args: List<String>, val sort: String)

data class Filters(
    val order: Order = Order.NEWEST,
    val kind: MediaKind = MediaKind.ALL,
    val paths: Set<String> = emptySet(),
    val minimumMb: Long = 0,
    val goalMb: Long = 0
) {
    val minimumBytes get() = minimumMb * 1_000_000L
    val restricted get() = kind!=MediaKind.ALL || paths.isNotEmpty() || minimumMb>0
    fun accepts(media: Media): Boolean {
        if (media.bytes<minimumBytes || (paths.isNotEmpty() && media.path !in paths)) return false
        return when(kind) {
            MediaKind.PDFS -> media.pdf
            MediaKind.TEXT -> media.textFile
            MediaKind.AUDIO -> media.audio
            MediaKind.ARCHIVES -> media.archive
            MediaKind.APKS -> media.apk
            MediaKind.ALL -> !media.document && !media.template
            MediaKind.PHOTOS -> !media.video && !media.gif && !media.document && !media.template
            MediaKind.VIDEOS -> media.video
            MediaKind.GIFS -> media.gif || media.animationClip
        }
    }

    fun pageAfter(last: Media?, indexed:Boolean=false): Selection {
        val rules=mutableListOf("_id > 0")
        val args=mutableListOf<String>()
        val filename=if(indexed) "filename" else "_display_name"
        when (kind) {
            MediaKind.ALL -> if(indexed) rules+="media_type IN (1,3)"
            MediaKind.PDFS, MediaKind.TEXT, MediaKind.AUDIO, MediaKind.ARCHIVES, MediaKind.APKS -> rules+=if(indexed) "media_type=${kind.scanType}" else "_id < 0"
            MediaKind.PHOTOS -> rules+="media_type=1 AND (mime_type IS NULL OR mime_type NOT LIKE 'image/gif') AND ($filename IS NULL OR $filename NOT LIKE '%.gif')"
            MediaKind.VIDEOS -> rules+="media_type=3"
            MediaKind.GIFS -> {
                val locations=animationFolders.joinToString(" OR ") {
                    args+=listOf("$it/%", "%/$it/%","$it","%/$it")
                    "(relative_path LIKE ? OR relative_path LIKE ? OR relative_path LIKE ? OR relative_path LIKE ?)"
                }
                val image="media_type=1 AND (mime_type LIKE 'image/gif' OR $filename LIKE '%.gif')"
                val clip="media_type=3 AND (mime_type LIKE 'video/mp4' OR $filename LIKE '%.mp4') AND ($locations)"
                rules+="(($image) OR ($clip))"
            }
        }
        if (minimumMb>0) {
            rules+="_size >= ?"
            args+=minimumBytes.toString()
        }
        // Keep the parameter list bounded. accepts() also checks paths when a
        // provider returns extra rows, including rows without a relative path.
        if (paths.size in 1..250 && "" !in paths) {
            rules+="relative_path IN ("+paths.joinToString(",") { "?" }+")"
            args+=paths
        }
        if(last!=null) {
            val sign=if(order.descending) "<" else ">"
            val col=order.column
            rules+="($col $sign ? OR ($col = ? AND _id $sign ?))"
            val value=order.value(last).toString()
            args+=listOf(value,value,last.row.toString())
        }
        return Selection(rules.joinToString(" AND "),args,order.sql)
    }

    fun withGoal(mb:Long) = copy(goalMb=mb,order=if(mb>0) Order.LARGEST else order)

    val summary get() = buildList {
        add(order.title)
        if (kind!=MediaKind.ALL) add(kind.title)
        if (minimumMb>0) add("$minimumMb MB+")
        if (paths.size==1) add(paths.first().folderName())
        if (paths.size>1) add("${paths.size} folders")
        if (goalMb>0) add("Goal ${(goalMb*1_000_000L).mb()}")
    }.joinToString(" · ")
}

fun String.folderName() = trimEnd('/').substringAfterLast('/').ifBlank { "Storage" }
data class Folder(val path: String, val count: Int, val bytes: Long)

class FolderTotals {
    private val totals=mutableMapOf<String,Folder>()
    fun add(path: String, bytes: Long) {
        val old=totals[path]
        totals[path]=Folder(path,(old?.count ?: 0)+1,(old?.bytes ?: 0L)+bytes)
    }
    fun sorted()=totals.values.sortedWith(compareByDescending<Folder> { it.bytes }.thenBy { it.path })
}
