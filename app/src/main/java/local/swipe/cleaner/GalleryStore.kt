package local.swipe.cleaner

import android.content.Context
import android.database.ContentObserver
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class Decisions(context: Context) : SQLiteOpenHelper(context,"gallery.db",null,3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE decisions(identity TEXT PRIMARY KEY, choice TEXT NOT NULL CHECK(choice IN ('BIN','KEEP')))")
        addSnoozes(db)
        addGuards(db)
    }
    private fun addSnoozes(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE snoozes(identity TEXT PRIMARY KEY, until_ms INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX expiry ON snoozes(until_ms)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if(oldVersion<2) addSnoozes(db)
        if(oldVersion<3) addGuards(db)
    }

    private fun addGuards(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE guards(identity TEXT PRIMARY KEY,path_hash TEXT NOT NULL)")
    }

    fun guards(protectedIds:Set<String>, index:GalleryIndex):Set<String> {
        val stored=mutableMapOf<String,String>()
        val database=writableDatabase
        database.rawQuery("SELECT identity,path_hash FROM guards",null).use { c ->
            while(c.moveToNext()) stored[c.getString(0)]=c.getString(1)
        }
        val missing=protectedIds-stored.keys
        val recovered=index.knownGuards(missing)
        if(recovered.isNotEmpty()) database.transaction {
            for((id,key) in recovered) execSQL("INSERT OR IGNORE INTO guards VALUES (?,?)",arrayOf(id,key))
        }
        return (stored+recovered).filterKeys { it in protectedIds }.values.toSet()
    }

    fun readSnoozes(permanent:Map<String,Choice>, now:Long):Map<String,Long> {
        val database=writableDatabase
        database.execSQL("DELETE FROM snoozes WHERE until_ms<=?",arrayOf(now))
        database.execSQL("DELETE FROM guards WHERE identity NOT IN (SELECT identity FROM decisions WHERE choice='KEEP' UNION SELECT identity FROM snoozes)")
        val saved=mutableMapOf<String,Long>()
        database.rawQuery("SELECT identity,until_ms FROM snoozes",null).use { c ->
            while(c.moveToNext()) saved[c.getString(0)]=c.getLong(1)
        }
        return activeSnoozes(saved,permanent,now)
    }

    fun read() = buildMap {
        readableDatabase.rawQuery("SELECT identity,choice FROM decisions",null).use { c ->
            while(c.moveToNext()) put(c.getString(0),Choice.valueOf(c.getString(1)))
        }
    }

    fun forgetVerified(ids: Set<String>) = with(writableDatabase) {
        beginTransaction()
        try {
            compileStatement("DELETE FROM decisions WHERE identity=? AND choice='BIN'").use { stmt ->
                for(id in ids) {
                    stmt.bindString(1,id)
                    stmt.executeUpdateDelete()
                }
            }
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    fun write(before: Deck, after: Deck) {
        val old = before.durable
        val new = after.durable
        if (old == new && before.snoozes==after.snoozes) return
        with(writableDatabase) {
            beginTransaction()
            try {
                if(before.snoozes!==after.snoozes) {
                    if(after.snoozes.isEmpty()) execSQL("DELETE FROM snoozes")
                    else for(key in before.snoozes.keys-after.snoozes.keys)
                        execSQL("DELETE FROM snoozes WHERE identity=?",arrayOf(key))
                }
                for (key in old.keys - new.keys)
                    execSQL("DELETE FROM decisions WHERE identity=?",arrayOf(key))
                for ((key,value) in new) if(old[key] != value)
                    execSQL("INSERT OR REPLACE INTO decisions VALUES (?,?)",arrayOf(key,value.name))
                setTransactionSuccessful()
            } finally { endTransaction() }
        }
    }

    // Save the decision and its cross-source protection together.
    fun record(card: Media, next: Deck) = writableDatabase.transaction {
        val choice = next.decisions.getValue(card.id)
        if(choice!=Choice.BIN) execSQL("INSERT OR REPLACE INTO guards VALUES (?,?)",
            arrayOf(card.id,pathGuard(card.relative)))
        if(choice==Choice.LATER) {
            writableDatabase.execSQL("INSERT OR REPLACE INTO snoozes VALUES (?,?)",
                arrayOf<Any>(card.id,next.snoozes.getValue(card.id)))
            return@transaction
        }
        writableDatabase.execSQL("INSERT OR REPLACE INTO decisions VALUES (?,?)",
            arrayOf(card.id,choice.name))
    }
}

data class Session(
    val deck: Deck? = null, val access: String? = null, val busy: Boolean = false,
    val more: Boolean = false, val error: String? = null, val revision: Long = 0, val inactive:Boolean=false
)

private class Changed : Exception()

object GalleryStore {
    private val mutable = MutableStateFlow(Session(inactive=true))
    val session = mutable.asStateFlow()
    private lateinit var app: android.app.Application
    private lateinit var db: Decisions
    private lateinit var library: Library
    private lateinit var index: GalleryIndex
    val initialized get()=::index.isInitialized
    private var indexing: Job?=null
    private var paused=false
    val indexStatus get()=index.status.asStateFlow()
    val sourceStatus get()=index.trees.state.asStateFlow()
    private var extraJob:Job?=null
    private var chosen:Triple<android.net.Uri,Int,String?>?=null
    val roots=MutableStateFlow<List<ScanRoot>>(emptyList())
    private fun access()=accessFor(app.browseMode(),app.accessLabel(),index.trees.roots().any { it.usable },deepGranted())
    private fun version()=if(app.galleryEnabled()) library.version() else "trees"

    fun switchTo(context:Context,mode:Mode) {
        val prior=context.browseMode()
        if(prior!=mode) {
            if(initialized) index.trees.state.value=ScanStatus()
            selection=emptySet()
            undo=emptyList()
        }
        context.switchMode(mode)
        resume(context)
    }

    fun selected(uri:android.net.Uri, offered:Int, expected:String?) {
        chosen=Triple(uri,offered,expected)
        if(foreground!=null) acceptTree()
    }
    private fun acceptTree() {
        val (uri,offered,expected)=chosen ?: return
        chosen=null
        if(expected!=null && uri.toString()!=expected) {
            index.trees.state.value=ScanStatus("Choose the original folder to reconnect it. To use a different one, tap Add folder.",failed=true)
            return
        }
        try {
            val tree=index.trees.add(uri,offered)
            roots.value=index.trees.roots()
            if(mutable.value.access==null && app.browseMode()==Mode.FOLDERS)
                mutable.value=Session(access="Folders",busy=true)
            scan(tree)
        } catch(e:FolderConflict) {
            index.trees.state.value=ScanStatus("This overlaps with ${e.path}. Use Filters to review a subfolder, or forget the existing folder first.",failed=true)
        } catch(_:SecurityException) {
            roots.value=index.trees.roots()
            index.trees.state.value=ScanStatus(if(BuildConfig.DEEP_SCAN)
                "Allow read and write access or choose another folder."
                else "Folder access denied. Choose another folder.",failed=true)
        } catch(_:Exception) {
            index.trees.state.value=ScanStatus("Choose a folder in internal storage. Cloud, SD card and protected folders are unsupported.",failed=true)
        }
    }
    fun stopScan() {
        extraJob?.cancel()
        index.trees.state.value=index.trees.state.value.copy(message="Paused · tap Scan to resume",running=false)
    }
    fun scan(root:ScanRoot,remove:Boolean=false) {
        if(extraJob?.isActive==true) return
        index.trees.state.value=ScanStatus(if(remove) "Removing local listing" else "Scanning",true)
        extraJob=foreground?.launch {
            try {
                withContext(Dispatchers.IO) {
                    if(remove) index.trees.forget(root) else index.trees.run(root)
                }
                roots.value=index.trees.roots()
                Thumbnails.clear()
                if(access()==null) mutable.value=Session() else reload()
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) {
                index.trees.state.value=ScanStatus("Couldn’t update this source. Check access and try again.",failed=true)
                if(mutable.value.deck==null) reload()
            }
        }
    }

    fun pauseIndex() {
        paused=true
        indexing?.cancel()
        index.status.value=index.status.value.copy(label="Paused · checkpoint saved",running=false)
    }

    fun syncIndex(rebuild: Boolean=false, test: Boolean=false) {
        paused=false
        indexing?.cancel()
        indexing=foreground?.launch {
            try {
                withContext(Dispatchers.IO) { index.sync(rebuild,test) }
                if(index.status.value.label.contains("complete")) reload()
            } catch(e: CancellationException) { throw e }
            catch(_: CheckpointReached) { pauseIndex() }
            catch(_: Exception) {
                index.status.value=IndexStatus("Index unavailable · using live gallery. Retry sync.")
            }
        }
    }
    private val mutex = Mutex()
    private var foreground: CoroutineScope? = null
    private var pending: Job? = null
    private var observerRegistered = false
    private var expiryJob:Job?=null
    private var selection = emptySet<String>()
    private var undo = emptyList<String>()
    private var after: PageAnchor? = null
    private var revision = 0L
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            pending?.cancel()
            // The batch already schedules one refresh after all file operations.
            if(directProgress.value!=null) return
            pending = foreground?.launch {
                delay(450)
                reload()
                if(!paused) syncIndex()
            }
        }
    }

    fun resume(context: Context) {
        pause()
        Performance.resumed()
        if (!::app.isInitialized) {
            app = context.applicationContext as android.app.Application
            db = Decisions(app)
            library = Library(app)
            index = GalleryIndex(app,library)
        }
        foreground = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        roots.value=index.trees.roots()
        if(app.browseMode() in listOf(Mode.INTRO,Mode.DEMO)) return
        foreground?.launch(Dispatchers.IO) {
            try { index.trees.restoreReport() }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { /* Report is optional. Live queries are independent. */ }
        }
        acceptTree()
        val access = access()
        mutable.value = Session(access=access,busy=access!=null)
        if (access == null) {
            selection=emptySet()
            return
        }
        if(app.galleryEnabled()) try {
            app.contentResolver.registerContentObserver(libraryUri,true,observer)
            observerRegistered=true
        } catch (_: SecurityException) { /* Recheck on resume and before decisions. */ }
        finishDeletion()
        reload()
        if(!paused && app.galleryEnabled()) syncIndex()
    }

    fun pause(keepFrame:Boolean=false) {
        if(extraJob?.isActive==true) stopScan()
        Performance.swiping=false
        foreground?.cancel()
        foreground=null
        if (initialized && index.status.value.running) index.status.value=index.status.value.copy(running=false)
        if (observerRegistered) app.contentResolver.unregisterContentObserver(observer)
        observerRegistered=false
        after=null
        mutable.value=if(keepFrame) mutable.value.copy(busy=true) else Session(inactive=true)
        Thumbnails.clear()
    }

    fun clearStoppedFrame() {
        if(foreground==null) mutable.value=Session(inactive=true)
    }

    private fun serial(block: suspend () -> Unit) {
        foreground?.launch {
            mutex.withLock {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ensureActive()
                    val message = when(e) {
                        is SecurityException -> "Media access changed. Refresh your permissions."
                        is Changed -> "This item changed. Refresh the gallery to review it again."
                        else -> "Couldn’t read the gallery or save your choice. Try refreshing."
                    }
                    mutable.value=Session(access=access(),error=message)
                }
            }
        }
    }

    suspend fun folders(scanType:Int?=null) = withContext(Dispatchers.IO) {
        val start=nanos()
        val cached=try { index.folders(scanType) } catch(_: Exception) { null }
        if(scanType!=null) return@withContext cached.orEmpty()
        (cached ?: if(app.galleryEnabled()) library.folders() else emptyList()).also { Performance.sample(if(cached==null) "Folder totals" else "Indexed folders",nanos()-start) }
    }

    suspend fun benchmark(progress: (String)->Unit): TrialResult {
        val deck=mutable.value.deck ?: error("Gallery unavailable")
        val scope=foreground ?: error("Not active")
        val work=scope.async(Dispatchers.IO) {
            compareQueries(library,deck.decisions.keys) { message ->
                withContext(Dispatchers.Main) { progress(message) }
            }
        }
        return try { work.await() } finally { work.cancel() }
    }

    private val preferences get() = app.getSharedPreferences(when(app.browseMode()) {
        Mode.FOLDERS -> "folder_filters"
        Mode.GALLERY -> if(BuildConfig.DEEP_SCAN) "gallery_filters" else "deck_filters"
        else -> "deck_filters"
    },Context.MODE_PRIVATE)

    private fun readFilters(): Filters = with(preferences) {
        Filters(
            order=Order.entries.find { it.name==getString("order",null) } ?: Order.NEWEST,
            kind=MediaKind.entries.find { it.name==getString("kind",null) } ?: MediaKind.ALL,
            minimumMb=getLong("minMb",0L).coerceIn(0L,999999L),
            goalMb=getLong("goalMb",0L).coerceIn(0L,5000L),
            paths=getStringSet("folders",emptySet()).orEmpty().toSet()
        )
    }

    fun applyFilters(next: Filters) = serial {
        if(next==mutable.value.deck?.filters) return@serial
        mutable.value=mutable.value.copy(busy=true)
        load(next)
    }

    fun reload() = serial { load(null) }

    // Only wait on a completely reviewed deck. Never replace a visible card
    // mid-gesture. On resume or a new deck load the database checks time again.
    private fun watchEmptyDeck() {
        expiryJob?.cancel()
        val current=mutable.value
        val deck=current.deck ?: return
        val until=deck.nextReturn ?: return
        if(current.more || deck.remaining.isNotEmpty()) return
        expiryJob=foreground?.launch {
            delay((until-System.currentTimeMillis()).coerceAtLeast(1L))
            refreshExpired()
        }
    }

    fun refreshExpired() {
        val until=mutable.value.deck?.nextReturn ?: return
        if(until<=System.currentTimeMillis()) reload()
    }

    suspend fun gifSummary(filters: Filters):String? = withContext(Dispatchers.IO) {
        index.gifSummary(filters,mutable.value.deck?.decisions?.keys.orEmpty())
    }

    private suspend fun load(requested: Filters?) {
        val start=nanos()
        val access = access() ?: throw SecurityException()
        val prior = mutable.value
        val history = if(requested==null) undo else emptyList()
        val checked = selection
        val (deck,cursor) = withContext(Dispatchers.IO) {
            val filters=requested ?: readFilters()
            val version=version()
            val permanent=db.read()
            val snoozes=db.readSnoozes(permanent,System.currentTimeMillis())
            val choices=permanent+snoozes.mapValues { Choice.LATER }
            if(!guardsRestored) {
                db.guards(choices.filterValues { it!=Choice.BIN }.keys,index)
                guardsRestored=true
            }
            val queryStart=nanos()
            val cached=try { index.page(version,null,choices.keys,10,filters) }
                catch(e: CancellationException) { throw e } catch(_: Exception) { null }
            val page=cached ?: if(app.galleryEnabled()) library.page(version,null,choices.keys,10,filters)
                else Page(emptyList(),null)
            if(cached!=null) Performance.sample("Indexed first page",nanos()-queryStart)
            Performance.sample(filters.order.title+" · first page",nanos()-queryStart)
            val reviewed=index.resolve(version,choices.filterValues { it==Choice.BIN }.keys + history.filter { it in choices })
            val catalog=(page.cards+reviewed).distinctBy { it.id }.sortedWith(
                compareByDescending<Media> { it.added }.thenByDescending { it.row })
            val known=reviewed.mapTo(hashSetOf()) { it.id }
            if(requested!=null) {
                preferences.edit {
                    putString("order",filters.order.name)
                    putString("kind",filters.kind.name)
                    putLong("minMb",filters.minimumMb)
                    putLong("goalMb",filters.goalMb)
                    putStringSet("folders",filters.paths)
                }
            }
            Deck(catalog,choices,history.filter { it in known && it in choices },
                checked.intersect(known),filters,snoozes) to page.after
        }
        after=cursor
        undo=deck.history
        selection=deck.selected
        mutable.value=Session(deck,access,more=cursor!=null,revision=++revision)
        Performance.sample("Deck metadata ready",nanos()-start)
        if (prior.deck?.remaining?.firstOrNull()?.id != deck.remaining.firstOrNull()?.id) Thumbnails.clear()
        fill()
    }

    private fun fill() {
        watchEmptyDeck()
        if (after == null || (mutable.value.deck?.remaining?.size ?: 0) > 10) return
        serial {
            val current=mutable.value
            val deck=current.deck ?: return@serial
            val cursor=after ?: return@serial
            val (updated,tail)=withContext(Dispatchers.IO) {
                if(version()!=cursor.galleryVersion) throw Changed()
                // Folder providers can take several round trips per card. Keep the
                // refill short so the next swipe doesn't wait behind 50 lookups.
                val target=if(app.browseMode()==Mode.FOLDERS) 16 else 50
                val page=if(cursor.indexed) index.page(cursor.galleryVersion,cursor,deck.decisions.keys,target,deck.filters)
                    ?: return@withContext null
                    else library.page(cursor.galleryVersion,cursor,deck.decisions.keys,50,deck.filters)
                val moreCards=(deck.catalog+page.cards).distinctBy { it.id }
                deck.copy(catalog=moreCards) to page.after
            } ?: return@serial load(null)
            after=tail
            mutable.value=current.copy(deck=updated,more=after!=null)
            watchEmptyDeck()
        }
    }

    fun decide(card: Media, choice: Choice, slide: Job): Boolean {
        val current=mutable.value
        if (current.busy || current.deck?.remaining?.firstOrNull()!=card || foreground==null) return false
        commit(card,slide) { it.decide(card.id, choice) }
        return true
    }

    fun update(change: (Deck)->Deck) = commit(null, null, change)

    internal suspend fun savedItems(ids:List<String>)=withContext(Dispatchers.IO) {
        index.resolve(version(),ids,includeAliases=true)
    }

    private var guardsRestored=false
    private var reviewedStamps=emptyMap<String,FileStamp>()

    private fun blocked(items:List<Media>,saved:Map<String,Choice> = db.read()):Map<String,String> {
        val protectedIds=saved.filterValues { it==Choice.KEEP }.keys +
            db.readSnoozes(saved,System.currentTimeMillis()).keys
        return selectionIssues(items,saved,db.guards(protectedIds,index))
    }

    private fun stamp(item:Media)=if(item.galleryItem) descriptorStamp(app.contentResolver,item)
        else inspectReadable(app,item)

    fun checkPreview(deck: Deck, show: (Map<String,String>) -> Unit) = serial {
        val state = mutable.value
        if (state.deck?.checked != deck.checked || deck.checked.isEmpty()) throw Changed()
        mutable.value = state.copy(busy=true)
        val problems = withContext(Dispatchers.IO) {
            val errors=reviewProblems(deck.checked,index.candidatesForInspection(version(),deck.checked.map { it.id }).toSet()).toMutableMap()
            errors.putAll(blocked(deck.checked))
            val stamps=mutableMapOf<String,FileStamp>()
            for(item in deck.checked) {
                ensureActive()
                if(item.id in errors) continue
                val current=runCatching { stamp(item) }.getOrNull()
                val issue=current.reviewIssue()
                if(issue!=null) errors[item.id]=issue
                else stamps[item.id]=requireNotNull(current)
            }
            reviewedStamps=stamps
            errors
        }
        mutable.value = state
        show(problems)
    }

    // Only the random request token goes in Activity state. Never re-launch a
    // prompt after interruption or infer consent from a missing gallery row.
    internal val results = MutableStateFlow<List<FileResult>>(emptyList())

    internal fun prepareDirect(items: List<Media>, show: (DirectPlan?,Map<String,String>) -> Unit) = serial {
        val state = mutable.value
        if (!BuildConfig.DEEP_SCAN || state.busy || deletion != null ||
            state.deck?.checked != items || directBlock(items) != null) {
            show(null,emptyMap())
            return@serial
        }
        mutable.value = state.copy(busy=true)
        try {
            val (plan,problems) = withContext(Dispatchers.IO) {
                // Bind both prompts to exactly what was reviewed. runDirect still
                // reopens each file and compares its live identity immediately before removal.
                inspectBatch(items) { item -> reviewedStamps[item.id] }
            }
            show(plan,problems)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            show(null,emptyMap())
        } finally {
            if (mutable.value.deck === state.deck) mutable.value=state
        }
    }

    private suspend fun checkParents(items:List<Media>):Map<String,Outcome> = buildMap {
        for(group in items.groupBy { it.sourceUri?.substringBefore("/document/") to it.path }.values) {
            currentCoroutineContext().ensureActive()
            val children=try { folderChildren(app,group.first()) }
                catch(e:CancellationException) { throw e }
                catch(_:Exception) { null }
            for(item in group) put(item.id,folderOutcome(item.relative,children))
        }
    }

    internal suspend fun checkUnavailable(ids:Set<String>)=withContext(Dispatchers.IO) {
        val rows=index.unavailableFolderRows(ids)
        val outcomes=checkParents(rows)
        rows.map { FileResult(it,outcomes.getValue(it.id)) }
    }

    internal val directProgress=MutableStateFlow<String?>(null)

    internal fun submitDirect(plan: DirectPlan, approval:DeleteConfirmation) = serial {
        if(!approval.consume(plan.items)) return@serial
        val state=mutable.value
        if (!BuildConfig.DEEP_SCAN || state.busy || deletion != null ||
            state.deck?.checked != plan.items || directBlock(plan.items) != null) throw Changed()
        mutable.value=state.copy(busy=true)
        results.value=emptyList()
        notice.value=null
        pending?.cancel()
        directProgress.value="Checking selected files…"
        val records=mutableListOf<FileResult>()
        var cleanupFailed=false
        try {
            withContext(Dispatchers.IO) {
                val saved=db.read()
                if (plan.items.any { saved[it.id] != Choice.BIN || plan.stamps[it.id]!=reviewedStamps[it.id] } ||
                    blocked(plan.items,saved).isNotEmpty()) throw Changed()
                val live=index.candidatesForInspection(version(),plan.items.map { it.id }).toSet()
                directProgress.value=deletionProgress(0,plan.items.size)
                runDirect(plan, { if(it in live) inspectDirect(app,it) else null },
                    { removeDirect(app,it) }) { result ->
                    records.add(result)
                    directProgress.value=deletionProgress(records.size,plan.items.size)
                }
                val checks=checkParents(records.filter { it.outcome==Outcome.UNVERIFIED }.map { it.item })
                for(i in records.indices) {
                    val original=records[i]
                    val result=checks[original.item.id]?.let { original.copy(outcome=it) } ?: original
                    records[i]=result
                }
                val removed=verifiedRemovals(records)
                if(removed.isNotEmpty()) try {
                    index.trees.forgetRemoved(removed)
                    db.forgetVerified(removed.mapTo(hashSetOf()) { it.id })
                } catch (_: Exception) { cleanupFailed=true }
            }
            notice.value=if(cleanupFailed) "Some index entries need a rescan." else null
        } catch(e:CancellationException) {
            notice.value="Deletion interrupted. Check the affected folders before retrying."
            throw e
        } catch(e:Exception) {
            notice.value=if(records.isEmpty()) "Couldn’t verify the selection. Review the Bin again."
                else "Couldn’t finish checking the results. Check the affected folders before retrying."
        } finally {
            directProgress.value=null
            results.value=records.toList()
            selection=emptySet()
            undo=emptyList()
            Thumbnails.clear()
        }
        load(null)
        if(app.galleryEnabled() && !paused) syncIndex()
    }

    private data class Pending(val token: String, val items: List<Media>, val approved: Boolean = false)
    private var deletion: Pending? = null
    val notice = MutableStateFlow<String?>(null)

    internal fun requestDeletion(items: List<Media>, approval:DeleteConfirmation, launch: (String, android.content.IntentSender) -> Boolean) = serial {
        if(!approval.consume(items)) return@serial
        val state = mutable.value
        val deck = state.deck ?: return@serial
        if (!BuildConfig.DEEP_SCAN || deletion != null || state.busy || deletionBlock(items) != null) return@serial
        mutable.value = state.copy(busy=true)
        val pending = Pending(java.util.UUID.randomUUID().toString(), items.toList())
        try {
            val sender = withContext(Dispatchers.IO) {
                val stamp = version()
                val live = library.candidatesForInspection(stamp, items.map { it.id })
                val saved=db.read()
                if (!canSubmit(items, deck, saved, live) || version() != stamp) throw Changed()
                if(blocked(items,saved).isNotEmpty() || items.any { item ->
                        val expected=reviewedStamps[item.id]
                        expected==null || expected.links!=1L || stamp(item)!=expected
                    }) throw Changed()
                deleteSender(app.contentResolver, items)
            }
            deletion = pending
            if (!launch(pending.token, sender)) deletion = null
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            deletion = null
            notice.value = "Couldn’t start deletion. Refresh the Bin and try again."
        } finally {
            if (mutable.value.deck === deck) mutable.value = state
        }
    }

    fun deletionResult(token: String?, approved: Boolean) {
        val batch = deletion
        if (batch == null || batch.token != token) {
            notice.value = "Request interrupted. Check the gallery. Saved decisions were retained."
            return
        }
        if (!approved) {
            deletion = null
            notice.value = "Deletion canceled. Your selection is still in the Bin."
            return
        }
        deletion = batch.copy(approved=true)
        // Results normally arrive before onResume, which starts the next scope.
        if (foreground != null) {
            finishDeletion()
            reload()
        }
    }

    private fun finishDeletion() = serial {
        val batch = deletion?.takeIf { it.approved } ?: return@serial
        try {
            val count = withContext(Dispatchers.IO) {
                val stamp = batch.items.first().version
                check(library.fullAccess() && library.version() == stamp)
                val present = library.presentRows(batch.items)
                check(library.fullAccess() && library.version() == stamp)
                val gone = verifiedGone(batch.items, batch.approved, present)
                results.value=batch.items.map {
                    FileResult(it,if(it.id in gone) Outcome.REMOVED else Outcome.FAILED)
                }
                db.forgetVerified(gone)
                gone.size
            }
            notice.value = "Android’s gallery no longer lists $count of ${batch.items.size} selected files."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            notice.value = "Couldn’t verify which files were deleted. Check your gallery before trying again."
        }
        undo = emptyList()
        selection = emptySet()
        deletion = null
    }

    private fun commit(card: Media?, slide: Job?, change: (Deck)->Deck) {
        if(mutable.value.busy) return
        val token=mutable.value.revision
        serial {
            val state=mutable.value
            val old=state.deck ?: return@serial
            if (state.revision!=token && card==null) throw Changed()
            mutable.value=state.copy(busy=true)
            val changeStart=nanos()
            val next=withContext(Dispatchers.IO) {
                if (card!=null) {
                    old.commitCard(card, { media ->
                        index.resolve(version(),listOf(media.id)).singleOrNull()
                    }, change) { _, changed -> db.record(card,changed) } ?: throw Changed()
                } else {
                    val changed=change(old)
                    if (changed.decisions !== old.decisions) db.write(old,changed)
                    changed
                }
            }
            if(card!=null) Performance.sample("Validate and save",nanos()-changeStart)
            // Validation and SQLite run during the slide. Publish only once both finish.
            slide?.join()
            undo=next.history
            selection=next.selected
            // A restored item may sort beyond the current page. Rebuild the cursor
            // before the deck is shown so later pages cannot jump behind that item.
            val reset=next.kept<old.kept || next.later<old.later || next.bin.size<old.bin.size
            val expired=next.nextReturn?.let { it<=System.currentTimeMillis() }==true
            if ((reset && next.history.isEmpty()) || expired) {
                load(null)
            } else {
                mutable.value=state.copy(deck=next,busy=false)
                fill()
            }
        }
    }
}
