package local.swipe.cleaner

import android.database.sqlite.SQLiteDatabase
import android.os.Debug
import kotlinx.coroutines.*
import kotlin.math.ceil

fun percentile(values: List<Long>, fraction: Double): Long? {
    if (values.isEmpty()) return null
    return values.sorted()[(ceil(values.size*fraction).toInt()-1).coerceIn(values.indices)]
}

fun nanos() = System.nanoTime()
fun ms(value: Long) = "%.2f ms".format(value/1_000_000.0)

// Anonymous timings only. No identifiers, paths or images in the report.
object Performance {
    private val samples=linkedMapOf<String,ArrayDeque<Long>>()
    private var started=0L
    @Volatile var swiping=false

    @Synchronized fun sample(label: String, elapsed: Long) {
        if(elapsed<0) return
        val values=samples.getOrPut(label) { ArrayDeque() }
        if(values.size>=240) values.removeFirst()
        values.addLast(elapsed)
    }
    fun resumed() { started=nanos() }
    fun firstCard() {
        if(started==0L) return
        sample("Resume to card ready",nanos()-started)
        started=0L
    }
    @Synchronized fun snapshot() = samples.map { (label,values) ->
        val p50=percentile(values,.5)!!
        val p95=percentile(values,.95)!!
        "$label (${values.size})\n${ms(p50)}   /   ${ms(p95)}"
    }
    @Synchronized fun reset() { samples.clear() }
}

private class Disagreement(reason: String): Exception(reason)
private class TrialLimit: Exception()

// Uses only RAM and is scoped to a single foreground benchmark.
private class TrialIndex(private val db: SQLiteDatabase) {
    suspend fun build(library: Library, version: String, excluded: Set<String>): Pair<Int,Int> {
        db.execSQL("CREATE TABLE trial(_id INTEGER PRIMARY KEY, _size INTEGER, date_added INTEGER, identity_key TEXT)")
        val statement=db.compileStatement("INSERT INTO trial VALUES(?,?,?,?)")
        var total=0
        var eligible=0
        statement.use { insert ->
            db.beginTransaction()
            try {
                library.scanKeys(version) { id,bytes,added,key ->
                    total++
                    if (total>150_000) throw TrialLimit()
                    if(key !in excluded) {
                        insert.bindLong(1,id)
                        insert.bindLong(2,bytes)
                        insert.bindLong(3,added)
                        insert.bindString(4,key)
                        insert.executeInsert()
                        eligible++
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        currentCoroutineContext().ensureActive()
        db.execSQL("CREATE INDEX sizes ON trial(_size,_id)")
        db.execSQL("CREATE INDEX dates ON trial(date_added,_id)")
        return total to eligible
    }

    fun bytes(): Long = db.compileStatement("PRAGMA page_count").use { it.simpleQueryForLong() } *
        db.compileStatement("PRAGMA page_size").use { it.simpleQueryForLong() }

    suspend fun read(library: Library, version: String, filters: Filters, offset: Int, limit: Int): List<Media> {
        val plan=filters.pageAfter(null)
        val ids=mutableListOf<String>()
        db.rawQuery("SELECT identity_key FROM trial WHERE ${plan.where} ORDER BY ${plan.sort} LIMIT $limit OFFSET $offset",
            plan.args.toTypedArray()).use { c -> while(c.moveToNext()) ids+=c.getString(0) }
        // Include the cost of fetching and validating the actual card metadata.
        val rows=library.resolve(version,ids).associateBy { it.id }
        return ids.map { rows[it] ?: throw Disagreement("${filters.order.title} lookup resolved ${rows.size} of ${ids.size} items.") }
    }
}

data class TrialResult(val report: String)
private suspend fun <T> timed(action: suspend ()->T): Pair<T,Long> {
    currentCoroutineContext().ensureActive()
    val start=nanos()
    val result=action()
    return result to (nanos()-start)
}

private fun processMemory() = "%.1f MiB".format(Debug.getPss()/1024.0)

suspend fun compareQueries(library: Library, excluded: Set<String>, progress: suspend (String)->Unit): TrialResult {
    val before=processMemory()
    val version=library.version()
    val generation=library.generation()
    val output=StringBuilder()
    try {
        progress("Counting accessible media and timing folders…")
        val (folderStats,folderTime)=timed {
            val folders=library.folders()
            folders.size to folders.sumOf { it.count }
        }
        output.appendLine("${folderStats.second} accessible files · ${folderStats.first} folders")
        output.appendLine("Folder totals  ${ms(folderTime)}")
        SQLiteDatabase.create(null as SQLiteDatabase.CursorFactory?).use { db ->
            val index=TrialIndex(db)
            progress("Building a temporary size and date index…")
            val (counts,buildTime)=timed { index.build(library,version,excluded) }
            if(counts.first!=folderStats.second) throw Disagreement("Scan counts changed from ${folderStats.second} to ${counts.first}.")
            output.appendLine("${counts.second} unreviewed files")
            output.appendLine("Index build  ${ms(buildTime)}")
            output.appendLine("SQLite pages  %.2f MiB".format(index.bytes()/1048576.0))
            output.appendLine("Process PSS  $before before · ${processMemory()} with index")
            if(counts.second==0) {
                if(version!=library.version() || generation!=library.generation()) throw Disagreement("Gallery changed during scan.")
                return TrialResult(output.toString()+"No unreviewed files to compare.")
            }
            output.appendLine("\nMedian of 3 runs · direct / indexed")
            for(order in Order.entries) {
                val filters=Filters(order=order)
                val first=mutableListOf<Long>()
                val next=mutableListOf<Long>()
                val indexed=mutableListOf<Long>()
                val more=mutableListOf<Long>()
                var rows=0
                var following=0
                repeat(3) { round ->
                    progress("${order.title} first · pass ${round+1} of 3")
                    var anchor: PageAnchor?=null
                    suspend fun matchPage(offset: Int, count: Int, a: MutableList<Long>, b: MutableList<Long>): List<Media> {
                        suspend fun direct()=timed {
                            val page=library.page(version,anchor,excluded,count,filters)
                            anchor=page.after
                            page.cards
                        }
                        suspend fun cached()=timed { index.read(library,version,filters,offset,count) }
                        val x: Pair<List<Media>,Long>
                        val y: Pair<List<Media>,Long>
                        if(round%2==0) { x=direct(); y=cached() } else { y=cached(); x=direct() }
                        if (x.first!=y.first) {
                            val i=x.first.zip(y.first).indexOfFirst { it.first!=it.second }
                            val details=if(i<0) "length" else {
                                val direct=x.first[i]
                                val trial=y.first[i]
                                val sorted=x.first.zipWithNext().all { (u,v)->order.comparator.compare(u,v)<0 }
                                val sameValue=order.value(direct)==order.value(trial)
                                "position ${i+1}, tied=$sameValue, direct sorted=$sorted, same identity=${direct.id==trial.id}"
                            }
                            throw Disagreement("${order.title} page $count, mismatch at $details. Counts ${x.first.size} / ${y.first.size}.")
                        }
                        a+=x.second
                        b+=y.second
                        return x.first
                    }
                    val head=matchPage(0,10,first,indexed)
                    rows=head.size
                    if(counts.second>10 && head.isNotEmpty()) {
                        following=matchPage(head.size,50,next,more).size
                    }
                    if(rows+following!=minOf(60,counts.second)) throw Disagreement("${order.title} page coverage mismatch.")
                }
                fun compare(a: List<Long>,b: List<Long>) = ms(percentile(a,.5)!!)+"  /  "+ms(percentile(b,.5)!!)
                output.appendLine("\n${order.title} first")
                output.appendLine("First $rows   ${compare(first,indexed)}")
                if(following>0) output.appendLine("Next $following   ${compare(next,more)}")
            }
            if(version!=library.version() || generation!=library.generation()) throw Disagreement("All sampled pages matched, but the gallery changed.")
            output.appendLine("\nEvery sampled page matched in order and metadata.")
        }
    } catch (_: TrialLimit) {
        return TrialResult("More than 150,000 items. Stopped the temporary test to limit memory use. This limit does not affect normal review.")
    } catch (e: Disagreement) {
        val stable=version==library.version() && generation==library.generation()
        return TrialResult("Comparison stopped. ${e.message} Stable generation=$stable. Timings discarded.")
    }
    return TrialResult(output.toString())
}
