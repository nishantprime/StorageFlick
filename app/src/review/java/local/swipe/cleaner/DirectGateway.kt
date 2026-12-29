package local.swipe.cleaner

@Suppress("UNUSED_PARAMETER")
internal fun inspectDirect(context: android.content.Context, item: Media): FileStamp? = null
@Suppress("UNUSED_PARAMETER")
internal fun inspectReadable(context: android.content.Context, item: Media): FileStamp? = null
@Suppress("UNUSED_PARAMETER")
internal fun removeDirect(context: android.content.Context, item: Media): Boolean = false

@Suppress("UNUSED_PARAMETER")
internal fun folderChildren(context:android.content.Context,item:Media):Set<String>? = null
