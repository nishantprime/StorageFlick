package local.swipe.cleaner

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal fun removeCheckedFile(root: File, item: Media): Boolean {
    val file = File(root, item.relative)
    if (!checkedFile(root,file,item) || !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return false
    Files.delete(file.toPath())
    return Files.notExists(file.toPath(), NOFOLLOW_LINKS)
}
