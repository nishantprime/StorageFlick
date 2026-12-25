package local.swipe.cleaner

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaPlayer
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as DrawSize
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.max

private val decodeSlots = Semaphore(3)
private val videoSlots = Semaphore(2)

// Use the same read-only descriptor path as playback. Document providers can
// expose a playable video without implementing their thumbnail API.
internal fun firstVideoFrame(resolver: ContentResolver, item: Media, edge: Int): Bitmap? {
    val uri=item.uri
    if(uri.scheme=="file" && !verifyLocal(item,uri)) return null
    return try {
        resolver.openAssetFileDescriptor(uri,"r")?.use { asset ->
            val decoder=MediaMetadataRetriever()
            try {
                if(asset.declaredLength>=0) {
                    decoder.setDataSource(asset.fileDescriptor,asset.startOffset,asset.declaredLength)
                } else {
                    decoder.setDataSource(asset.fileDescriptor)
                }
                fun frame(timeUs:Long):Bitmap? = try {
                    decoder.getScaledFrameAtTime(timeUs,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,edge,edge)
                } catch (_: RuntimeException) { null }
                frame(0L) ?: frame(-1L)
            } finally {
                decoder.release()
            }
        }
    } catch (_: Exception) { null }
}

private suspend fun videoStill(resolver: ContentResolver,item: Media,edge: Int):Bitmap? =
    videoSlots.withPermit {
        currentCoroutineContext().ensureActive()
        val frame=firstVideoFrame(resolver,item,edge)
        if(frame!=null) return@withPermit frame
        currentCoroutineContext().ensureActive()
        val uri=item.uri
        if(uri.scheme=="file") {
            if(!verifyLocal(item,uri)) return@withPermit null
            android.media.ThumbnailUtils.createVideoThumbnail(java.io.File(requireNotNull(uri.path)),Size(edge,edge),null)
        } else resolver.loadThumbnail(uri,Size(edge,edge),null)
    }

object Thumbnails {
    private val cache = object: LruCache<String,Bitmap>(24*1024*1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    fun clear() = cache.evictAll()
    fun bytes() = cache.size()
    fun peek(item: Media, small: Boolean) = cache.get(item.id+":"+small)
    suspend fun load(context: android.content.Context, item: Media, small: Boolean): Bitmap? {
        val resolver=context.contentResolver
        val key=item.id+":"+small
        cache.get(key)?.let { return it }
        return decodeSlots.withPermit {
            cache.get(key)?.let { return@withPermit it }
            val start=nanos()
            val result=withContext(Dispatchers.IO) {
                try {
                    val edge=if(small) 320 else 1280
                    if(item.textFile) return@withContext textPage(context,item,edge)
                    if(item.pdf) return@withContext firstPage(context,item,edge)
                    if(item.video) return@withContext videoStill(resolver,item,edge)
                    if(item.uri.scheme=="file" && !verifyLocal(item,item.uri)) return@withContext null
                    if(small && item.sourceUri==null) resolver.loadThumbnail(item.uri,Size(edge,edge),null)
                    else ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,item.uri)) { decoder,info,_ ->
                        val size=info.size
                        val longest=max(size.width,size.height)
                        if(longest>edge) decoder.setTargetSize(max(1,size.width*edge/longest),max(1,size.height*edge/longest))
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            currentCoroutineContext().ensureActive()
            if(result!=null) {
                Performance.sample(if(small) "Grid thumbnail" else if(item.video) "Video still" else if(item.document) "Document preview" else "Photo preview",nanos()-start)
                cache.put(key,result)
            }
            result
        }
    }
}

// Decode a bounded detail image only for a sustained photo pinch. It never
// enters the thumbnail cache or replaces the frame used for swipe readiness.
internal fun detailSize(width:Int,height:Int):Pair<Int,Int> {
    val factor=minOf(1.0,3072.0/max(width,height),kotlin.math.sqrt(6_000_000.0/(width.toDouble()*height)))
    return max(1,(width*factor).toInt()) to max(1,(height*factor).toInt())
}

@Composable
private fun zoomDetail(item:Media, original:Bitmap, resolver:ContentResolver):Bitmap? {
    val context=LocalContext.current
    var detail by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id) {
        delay(80)
        detail=decodeSlots.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    if(item.uri.scheme=="file" && !verifyLocal(item,item.uri)) return@withContext null
                    if(item.textFile) return@withContext textPage(context,item,2048)
                    if(item.pdf) return@withContext firstPage(context,item,2048)
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,item.uri)) { decoder,info,_ ->
                        val (w,h)=detailSize(info.size.width,info.size.height)
                        if(max(w,h)<=max(original.width,original.height)) throw java.io.IOException("Preview already full size")
                        decoder.setTargetSize(w,h)
                    }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { null }
            }
        }
    }
    return detail
}

@Composable
internal fun Preview(item: Media, modifier: Modifier, small: Boolean=false, active: Boolean=false,
    zoom:PinchZoom?=null,
    report: ((PreviewStatus) -> Unit)? = null) {
    val context=LocalContext.current
    val resolver=context.contentResolver
    if(item.template) {
        FileArtwork(item,modifier,small)
        SideEffect { report?.invoke(PreviewStatus.READY) }
        return
    }
    key(item.id,small) {
        var bitmap by remember { mutableStateOf(Thumbnails.peek(item,small)) }
        var gif by remember { mutableStateOf<AnimatedImageDrawable?>(null) }
        var complete by remember { mutableStateOf(false) }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(item.id,retry) {
            if(bitmap==null) bitmap=if(item.pdf) {
                if(!active && !small) delay(140)
                withTimeoutOrNull(10000L) { Thumbnails.load(context,item,small) }
            } else Thumbnails.load(context,item,small)
            complete=true
        }
        if(active && item.gif) {
            LaunchedEffect(item.id) {
                gif=withContext(Dispatchers.IO) {
                    try {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(resolver,item.uri)) { decoder, info,_ ->
                            val side=max(info.size.width,info.size.height)
                            if(side>900) decoder.setTargetSampleSize((side+899)/900)
                        } as? AnimatedImageDrawable
                    } catch (_: Exception) { null }
                }
            }
            DisposableEffect(gif) {
                val drawable=gif
                drawable?.start()
                onDispose { drawable?.stop() }
            }
        }
        if (report!=null) {
            val status=when {
                bitmap!=null || gif!=null -> PreviewStatus.READY
                complete -> PreviewStatus.UNAVAILABLE
                else -> PreviewStatus.LOADING
            }
            SideEffect { report(status) }
        }
        Box(modifier.background(Color(0xFF080D0F)),contentAlignment=Alignment.Center) {
            ErrorToast(if(active && !small && complete && bitmap==null && gif==null && !item.gif) "Preview unavailable" else null)
            val original=bitmap
            if(zoom!=null && original!=null) SideEffect { zoom.aspect=original.width.toFloat()/original.height }
            val frame=if(original!=null && !item.video && !item.gif && zoom?.enlarged==true)
                zoomDetail(item,original,resolver) ?: original else original
            if(gif!=null && active) AndroidView(
                factory={ImageView(it).apply {scaleType=ImageView.ScaleType.FIT_CENTER}},
                update={it.setImageDrawable(gif); gif?.start()},modifier=Modifier.fillMaxSize().zoomLayer(zoom)
            ) else if(frame!=null) Image(frame.asImageBitmap(),item.name,Modifier.fillMaxSize().zoomLayer(zoom),
                contentScale=if(small) ContentScale.Crop else ContentScale.Fit)
            else if(complete && item.pdf && !small) TextButton(onClick={complete=false;retry++}) { Text("Retry PDF preview") }
            else if(complete && item.document) Text(if(small) item.formatLabel else "Preview unavailable",color=Color.White)
            else if(complete && item.video && !small) {
                Text("No thumbnail",Modifier.padding(top=132.dp),color=Color.LightGray)
            }
            else if(complete) Text(if(small) item.name else "Preview unavailable",color=Color.White,
                modifier=Modifier.padding(6.dp),maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            else CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp)
        }
    }
}

fun durationText(ms: Long): String {
    val s=ms/1000
    return if(s>=3600) "%d:%02d:%02d".format(s/3600,s/60%60,s%60)
        else "%d:%02d".format(s/60,s%60)
}

val playbackRates=listOf(1f,1.25f,1.5f,2f,3f)
fun nextRate(rate:Float)=playbackRates[(playbackRates.indexOf(rate)+1)%playbackRates.size]
fun rateLabel(rate:Float)=rate.toString().removeSuffix(".0")+"×"

@Composable
fun PlaybackSymbol(playing:Boolean) {
    Canvas(Modifier.size(84.dp).background(Color.Black.copy(alpha=.65f),CircleShape)) {
        val u=size.minDimension/84f
        if(playing) {
            for(x in listOf(28f,47f)) drawRect(Color.White,Offset(x*u,24*u),DrawSize(10*u,36*u))
        } else {
            drawPath(Path().apply {
                moveTo(32*u,23*u)
                lineTo(62*u,42*u)
                lineTo(32*u,61*u)
                close()
            },Color.White)
        }
    }
}

// A TextureView keeps playback inside the moving, clipped card. It is created
// only after a tap, and disposed on swipe, navigation or activity pause.
@Composable
internal fun Playback(item: Media, modifier: Modifier, zoom:PinchZoom?=null, close: ()->Unit) {
    val context=LocalContext.current
    val player=remember(item.id) { MediaPlayer() }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var wantsPlayback by remember { mutableStateOf(true) }
    var rate by remember { mutableFloatStateOf(1f) }
    var rateError by remember { mutableStateOf(false) }
    var showSymbol by remember { mutableStateOf(true) }
    var position by remember { mutableFloatStateOf(0f) }
    var total by remember { mutableLongStateOf(item.duration.coerceAtLeast(1L)) }
    var seeking by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(item.width.coerceAtLeast(1).toFloat()/item.height.coerceAtLeast(1)) }
    var output by remember { mutableStateOf<Surface?>(null) }
    val manager=remember(context) { requireNotNull(context.getSystemService(AudioManager::class.java)) }
    var denied by remember { mutableStateOf(false) }
    ErrorToast(when {
        failed -> "Playback failed"
        denied -> "Audio busy. Tap to retry."
        rateError -> "Playback speed unavailable"
        else -> null
    })
    val focus=remember(player) {
        if(!item.audio) null else AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { event ->
                if(event<0 && playing) {
                    wantsPlayback=false
                    runCatching { player.pause() }
                    playing=false
                }
            }.build()
    }
    fun releaseFocus() {
        if(focus!=null) manager.abandonAudioFocusRequest(focus)
    }
    fun applyRate(next:Float) {
        rate=next
        rateError=false
        // Android starts playback when a nonzero rate is set. Defer while paused.
        if(!playing) return
        try {
            player.playbackParams=android.media.PlaybackParams().setSpeed(next).setPitch(1f)
        } catch(_:RuntimeException) {
            rate=runCatching { player.playbackParams.speed }.getOrDefault(1f)
            rateError=true
        }
    }
    fun startPlayback() {
        if(!ready || (!item.audio && output==null) || failed || !wantsPlayback || playing) return
        if(focus!=null) {
            denied=manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if(denied) { wantsPlayback=false; return }
        }
        try {
            if(position>=total) { player.seekTo(0); position=0f }
            player.start()
            playing=true
            applyRate(rate)
        } catch(_:RuntimeException) { releaseFocus(); failed=true; ready=false; playing=false }
    }
    fun togglePlayback() {
        if(!ready || failed || seeking) return
        wantsPlayback=!playing
        if(playing) {
            releaseFocus()
            runCatching { player.pause() }.onFailure { failed=true; ready=false }
            playing=false
        } else startPlayback()
    }
    LaunchedEffect(playing) {
        showSymbol=true
        if(playing) { delay(850); showSymbol=false }
    }
    DisposableEffect(player) {
        player.setOnErrorListener { _,_,_ -> releaseFocus(); failed=true; playing=false; ready=false; true }
        player.setOnCompletionListener { releaseFocus(); wantsPlayback=false; playing=false; position=total.toFloat() }
        player.setOnPreparedListener {
            if(it.videoHeight>0 && it.videoWidth>0) ratio=it.videoWidth.toFloat()/it.videoHeight
            total=it.duration.toLong().coerceAtLeast(1L)
            ready=true
            startPlayback()
        }
        onDispose {
            playing=false
            releaseFocus()
            player.setOnPreparedListener(null)
            player.setOnCompletionListener(null)
            player.setOnErrorListener(null)
            player.release()
            output?.release()
            output=null
        }
    }
    LaunchedEffect(player) {
        var descriptor: android.content.res.AssetFileDescriptor? = null
        try {
            withContext(Dispatchers.IO) {
                if(item.audio) check(inspectReadable(context,item)!=null)
                else if(item.uri.scheme=="file") check(verifyLocal(item,item.uri))
                descriptor=context.contentResolver.openAssetFileDescriptor(item.uri,"r")
            }
            player.setDataSource(requireNotNull(descriptor))
            player.prepareAsync()
        } catch(e: CancellationException) { throw e }
        catch (_: Exception) { failed=true }
        finally { runCatching { descriptor?.close() } }
    }
    LaunchedEffect(playing) {
        while(playing) {
            if(!seeking) position=runCatching { player.currentPosition.toFloat() }.getOrDefault(position)
            delay(200)
        }
    }
    Box(modifier.background(Color.Black),contentAlignment=Alignment.Center) {
        if(item.audio) {
            FileArtwork(item,Modifier.matchParentSize())
            Text(item.name,Modifier.align(Alignment.TopStart).padding(start=18.dp,top=24.dp,end=92.dp),
                color=Color.White,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if(denied) Text("Audio busy · Tap to retry",Modifier.padding(top=132.dp),color=Color.White)
        } else {
        if(zoom!=null) SideEffect { zoom.aspect=ratio.coerceIn(.05f,20f) }
        Box(Modifier.matchParentSize().zoomLayer(zoom),contentAlignment=Alignment.Center) {
        AndroidView(factory={ctx -> TextureView(ctx).apply {
            surfaceTextureListener=object:TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture,w: Int,h: Int) {
                    output=Surface(texture)
                    player.setSurface(output)
                    startPlayback()
                }
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    if(output!=null) {
                        if(playing) { player.pause(); playing=false }
                        player.setSurface(null)
                        output?.release()
                        output=null
                    }
                    return true
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture,w: Int,h: Int) = Unit
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
            }
        }},modifier=Modifier.aspectRatio(ratio.coerceIn(.05f,20f)))
        }
        }
        if(failed) Text(if(item.audio) "Unable to play this audio" else "Unable to play this video",
            Modifier.background(Color.Black.copy(.8f),CircleShape).padding(12.dp),color=Color.White)
        else if(!ready) CircularProgressIndicator()
        if(ready) {
            val type=if(item.audio) "audio" else "video"
            val action=if(playing) "Pause $type" else if(position>=total) "Replay $type" else "Resume $type"
            Box(Modifier.matchParentSize().clickable(
                interactionSource=remember { MutableInteractionSource() },indication=null,
                role=Role.Button,onClickLabel=action,onClick={togglePlayback()}
            ).semantics { contentDescription=action },contentAlignment=Alignment.Center) {
                if(item.audio || ((showSymbol || !playing) && zoom?.holding!=true)) PlaybackSymbol(playing)
            }
        }
        TextButton(onClick=close,modifier=Modifier.align(Alignment.TopEnd).padding(10.dp)
            .background(Color.Black.copy(.65f),CircleShape)) { Text("Close") }
        if(ready) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Color.Black.copy(.73f)).padding(horizontal=14.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(durationText(position.toLong())+" / "+durationText(total),color=Color.White)
                Spacer(Modifier.weight(1f))
                if(rateError) Text("Unsupported",color=highlight,fontSize=12.sp)
                TextButton(onClick={applyRate(nextRate(rate))},modifier=Modifier.heightIn(min=48.dp)
                    .semantics { contentDescription="Playback speed ${rateLabel(rate)}" }) {
                    Text(rateLabel(rate),fontSize=19.sp,color=highlight,fontWeight=FontWeight.Bold)
                }
            }
            Slider(value=position.coerceIn(0f,total.toFloat()),onValueChange={seeking=true;position=it},
                onValueChangeFinished={
                    runCatching { player.seekTo(position.toLong(),MediaPlayer.SEEK_CLOSEST) }
                        .onFailure { releaseFocus(); failed=true; ready=false; playing=false }
                    seeking=false
                },
                valueRange=0f..total.toFloat())
        }
    }
}
