package local.swipe.cleaner

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Stamp(val version: String, val generation: Long)
data class ScanPlan(val since: Long, val start: Long, val current: Boolean)

fun scanPlan(now: Stamp, published: Stamp?, pending: Stamp?, last: Long, rebuild: Boolean): ScanPlan {
    val base=published?.takeIf { !rebuild && it.version==now.version && it.generation<=now.generation }
    return ScanPlan(base?.generation ?: -1,if(now==pending && !rebuild) last else 0L,now==base && pending==null)
}

data class IndexStatus(val label: String="Checking gallery", val running: Boolean=false,
                       val count: Long=0, val elapsed: Long=0)

class GalleryIndex(private val context: Application,private val library: Library) :
    SQLiteOpenHelper(context,"media_index.db",null,2) {
    val trees=TreeScan(context,this)
    val status=MutableStateFlow(IndexStatus())
    private val gate=Mutex()
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        val schema="(_id INTEGER PRIMARY KEY, _size INTEGER, date_added INTEGER, media_type INTEGER, mime_type TEXT, relative_path TEXT, filename TEXT, identity_key TEXT)"
        db.execSQL("CREATE TABLE media$schema")
        db.execSQL("CREATE TABLE staging$schema")
        db.execSQL("CREATE INDEX sizes ON media(_size,_id)")
        db.execSQL("CREATE INDEX dates ON media(date_added,_id)")
        db.execSQL("CREATE INDEX location ON media(relative_path,filename)")
        db.execSQL("CREATE TABLE stats(path TEXT PRIMARY KEY,files INTEGER,bytes INTEGER)")
        db.execSQL("CREATE TABLE stamps(kind TEXT PRIMARY KEY,version TEXT,generation INTEGER,last INTEGER,base INTEGER)")
        installSources(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int,newVersion: Int) {
        if(oldVersion<2) installSources(db)
    }

    // Older builds indexed Samsung Gallery's recycling bin. Prune only cached
    // metadata, including paused scans. Never modify media or saved decisions.
    override fun onOpen(db:SQLiteDatabase) {
        super.onOpen(db)
        if(db.isReadOnly || db.rawQuery("SELECT 1 FROM stamps WHERE kind='safe_paths_v1'",null)
                .use { it.moveToFirst() }) return
        db.transaction {
            for(table in listOf("extras","found","queue")) {
                val rejected=mutableListOf<Long>()
                rawQuery("SELECT rowid,path FROM $table",null).use { cursor ->
                    while(cursor.moveToNext()) {
                        val path=cursor.getString(1)
                        if(path.isNotEmpty() && !safeRelative(path)) rejected+=cursor.getLong(0)
                    }
                }
                compileStatement("DELETE FROM $table WHERE rowid=?").use { remove ->
                    for(row in rejected) {
                        remove.bindLong(1,row)
                        remove.executeUpdateDelete()
                    }
                }
            }
            // Reconcile gallery rows under the new visibility rules on next sync.
            execSQL("DELETE FROM stamps WHERE kind IN ('ready','pending')")
            execSQL("INSERT INTO stamps VALUES('safe_paths_v1','',0,0,0)")
        }
    }

    private fun now()=Stamp(library.version(),library.generation())
    private fun stamp(kind: String)=readableDatabase.rawQuery(
        "SELECT version,generation FROM stamps WHERE kind=?",arrayOf(kind)).use {
        if(it.moveToFirst()) Stamp(it.getString(0),it.getLong(1)) else null
    }
    private fun scalar(sql: String)=readableDatabase.compileStatement(sql).use { it.simpleQueryForLong() }
    fun ready()=library.fullAccess() && stamp("ready")==now()
    private fun treeOnly()= !context.galleryEnabled() && trees.active().isNotEmpty()
    private fun put(kind: String, mark: Stamp,last: Long,base: Long) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO stamps VALUES(?,?,?,?,?)",
            arrayOf<Any>(kind,mark.version,mark.generation,last,base))
    }

    suspend fun sync(rebuild: Boolean=false, pauseAfterBatch: Boolean=false) = gate.withLock {
        val start=nanos()
        if(!library.fullAccess()) {
            status.value=IndexStatus("Limited access · live gallery only")
            return@withLock
        }
        val db=writableDatabase
        val mark=now()
        val pending=stamp("pending")
        val old=stamp("ready")
        val checkpoint=scalar("SELECT COALESCE(MAX(last),0) FROM stamps WHERE kind='pending'")
        val resumeFull=pending==mark && scalar("SELECT base FROM stamps WHERE kind='pending'")==-1L
        val plan=scanPlan(mark,if(resumeFull) null else old,pending,checkpoint,rebuild)
        if(plan.current) {
            status.value=IndexStatus("Index current",count=scalar("SELECT COUNT(*) FROM media"),elapsed=nanos()-start)
            return@withLock
        }
        if(plan.start==0L) db.transaction {
            execSQL("DELETE FROM staging")
            put("pending",mark,0,plan.since)
        }
        var done=scalar("SELECT COUNT(*) FROM staging")
        val operation=when {
            plan.start>0 -> "Resuming"
            plan.since>=0 -> "Updating"
            else -> "Building"
        }
        status.value=IndexStatus(operation,true,done)
        db.compileStatement("INSERT OR REPLACE INTO staging VALUES(?,?,?,?,?,?,?,?)").use { insert ->
            library.scanChanges(mark.version,plan.start,plan.since) { rows ->
                currentCoroutineContext().ensureActive()
                check(library.fullAccess())
                db.transaction {
                    for(m in rows) {
                        insert.bindLong(1,m.row)
                        insert.bindLong(2,m.bytes)
                        insert.bindLong(3,m.added)
                        insert.bindLong(4,if(m.video) 3 else 1)
                        insert.bindString(5,m.mime)
                        insert.bindString(6,m.path)
                        insert.bindString(7,m.name)
                        insert.bindString(8,m.id)
                        insert.executeInsert()
                    }
                    put("pending",mark,rows.last().row,plan.since)
                }
                done+=rows.size
                status.value=IndexStatus(operation,true,done,nanos()-start)
                if(pauseAfterBatch) throw CheckpointReached()
                yield()
            }
        }
        // An edited-row query cannot see removed or newly hidden items.
        val stale=ArrayList<Long>()
        if(plan.since>=0) {
            val live=library.visibleIds()
            db.rawQuery("SELECT _id FROM media",null).use { c ->
                while(c.moveToNext()) if(c.getLong(0) !in live) stale+=c.getLong(0)
            }
        }
        val job=currentCoroutineContext()
        job.ensureActive()
        check(library.fullAccess() && now()==mark)
        db.transaction {
            if(plan.since<0) execSQL("DELETE FROM media")
            else compileStatement("DELETE FROM media WHERE _id=?").use { remove ->
                for(id in stale) { remove.bindLong(1,id); remove.executeUpdateDelete() }
            }
            execSQL("INSERT OR REPLACE INTO media SELECT * FROM staging")
            execSQL("DELETE FROM staging")
            execSQL("DELETE FROM stats")
            execSQL("INSERT INTO stats SELECT relative_path,COUNT(*),SUM(_size) FROM media GROUP BY relative_path")
            job.ensureActive()
            check(library.fullAccess() && now()==mark)
            put("ready",mark,0,plan.since)
            execSQL("DELETE FROM stamps WHERE kind='pending'")
        }
        status.value=IndexStatus("$operation complete · $done processed",false,
            scalar("SELECT COUNT(*) FROM media"),nanos()-start)
    }

    // Only currently authorized roots participate. Prefer the MediaStore row
    // for the exact same physical location. Other copies remain independent.
    private fun extraTable(roots:List<String>, merged:Boolean):String {
        val grants=roots.joinToString(",") { android.database.DatabaseUtils.sqlEscapeString(it) }
        val dedup=if(merged) """AND NOT EXISTS
            (SELECT 1 FROM media m WHERE m.relative_path=e.relative_path AND m.filename=e.filename)""" else ""
        return """(SELECT -e.rowid AS _id,e.bytes AS _size,e.modified/1000 AS date_added,
            CASE WHEN e.mime LIKE 'video/%' THEN 3 WHEN e.mime='$PDF_MIME' THEN 6 WHEN e.mime LIKE 'text/%' THEN 7
                 WHEN e.mime LIKE 'audio/%' THEN 2 WHEN e.mime='$APK_MIME' THEN 9
                 WHEN e.mime LIKE 'image/%' THEN 1 ELSE 8 END AS media_type,
            e.mime AS mime_type,e.relative_path,e.filename,e.identity_key,e.uri,e.modified
            FROM extras e WHERE e.root IN ($grants)
            AND e.rowid=(SELECT MIN(z.rowid) FROM extras z WHERE z.path=e.path AND z.root IN ($grants))
            $dedup)"""
    }

    // Stale metadata is only for checking names, never for preview or deletion.
    fun unavailableFolderRows(ids:Set<String>)=extraRows(trees.active().filter { it!=DEEP_ROOT },
        ids.filter { it.startsWith("x:") },true,checkLive=false)

    private fun extraRows(roots:List<String>, ids:List<String>,includeAliases:Boolean,checkLive:Boolean=true):List<Media> {
        if(roots.isEmpty() || ids.isEmpty()) return emptyList()
        val out=ArrayList<Media>()
        val table=if(includeAliases) {
            val grants=roots.joinToString(",") { android.database.DatabaseUtils.sqlEscapeString(it) }
            "(SELECT -rowid,bytes,modified/1000,CASE WHEN mime LIKE 'video/%' THEN 3 ELSE 1 END,mime,relative_path,filename,identity_key,uri,modified FROM extras WHERE root IN ($grants))"
        } else extraTable(roots,ready())
        for(chunk in ids.chunked(200)) {
            val sql="SELECT * FROM $table WHERE identity_key IN ("+chunk.joinToString(","){"?"}+")"
            readableDatabase.rawQuery(sql,chunk.toTypedArray()).use { c ->
                while(c.moveToNext()) {
                    val path=c.getString(5)
                    val item=Media(c.getLong(0),c.getString(6),c.getLong(1),path.folderName(),path,
                        c.getString(4),c.getInt(3)==3,0,0,0,0,c.getLong(2),"external",0,c.getLong(9),
                        c.getString(8),c.getString(7))
                    if(!checkLive || trees.valid(item)) out+=item
                }
            }
        }
        return out
    }

    // Retain active-source, identity and alias checks. The caller opens and
    // validates each live file once for its stamp, instead of opening it twice.
    internal suspend fun candidatesForInspection(version:String,ids:Collection<String>):List<Media> {
        val (external,standard)=ids.partition { it.startsWith("x:") }
        val rows=if(standard.isEmpty() || !context.galleryEnabled()) emptyList()
            else library.candidatesForInspection(version,standard)
        return if(external.isEmpty()) rows else rows+extraRows(trees.active(),external,false,checkLive=false)
    }

    suspend fun resolve(version:String,ids:Collection<String>,includeAliases:Boolean=false):List<Media> {
        val (external,standard)=ids.partition { it.startsWith("x:") }
        val rows=if(standard.isEmpty() || !context.galleryEnabled()) emptyList() else library.resolve(version,standard)
        return if(external.isEmpty()) rows else rows+extraRows(trees.active(),external,includeAliases)
    }

    // Recover older decisions from locally indexed paths, including inactive sources.
    fun knownGuards(ids:Set<String>):Map<String,String> = buildMap {
        for(chunk in ids.chunked(300)) {
            val args=chunk.toTypedArray()
            val keys=args.joinToString(",") { "?" }
            for(table in listOf("media","extras")) {
                val column=if(table=="media") "_id" else "identity_key"
                val lookup=if(table=="media") args.map { it.substringBefore(':') }.toTypedArray() else args
                val sql="SELECT identity_key,relative_path,filename FROM $table WHERE $column IN ($keys)"
                readableDatabase.rawQuery(sql,lookup).use { c ->
                    while(c.moveToNext()) if(c.getString(0) in ids) put(c.getString(0),pathGuard(c.getString(1).orEmpty()+c.getString(2)))
                }
            }
        }
    }

    fun folders(scanType:Int?=null): List<Folder>? {
        val roots=trees.active()
        if(scanType==null && !ready() && !treeOnly()) return null
        if(scanType!=null && roots.isEmpty()) return emptyList()
        val sql=if(scanType!=null || treeOnly()) {
            val type=if(scanType!=null) "=$scanType" else "IN (1,3)"
            "SELECT relative_path,COUNT(*),SUM(_size) FROM ${extraTable(roots,false)} WHERE media_type $type GROUP BY relative_path ORDER BY SUM(_size) DESC"
        }
            else if(roots.isEmpty()) "SELECT path,files,bytes FROM stats ORDER BY bytes DESC,path"
            else """SELECT path,SUM(files),SUM(bytes) FROM (
                 SELECT path,files,bytes FROM stats UNION ALL
                 SELECT relative_path,COUNT(*),SUM(_size) FROM ${extraTable(roots,true)} WHERE media_type IN (1,3) GROUP BY relative_path)
                 GROUP BY path ORDER BY SUM(bytes) DESC,path"""
        return readableDatabase.rawQuery(sql,null).use { c ->
            buildList { while(c.moveToNext()) add(Folder(c.getString(0),c.getInt(1),c.getLong(2))) }
        }
    }

    private fun combinedTable(): String {
        val roots=trees.active()
        if(treeOnly()) return extraTable(roots,false)
        return if(roots.isEmpty()) "media" else """(SELECT * FROM media UNION ALL
            SELECT _id,_size,date_added,media_type,mime_type,relative_path,filename,identity_key
            FROM ${extraTable(roots,true)})"""
    }

    fun gifSummary(filters:Filters,excluded:Set<String>):String? {
        if(!ready() && !treeOnly()) return null
        val plan=filters.pageAfter(null,indexed=true)
        val where=plan.where.replace("_id > 0","_id <> 0")
        var images=0
        var clips=0
        var reviewed=0
        readableDatabase.rawQuery("SELECT media_type,identity_key,relative_path FROM ${combinedTable()} WHERE $where",
            plan.args.toTypedArray()).use { rows ->
            while(rows.moveToNext()) {
                if(filters.paths.isNotEmpty() && rows.getString(2) !in filters.paths) continue
                if(rows.getInt(0)==3) clips++ else images++
                if(rows.getString(1) in excluded) reviewed++
            }
        }
        return "Indexed · $images GIFs · $clips WhatsApp clips · $reviewed reviewed"
    }

    suspend fun page(version: String,after: PageAnchor?, excluded: Set<String>,target: Int,filters: Filters): Page? {
        val scanType=filters.kind.scanType
        if(after?.indexed==false || (scanType==null && !ready() && !treeOnly())) return null
        val table=if(scanType!=null) {
            val roots=trees.active()
            if(roots.isEmpty()) return Page(emptyList(),null)
            extraTable(roots,false)
        } else combinedTable()
        val query=filters.pageAfter(after?.item,indexed=true)
        val rule=query.where.replace("_id > 0","_id <> 0")
        val job=currentCoroutineContext()
        val cards=ArrayList<Media>()
        readableDatabase.rawQuery("SELECT identity_key,relative_path FROM $table WHERE $rule ORDER BY ${query.sort}",
            query.args.toTypedArray()).use { c ->
            while(cards.size<target) {
                val ids=ArrayList<String>()
                while(ids.size<target-cards.size && c.moveToNext()) {
                    job.ensureActive()
                    val id=c.getString(0)
                    if(id !in excluded && (filters.paths.isEmpty() || c.getString(1) in filters.paths)) ids+=id
                }
                if(ids.isEmpty()) break
                val byKey=resolve(version,ids).associateBy { it.id }
                for(id in ids) {
                    val item=byKey[id]
                    if(item==null) {
                        if(id.startsWith("x:")) continue
                        return null
                    }
                    if(!filters.accepts(item)) return null
                    cards+=item
                }
            }
        }
        if(scanType==null && !ready() && !treeOnly()) return null
        return Page(cards,if(cards.size==target) PageAnchor(cards.last(),0,true,version) else null)
    }
}

class CheckpointReached: Exception()
