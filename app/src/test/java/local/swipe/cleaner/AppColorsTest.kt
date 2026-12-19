package local.swipe.cleaner

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class AppColorsTest {
    @Test fun freshOrUnknownPreferenceStartsBlue() {
        assertEquals(AppTone.Cobalt,savedTone(null))
        assertEquals(AppTone.Cobalt,savedTone("obsolete"))
        assertEquals(6,AppTone.entries.map { it.fill }.distinct().size)
    }

    @Test fun preferencesRoundTripAndTextIsReadable() {
        for(tone in AppTone.entries) {
            assertEquals(tone,savedTone(tone.name))
            val colors=tone.scheme()
            assertTrue((colors.primary.luminance()+.05f)/(colors.background.luminance()+.05f)>=4.5f)
            assertTrue((colors.onPrimaryContainer.luminance()+.05f)/(colors.primaryContainer.luminance()+.05f)>=4.5f)
        }
    }
}
