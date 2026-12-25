package local.swipe.cleaner

import android.app.Service
import android.content.*
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val PDF_MIME="application/pdf"

internal fun pageSize(width:Int,height:Int,edge:Int):Pair<Int,Int> {
    require(width>0 && height>0 && edge in 1..2048)
    val longest=maxOf(width,height)
    fun scaled(side:Int)=maxOf(1,(side.toLong()*edge/longest).toInt())
    return scaled(width) to scaled(height)
}

// Only the requested descriptor and a bounded pixel buffer cross into the
// isolated process. No storage permissions or disk thumbnail cache there.
class PdfPreviewService:Service() {
    private val worker=HandlerThread("PDF first page")
    override fun onCreate() {
        super.onCreate()
        worker.start()
    }
    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
    }
    @Suppress("DEPRECATION")
    override fun onBind(intent:Intent):IBinder = Messenger(Handler(worker.looper) { request ->
        val reply=Message.obtain()
        try {
            val input=requireNotNull(request.data.getParcelable<ParcelFileDescriptor>("pdf"))
            input.use {
                requireNotNull(request.data.getParcelable<SharedMemory>("pixels")).use { pixels ->
                    PdfRenderer(input).use { pdf ->
                        pdf.openPage(0).use { page ->
                            val (w,h)=pageSize(page.width,page.height,request.arg1)
                            val image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                            try {
                                image.eraseColor(Color.WHITE)
                                page.render(image,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val buffer=pixels.mapReadWrite()
                                try { image.copyPixelsToBuffer(buffer) } finally { SharedMemory.unmap(buffer) }
                                reply.arg1=w
                                reply.arg2=h
                            } finally { image.recycle() }
                        }
                    }
                }
            }
        } catch(_:Exception) { /* Encrypted, malformed or unavailable. */ }
        try { request.replyTo.send(reply) } catch(_:RemoteException) { }
        true
    }).binder
}

// Reuse the isolated worker across a deck. Only one page is in flight.
// A stalled worker is discarded, so a bad document can't stall the next card.
private class PdfConnection(val app:Context):ServiceConnection {
    private val connected=CompletableDeferred<IBinder>()
    @Volatile private var pending:CompletableDeferred<Pair<Int,Int>>?=null
    private var bound=false
    override fun onServiceConnected(name:ComponentName,binder:IBinder) { connected.complete(binder) }
    override fun onServiceDisconnected(name:ComponentName) = lost()
    override fun onNullBinding(name:ComponentName) = lost()
    override fun onBindingDied(name:ComponentName) = lost()

    private fun lost() {
        val error=java.io.IOException("PDF worker disconnected")
        connected.completeExceptionally(error)
        pending?.completeExceptionally(error)
    }

    fun close() {
        if(bound) runCatching { app.unbindService(this) }
        bound=false
    }

    suspend fun render(item:Media,edge:Int):Bitmap? {
        if(!bound) {
            val intent=Intent(app,PdfPreviewService::class.java)
            bound=app.bindIsolatedService(intent,Context.BIND_AUTO_CREATE,
                "preview"+SystemClock.elapsedRealtimeNanos(),app.mainExecutor,this)
            check(bound)
        }
        val result=CompletableDeferred<Pair<Int,Int>>()
        pending=result
        try {
            val service=Messenger(connected.await())
            SharedMemory.create("page",edge*edge*4).use { pixels ->
                val request=Message.obtain()
                request.arg1=edge
                request.replyTo=Messenger(Handler(Looper.getMainLooper()) {
                    result.complete(it.arg1 to it.arg2)
                    true
                })
                requireNotNull(app.contentResolver.openFileDescriptor(item.uri,"r")).use { input ->
                    request.data=Bundle().apply {
                        putParcelable("pdf",input)
                        putParcelable("pixels",pixels)
                    }
                    service.send(request)
                }
                val (w,h)=result.await()
                if(w !in 1..edge || h !in 1..edge) return null
                val buffer=pixels.mapReadOnly()
                try {
                    return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(buffer) }
                } finally { SharedMemory.unmap(buffer) }
            }
        } finally { pending=null }
    }
}

private val pdfSlot=Semaphore(1)
private val cleanupScope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
private var worker:PdfConnection?=null
private var idle:Job?=null

internal suspend fun firstPage(context:Context,item:Media,edge:Int):Bitmap? {
    require(edge in 1..2048)
    if(!item.pdf || inspectReadable(context,item)==null) return null
    return pdfSlot.withPermit {
        idle?.cancel()
        val app=context.applicationContext
        for(attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            val connection=worker ?: PdfConnection(app).also { worker=it }
            var finished=false
            try {
                val output=withTimeoutOrNull(4000L) {
                    val bitmap=connection.render(item,if(attempt==0) edge else minOf(900,edge))
                    finished=true
                    bitmap
                }
                if(finished) return@withPermit output
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { /* Retry once with a fresh isolated process. */ }
            finally {
                if(!finished) {
                    connection.close()
                    worker=null
                } else idle=cleanupScope.launch {
                    delay(8000L)
                    pdfSlot.withPermit {
                        if(worker===connection) { connection.close(); worker=null }
                    }
                }
            }
        }
        null
    }
}
