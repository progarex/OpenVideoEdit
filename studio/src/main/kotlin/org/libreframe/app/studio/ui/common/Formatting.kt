package org.libreframe.app.studio.ui.common

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import org.libreframe.app.studio.domain.model.StudioLimits

/** 0..1 fraction as a whole percent: "35%". */
fun formatPercent(fraction: Float): String = "${(fraction * 100f).roundToInt()}%"

/** -1..1 adjustment as signed points: "+25", "0", "\u221210" (a real minus sign reads better than a hyphen). */
fun formatSigned(value: Float): String {
    val points = (value * 100f).roundToInt()
    return when {
        points > 0 -> "+$points"
        points < 0 -> "\u2212${abs(points)}"
        else -> "0"
    }
}

/** "0.5\u00D7", "1\u00D7", "2.25\u00D7": at most two decimals, locale-aware separator. */
fun formatSpeed(speed: Float, locale: Locale = Locale.getDefault()): String =
    DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale)).format(speed.toDouble()) + "\u00D7"

/** "1.5 s" with one decimal. */
fun formatSeconds(us: Long, locale: Locale = Locale.getDefault()): String =
    DecimalFormat("0.0", DecimalFormatSymbols.getInstance(locale)).format(us / 1_000_000.0) + " s"

/** Duration for screen readers: "55 minutes 12 seconds", "1 minute", "0 seconds". */
fun spokenDuration(us: Long): String {
    val totalSeconds = (us.coerceAtLeast(0L) / 1_000_000L).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    fun unit(n: Int, name: String) = if (n == 1) "$n $name" else "$n ${name}s"
    return when {
        minutes == 0 -> unit(seconds, "second")
        seconds == 0 -> unit(minutes, "minute")
        else -> "${unit(minutes, "minute")} ${unit(seconds, "second")}"
    }
}

/**
 * Logarithmic slider mapping for clip speed: equal slider distance means an equal speed ratio, so 0.25\u00D7 to 1\u00D7 gets
 * as much room as 1\u00D7 to 4\u00D7. Positions near a preset snap to it (a magnet) and the result is rounded to 0.01.
 */
object SpeedScale {
    private const val MIN = StudioLimits.MIN_SPEED
    private const val MAX = StudioLimits.MAX_SPEED
    private const val SNAP_DISTANCE = 0.025f

    val presets: List<Float> = listOf(0.25f, 0.5f, 1f, 2f, 4f)

    fun toPosition(speed: Float): Float = (ln(speed.coerceIn(MIN, MAX) / MIN) / ln(MAX / MIN)).coerceIn(0f, 1f)

    fun toSpeed(position: Float): Float {
        val p = position.coerceIn(0f, 1f)
        val magnet = presets.firstOrNull { abs(toPosition(it) - p) <= SNAP_DISTANCE }
        val raw = magnet ?: (MIN * (MAX / MIN).pow(p))
        return ((raw * 100f).roundToInt() / 100f).coerceIn(MIN, MAX)
    }
}
