package local.swipe.cleaner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer

internal val textTypes=setOf("text/plain","text/csv","text/markdown")
internal const val TEXT_LIMIT=16*1024

// A strict prefix decoder keeps binary data out of previews and tolerates a
// multibyte character split at the byte limit. Never interpret markup or formulas.
internal fun previewText(input:InputStream):String? {
    val bytes=ByteArray(TEXT_LIMIT)
    var size=0
    while(size<bytes.size) {
        val n=input.read(bytes,size,bytes.size-size)
        if(n<=0) break
        size+=n
    }
    if(size==0) return null
    val charset=when {
        size>=2 && bytes[0]==0xff.toByte() && bytes[1]==0xfe.toByte() -> Charsets.UTF_16LE
        size>=2 && bytes[0]==0xfe.toByte() && bytes[1]==0xff.toByte() -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    val chars=CharBuffer.allocate(size)
    val result=charset.newDecoder().decode(ByteBuffer.wrap(bytes,0,size),chars,size<TEXT_LIMIT)
    if(result.isError) return null
    chars.flip()
    val text=chars.toString().removePrefix("\uFEFF")
    if(text.any { it.isISOControl() && it !in "\t\r\n" }) return null
    return text.replace("\r\n","\n").replace('\r','\n').replace("\t","    ")
        .trimStart('\n').take(4096).takeIf { it.isNotBlank() }
}

internal fun textPage(context:Context,item:Media,edge:Int):Bitmap? {
    if(!item.textFile || inspectReadable(context,item)==null) return null
    val text=context.contentResolver.openInputStream(item.uri)?.use(::previewText) ?: return null
    val width=edge*3/4
    val padding=edge/22
    val paint=TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.MONOSPACE
        textSize=edge/39f
        color=0xff192537.toInt()
    }
    val layout=StaticLayout.Builder.obtain(text,0,text.length,paint,width-2*padding)
        .setMaxLines(20).setLineSpacing(0f,1.12f).setEllipsize(TextUtils.TruncateAt.END).build()
    return Bitmap.createBitmap(width,edge,Bitmap.Config.ARGB_8888).also {
        val canvas=Canvas(it)
        canvas.drawColor(0xfff6f8fc.toInt())
        canvas.translate(padding.toFloat(),edge*.105f)
        layout.draw(canvas)
    }
}
