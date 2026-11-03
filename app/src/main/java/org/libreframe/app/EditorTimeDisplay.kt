package org.libreframe.app

import java.math.BigDecimal
import java.math.RoundingMode

internal object EditorTimeDisplay {
    fun tenths(timeUs: Long): BigDecimal {
        require(timeUs >= 0)
        return BigDecimal.valueOf(timeUs, 6).setScale(1, RoundingMode.HALF_UP)
    }
}
