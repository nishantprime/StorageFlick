package local.swipe.cleaner

import android.content.ContentResolver
import android.provider.MediaStore

internal fun deleteSender(resolver: ContentResolver, items: List<Media>): android.content.IntentSender {
    require(deletionBlock(items) == null)
    return MediaStore.createDeleteRequest(resolver, items.map { it.uri }).intentSender
}
