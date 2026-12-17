package local.swipe.cleaner

import android.content.Context
import androidx.core.content.edit

enum class Mode(val title: String) {
    INTRO("Welcome"), GALLERY("Gallery"), FOLDERS("Selected folders"), DEEP("Deep scan"), DEMO("Try demo")
}

fun accessFor(mode:Mode, gallery:String?, hasFolders:Boolean, allFiles:Boolean):String? = when(mode) {
    Mode.GALLERY -> gallery
    Mode.FOLDERS -> if(hasFolders) "Folders" else null
    Mode.DEEP -> if(allFiles) "Deep scan" else null
    else -> null
}

fun Context.browseMode():Mode {
    val name=getSharedPreferences("experience",Context.MODE_PRIVATE).getString("mode",null)
    return Mode.entries.find { it.name==name } ?: Mode.INTRO
}

fun Context.switchMode(next:Mode) {
    getSharedPreferences("experience",Context.MODE_PRIVATE).edit { putString("mode",next.name) }
}

fun Context.galleryEnabled()=when(browseMode()) {
    Mode.GALLERY -> accessLabel()!=null
    Mode.DEEP -> deepGranted() && accessLabel()=="Gallery"
    else -> false
}
