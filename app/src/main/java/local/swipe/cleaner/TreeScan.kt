package local.swipe.cleaner

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.core.net.toUri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

const val DEEP_ROOT="device"
fun safeRelative(path: String): Boolean {
    val parts=path.trimEnd('/').split('/')
    // Walk Android itself to reach Android/media, never the system-managed siblings.
    if(parts.size>1 && parts[0].equals("Android",true) && !parts[1].equals("media",true)) return false
    return parts.none { it.isBlank() || it=="." || it==".." || '\\' in it ||
        it.equals(".Trash",true) || it.startsWith(".trashed-",true) || it.startsWith(".pending-",true) }
}
fun containsPath(root: String, child: String)=root.equals(child,true) || child.startsWith(root.trimEnd('/')+"/",true)
fun overlappingFolder(next:ScanRoot, existing:List<ScanRoot>)=existing.firstOrNull {
    it.key!=next.key && (containsPath(it.path,next.path) || containsPath(next.path,it.path))
}

fun mediaType(name: String): String? = when(val ext=name.substringAfterLast('.',"").lowercase()) {
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "flac" -> "audio/flac"
    "m4a" -> "audio/mp4"
    "apk" -> APK_MIME
    "pdf" -> PDF_MIME
    "txt" -> "text/plain"
    "csv" -> "text/csv"
    "md" -> "text/markdown"
    "jpg","jpeg" -> "image/jpeg"
    "png","gif","webp","heic","heif","avif","bmp" -> "image/$ext"
    "mp4","webm" -> "video/$ext"
    "mkv" -> "video/x-matroska"
    "mov" -> "video/quicktime"
    "3gp" -> "video/3gpp"
    "m4v" -> "video/mp4"
    else -> archiveTypes[ext]
}

data class Found(val relative: String,val uri: String,val directory: Boolean,val size: Long,val changed: Long)
data class ScanStatus(val message:String="No additional scan yet",val running:Boolean=false,
    val dirs:Long=0,val files:Long=0,val skipped:Long=0,val elapsed:Long=0,val failed:Boolean=false)
data class ScanRoot(val key:String,val path:String,val writable:Boolean=false) {
    val usable get() = !BuildConfig.DEEP_SCAN || writable
}

internal val folderFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
    (if(BuildConfig.DEEP_SCAN) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)

internal fun acceptsFolderGrant(flags:Int) = flags and folderFlags == folderFlags

fun installSources(db:SQLiteDatabase) {
    val schema="(root TEXT,path TEXT,uri TEXT,bytes INTEGER,modified INTEGER,mime TEXT,identity_key TEXT,relative_path TEXT,filename TEXT, PRIMARY KEY(root,path))"
    db.execSQL("CREATE TABLE extras$schema")
    db.execSQL("CREATE TABLE found$schema")
    db.execSQL("CREATE UNIQUE INDEX extra_keys ON extras(identity_key)")
    db.execSQL("CREATE INDEX extra_paths ON extras(path)")
    db.execSQL("CREATE TABLE queue(root TEXT,path TEXT,done INTEGER,PRIMARY KEY(root,path))")
    db.execSQL("CREATE TABLE scans(root TEXT PRIMARY KEY,dirs INTEGER,files INTEGER,skipped INTEGER,finished INTEGER)")
}

class TreeScan(private val app:Context,private val index:GalleryIndex) {
    val state=MutableStateFlow(ScanStatus())
    private val lock=Mutex()
    private val resolver=app.contentResolver
    private val db get()=index.writableDatabase

    suspend fun restoreReport()=lock.withLock {
        if(state.value!=ScanStatus()) return@withLock
        val sources=active()
        if(sources.isEmpty()) return@withLock
        val args=sources.toTypedArray()
        val keys=args.joinToString(",") { "?" }
        val sql="""SELECT root,dirs,files,skipped,finished FROM scans WHERE root IN ($keys)
            ORDER BY rowid DESC LIMIT 1"""
        db.rawQuery(sql,args).use { c ->
            if(c.moveToFirst()) {
                val root=c.getString(0)
                val complete=c.getInt(4)==1
                val source=if(root==DEEP_ROOT) "Device" else "Folder"
                val report=db.rawQuery("SELECT COUNT(*),COALESCE(SUM(bytes),0) FROM extras WHERE root=?",arrayOf(root)).use {
                    it.moveToFirst()
                    "${it.getLong(0)} listed · ${it.getLong(1).mb()}"
                }
                val message=if(complete) "$source · saved scan · $report" else "$source · paused, tap Scan to resume"
                state.compareAndSet(ScanStatus(),ScanStatus(message,false,c.getLong(1),c.getLong(2),c.getLong(3)))
            }
        }
    }

    private fun root(uri: Uri): ScanRoot {
        require(uri.authority=="com.android.externalstorage.documents")
        val id=Docs.getTreeDocumentId(uri)
        require(id.startsWith("primary:"))
        val relative=id.removePrefix("primary:").trimEnd('/')
        require(safeRelative(relative))
        return ScanRoot(uri.toString(),relative)
    }
    fun roots():List<ScanRoot> = resolver.persistedUriPermissions.filter { it.isReadPermission }
        .mapNotNull { grant -> runCatching { root(grant.uri).copy(writable=grant.isWritePermission) }.getOrNull() }
    fun add(uri:Uri, offered:Int): ScanRoot {
        if(!acceptsFolderGrant(offered)) throw SecurityException()
        val next=root(uri)
        val conflict=overlappingFolder(next,roots())
        if(conflict!=null) throw FolderConflict(conflict.path)
        resolver.takePersistableUriPermission(uri,folderFlags)
        return roots().firstOrNull { it.key==next.key && it.usable } ?: throw SecurityException()
    }

    fun active():List<String> = when(app.browseMode()) {
        Mode.FOLDERS -> roots().filter { it.usable }.map { it.key }
        Mode.DEEP -> if(deepGranted()) roots().filter { it.usable }.map { it.key }+DEEP_ROOT else emptyList()
        else -> emptyList()
    }
    private suspend fun children(root:ScanRoot,path:String,emit:suspend (Found)->Unit) {
        if(root.key==DEEP_ROOT) return scanDirectory(path,emit)
        val tree=root.key.toUri()
        val list=Docs.buildChildDocumentsUriUsingTree(tree,"primary:$path")
        val projection=arrayOf(Doc.COLUMN_DOCUMENT_ID,Doc.COLUMN_MIME_TYPE,Doc.COLUMN_SIZE,Doc.COLUMN_LAST_MODIFIED,Doc.COLUMN_FLAGS)
        val c=resolver.query(list,projection,null,null,null) ?: error("Provider unavailable")
        c.use {
            while(c.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val doc=c.getString(0) ?: continue
                if(!doc.startsWith("primary:")) continue
                val relative=doc.removePrefix("primary:")
                if(!safeRelative(relative) || relative.substringBeforeLast('/',"")!=path) continue
                val folder=c.getString(1)==Doc.MIME_TYPE_DIR
                if(!folder && mediaType(relative)==null) continue
                if(!folder && BuildConfig.DEEP_SCAN && c.getInt(4) and Doc.FLAG_SUPPORTS_DELETE == 0) continue
                val uri=Docs.buildDocumentUriUsingTree(tree,doc)
                emit(Found(relative,uri.toString(),folder,c.getLong(2),c.getLong(3)))
            }
            check(!c.extras.getBoolean(android.provider.DocumentsContract.EXTRA_LOADING,false))
        }
    }

    private fun batch(root:ScanRoot,items:List<Found>) {
        if(items.isEmpty()) return
        val digest=MessageDigest.getInstance("SHA-256")
        db.transaction {
            compileStatement("INSERT OR REPLACE INTO found VALUES(?,?,?,?,?,?,?,?,?)").use { add ->
                for(f in items) {
                    if(f.directory) {
                        execSQL("INSERT OR IGNORE INTO queue VALUES(?,?,0)",arrayOf(root.key,f.relative))
                        continue
                    }
                    val mime=mediaType(f.relative) ?: continue
                    if(f.size<=0 || (BuildConfig.DEEP_SCAN && f.changed<=0)) continue
                    val name=f.relative.substringAfterLast('/')
                    val hash=digest.digest((root.key+"\u0000"+f.relative).toByteArray())
                    val id="x:"+android.util.Base64.encodeToString(hash,android.util.Base64.NO_WRAP)+":${f.size}:${f.changed}"
                    add.bindString(1,root.key)
                    add.bindString(2,f.relative)
                    add.bindString(3,f.uri)
                    add.bindLong(4,f.size)
                    add.bindLong(5,f.changed)
                    add.bindString(6,mime)
                    add.bindString(7,id)
                    add.bindString(8,f.relative.dropLast(name.length))
                    add.bindString(9,name)
                    add.executeInsert()
                }
            }
        }
    }

    suspend fun run(root:ScanRoot, fresh:Boolean=false) = lock.withLock {
        check(root.key in active())
        db.execSQL("CREATE INDEX IF NOT EXISTS next_dir ON queue(root,done)")
        val start=nanos()
        val previous=db.rawQuery("SELECT dirs,skipped,finished FROM scans WHERE root=?",arrayOf(root.key)).use {
            if(it.moveToFirst() && it.getInt(2)==0 && !fresh) it.getLong(0) to it.getLong(1) else null
        }
        if(previous==null) db.transaction {
            execSQL("DELETE FROM queue WHERE root=?",arrayOf(root.key))
            execSQL("DELETE FROM found WHERE root=?",arrayOf(root.key))
            execSQL("INSERT INTO queue VALUES(?,?,0)",arrayOf(root.key,root.path))
            execSQL("INSERT OR REPLACE INTO scans VALUES(?,0,0,0,0)",arrayOf(root.key))
        }
        var dirs=previous?.first ?: 0
        var skipped=previous?.second ?: 0
        fun count()=db.rawQuery("SELECT COUNT(*) FROM found WHERE root=?",arrayOf(root.key)).use { it.moveToFirst();it.getLong(0) }
        var files=count()
        var lastUpdate=0L
        while(true) {
            currentCoroutineContext().ensureActive()
            val path=db.rawQuery("SELECT path FROM queue WHERE root=? AND done=0 ORDER BY rowid LIMIT 1",arrayOf(root.key))
                .use { if(it.moveToFirst()) it.getString(0) else null } ?: break
            val buffer=ArrayList<Found>(250)
            try {
                children(root,path) { entry ->
                    buffer+=entry
                    if(buffer.size>=250) {
                        batch(root,buffer)
                        buffer.clear()
                        state.value=ScanStatus("Scanning",true,dirs,count(),skipped,nanos()-start)
                        yield()
                    }
                }
                batch(root,buffer)
            } catch(e:Exception) {
                if(e !is SecurityException && e !is java.io.IOException) throw e
                if(path==root.path || root.key !in active()) throw e
                skipped++
            }
            dirs++
            db.transaction {
                execSQL("UPDATE queue SET done=1 WHERE root=? AND path=?",arrayOf(root.key,path))
                execSQL("UPDATE scans SET dirs=?,skipped=? WHERE root=?",arrayOf<Any>(dirs,skipped,root.key))
            }
            if(nanos()-lastUpdate>300_000_000) {
                lastUpdate=nanos()
                files=count()
                state.value=ScanStatus("Scanning",true,dirs,files,skipped,nanos()-start)
            }
        }
        currentCoroutineContext().ensureActive()
        check(root.key in active())
        files=count()
        val merged=index.ready()
        val hidden=if(merged) """ AND NOT EXISTS (SELECT 1 FROM media m WHERE m.relative_path=f.relative_path AND m.filename=f.filename)""" else ""
        var extra=0L
        db.transaction {
            execSQL("DELETE FROM extras WHERE root=?",arrayOf(root.key))
            execSQL("INSERT INTO extras SELECT f.* FROM found f WHERE f.root=?",arrayOf(root.key))
            extra=rawQuery("SELECT COUNT(*) FROM extras f WHERE f.root=?"+hidden,arrayOf(root.key)).use { it.moveToFirst();it.getLong(0) }
            execSQL("UPDATE scans SET finished=1,files=? WHERE root=?",arrayOf<Any>(files,root.key))
            execSQL("DELETE FROM queue WHERE root=?",arrayOf(root.key))
            execSQL("DELETE FROM found WHERE root=?",arrayOf(root.key))
        }
        val result=if(skipped>0) "Partial scan" else "Scan complete"
        state.value=ScanStatus(if(merged) "$result · $extra outside Gallery" else "$result · $extra indexed",
            false,dirs,files,skipped,nanos()-start)
    }

    fun forgetRemoved(items:List<Media>) = db.transaction {
        for (table in listOf("extras","found")) {
            compileStatement("DELETE FROM $table WHERE path=? AND bytes=? AND modified=?").use { stmt ->
                for(item in items) {
                    stmt.bindString(1,item.relative)
                    stmt.bindLong(2,item.bytes)
                    stmt.bindLong(3,item.modified)
                    stmt.executeUpdateDelete()
                }
            }
        }
    }

    suspend fun forget(root:ScanRoot)=lock.withLock {
        if(root.key!=DEEP_ROOT) resolver.releasePersistableUriPermission(root.key.toUri(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or (if(root.writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
        db.transaction {
            for(table in listOf("extras","found","queue","scans")) execSQL("DELETE FROM $table WHERE root=?",arrayOf(root.key))
        }
        state.value=ScanStatus("Source removed from index")
    }

    fun valid(item:Media):Boolean {
        if(!safeRelative(item.relative) || (BuildConfig.DEEP_SCAN && directIssue(item)!=null)) return false
        val uri=item.sourceUri?.toUri() ?: return false
        if(uri.scheme=="file") return verifyLocal(item,uri)
        if(descriptorStamp(resolver,item)==null) return false
        return try {
            resolver.query(uri,arrayOf(Doc.COLUMN_SIZE,Doc.COLUMN_LAST_MODIFIED,Doc.COLUMN_FLAGS),null,null,null)?.use {
                it.moveToFirst() && it.getLong(0)==item.bytes && it.getLong(1)==item.modified &&
                    (!BuildConfig.DEEP_SCAN || it.getInt(2) and Doc.FLAG_SUPPORTS_DELETE != 0)
            }==true
        } catch(_:Exception) { false }
    }
}

class FolderConflict(val path:String):Exception()
