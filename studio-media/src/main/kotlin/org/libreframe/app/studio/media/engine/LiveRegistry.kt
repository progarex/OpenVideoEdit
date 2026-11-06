package org.libreframe.app.studio.media.engine

import java.util.concurrent.ConcurrentHashMap
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.media.effects.LiveParams

/**
 * One [LiveParams] per clip id. The holders outlive composition rebuilds, so a slider drag in flight keeps its override
 * across a re-prepare and the effects built by the next [CompositionBuilder] pass read the same instance.
 */
internal class LiveRegistry {
    private val holders = ConcurrentHashMap<String, LiveParams>()

    fun forClip(clipId: String): LiveParams = holders.computeIfAbsent(clipId) { LiveParams() }

    fun set(clipId: String, params: LiveClipParams?) {
        if (params != null) forClip(clipId).params = params else holders[clipId]?.params = null
    }

    fun clear() {
        holders.values.forEach { it.params = null }
        holders.clear()
    }
}
