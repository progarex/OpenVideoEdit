package org.libreframe.app

import android.icu.text.BreakIterator
import java.util.Locale

internal object CaptionGraphemeBoundary {
    fun isBoundary(text: String, index: Int): Boolean {
        if (index !in 0..text.length) return false
        return BreakIterator.getCharacterInstance(Locale.ROOT).run {
            setText(text)
            isBoundary(index)
        }
    }
}
