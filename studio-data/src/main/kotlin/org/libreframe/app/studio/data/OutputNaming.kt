package org.libreframe.app.studio.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Pure naming rules for exported videos published to the gallery. */
internal object OutputNaming {
    const val EXTENSION = ".mp4"
    private const val MAX_BASE_LENGTH = 100
    private val ILLEGAL = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")

    /** Name used when the caller supplies none (or nothing usable): Corto_yyyyMMdd_HHmmss.mp4 in local time. */
    fun defaultName(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val format = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { timeZone = zone }
        return "Corto_${format.format(Date(nowMs))}$EXTENSION"
    }

    /** Turns [requested] into a safe single-segment *.mp4 file name, falling back to [defaultName]. */
    fun resolve(requested: String, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
        var base = requested.substringAfterLast('/').substringAfterLast('\\')
        base = ILLEGAL.replace(base, " ").replace(Regex("\\s+"), " ").trim()
        if (base.endsWith(EXTENSION, ignoreCase = true)) base = base.dropLast(EXTENSION.length)
        base = base.trim().trimEnd('.', ' ')
        if (base.length > MAX_BASE_LENGTH) {
            base = base.take(MAX_BASE_LENGTH)
            if (base.last().isHighSurrogate()) base = base.dropLast(1)
            base = base.trimEnd('.', ' ')
        }
        if (base.isEmpty()) return defaultName(nowMs, zone)
        return base + EXTENSION
    }

    /** First of "name.mp4", "name (1).mp4", "name (2).mp4"... not present in [existing] (case-insensitive). */
    fun unique(name: String, existing: Collection<String>): String {
        val taken = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        if (name.lowercase(Locale.ROOT) !in taken) return name
        val base = name.removeSuffix(EXTENSION)
        var counter = 1
        while (true) {
            val candidate = "$base ($counter)$EXTENSION"
            if (candidate.lowercase(Locale.ROOT) !in taken) return candidate
            counter++
        }
    }
}
