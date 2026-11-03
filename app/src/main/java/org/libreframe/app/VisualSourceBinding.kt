package org.libreframe.app

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import java.io.File

internal const val VISUAL_SOURCE_LABEL = "corto-source:"

/** Decoder formats can normalize rotation; the immutable source proof remains coded geometry. */
internal data class VisualSourceGeometry(val width: Int, val height: Int, val rotationDegrees: Int) {
    val orientedWidth: Int get() = if (rotationDegrees in setOf(90, 270)) height else width
    val orientedHeight: Int get() = if (rotationDegrees in setOf(90, 270)) width else height
}

@OptIn(markerClass = [UnstableApi::class])
internal fun visualSourceGeometry(sources: List<SequenceSourceSnapshot>, format: Format): VisualSourceGeometry {
    val labelled = format.label?.takeIf { it.startsWith(VISUAL_SOURCE_LABEL) }?.removePrefix(VISUAL_SOURCE_LABEL)
    val candidates = sources.filter { source ->
        (labelled == null || source.sourceId == labelled) &&
            format.rotationDegrees in setOf(0, source.rotationDegrees) &&
            ((format.width == source.width && format.height == source.height) ||
                (format.width == (if (source.rotationDegrees in setOf(90, 270)) source.height else source.width) &&
                    format.height == (if (source.rotationDegrees in setOf(90, 270)) source.width else source.height)))
    }.map { VisualSourceGeometry(it.width, it.height, it.rotationDegrees) }.distinct()
    require(candidates.size == 1) { "Decoder geometry cannot be bound uniquely to its approved coded source/orientation." }
    return candidates.single()
}

/** Labels are engine-local; media bytes, sample data, PTS, crypto flags and original track IDs are unchanged. */
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class VisualSourceExtractors(
    private val sources: Map<File, String>, private val ownedAudio: Set<File> = emptySet(),
) : ExtractorsFactory {
    private val base = DefaultExtractorsFactory()
    override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory {
        base.experimentalSetTextTrackTranscodingEnabled(enabled)
        return this
    }
    override fun setSubtitleParserFactory(factory: SubtitleParser.Factory): ExtractorsFactory {
        base.setSubtitleParserFactory(factory)
        return this
    }
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): ExtractorsFactory {
        base.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs)
        return this
    }
    override fun setParseHagcMetadata(enabled: Boolean): ExtractorsFactory {
        base.setParseHagcMetadata(enabled)
        return this
    }
    override fun createExtractors(): Array<Extractor> = base.createExtractors()
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
        if (File(requireNotNull(uri.path)).canonicalFile in ownedAudio) return base.createExtractors(uri, responseHeaders)
        val id = requireNotNull(sources[File(requireNotNull(uri.path)).canonicalFile]) { "Extractor source is not an owned approved copy." }
        return base.createExtractors(uri, responseHeaders).map { extractor ->
            object : Extractor by extractor {
                @Deprecated("Compatibility forwarding for the pinned Media3 extractor API.")
                @Suppress("DEPRECATION")
                override fun getUnderlyingImplementation(): Extractor = extractor.underlyingImplementation
                @Deprecated("Compatibility forwarding for the pinned Media3 extractor API.")
                @Suppress("DEPRECATION")
                override fun getSniffFailureDetails(): List<SniffFailure> = extractor.sniffFailureDetails
                override fun init(output: ExtractorOutput) {
                    extractor.init(object : ExtractorOutput {
                        override fun endTracks() = output.endTracks()
                        override fun seekMap(seekMap: SeekMap) = output.seekMap(seekMap)
                        override fun track(trackId: Int, type: Int): TrackOutput {
                            val track = output.track(trackId, type)
                            return object : TrackOutput by track {
                                override fun format(format: Format) = track.format(format.buildUpon().setLabel(VISUAL_SOURCE_LABEL + id).build())
                                override fun durationUs(durationUs: Long) = track.durationUs(durationUs)
                            }
                        }
                    })
                }
            }
        }.toTypedArray()
    }
}
