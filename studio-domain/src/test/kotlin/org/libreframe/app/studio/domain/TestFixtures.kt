package org.libreframe.app.studio.domain

import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.port.IdGenerator
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProbeResult

const val SEC = 1_000_000L

fun media(
    uri: String = "file:///clip.mp4",
    durationUs: Long = 60 * SEC,
    hasVideo: Boolean = true,
    hasAudio: Boolean = true,
    width: Int = 1920,
    height: Int = 1080,
    rotationDegrees: Int = 0,
    name: String = "clip.mp4",
): MediaInfo = MediaInfo(uri, name, durationUs, width, height, rotationDegrees, 30f, hasVideo, hasAudio, "video/mp4")

/** A video clip that plays [lenUs] of timeline time at [speed], starting [srcInUs] into its media. */
fun vclip(
    id: String,
    startUs: Long,
    lenUs: Long,
    srcInUs: Long = 0L,
    speed: Float = 1f,
    media: MediaInfo = media(),
): Clip = Clip(id, media, startUs, srcInUs, srcInUs + Math.round(lenUs * speed.toDouble()), speed, label = id)

fun aclip(id: String, startUs: Long, lenUs: Long, srcInUs: Long = 0L): Clip =
    Clip(id, media(uri = "file:///$id.m4a", hasVideo = false), startUs, srcInUs, srcInUs + lenUs, label = id)

fun tclip(id: String, startUs: Long, lenUs: Long, text: TextContent = TextContent()): Clip =
    Clip(id, null, startUs, 0L, lenUs, text = text, label = id)

fun overlay(id: String, z: Int, vararg clips: Clip, locked: Boolean = false): Track =
    Track(id, TrackType.OVERLAY_VIDEO, z, "Overlay $z", locked = locked, clips = clips.toList())

fun audio(id: String, z: Int, vararg clips: Clip, locked: Boolean = false, muted: Boolean = false, solo: Boolean = false): Track =
    Track(id, TrackType.AUDIO, z, "Audio ${z + 1}", muted = muted, locked = locked, solo = solo, clips = clips.toList())

fun titles(id: String, z: Int, vararg clips: Clip, locked: Boolean = false, hidden: Boolean = false): Track =
    Track(id, TrackType.TEXT, z, "Text ${z - 999}", hidden = hidden, locked = locked, clips = clips.toList())

fun sticker(id: String = "hello"): GraphicContent = CortoStickers.content(id)!!

fun picture(uri: String = "content://media/picture/1", width: Int = 4000, height: Int = 3000): GraphicContent =
    GraphicContent(kind = GraphicKind.PICTURE, uri = uri, widthPx = width, heightPx = height, sourceBytes = 1_000_000L)

fun gclip(id: String, startUs: Long, lenUs: Long, graphic: GraphicContent = sticker()): Clip =
    Clip(id, null, startUs, 0L, lenUs, graphic = graphic, label = id)

fun graphics(id: String, z: Int, vararg clips: Clip, locked: Boolean = false, hidden: Boolean = false): Track =
    Track(id, TrackType.GRAPHIC, z, "Sticker ${z - 499}", hidden = hidden, locked = locked, clips = clips.toList())

fun project(main: List<Clip> = emptyList(), vararg extra: Track): Project =
    Project(
        id = "p",
        tracks = listOf(Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = main)) + extra,
    )

private fun failure(message: String): Nothing = throw AssertionError(message)

/** Applies [command] and fails the test unless it is accepted. */
fun Project.ok(command: EditCommand): Project = when (val outcome = command.apply(this)) {
    is EditOutcome.Applied -> outcome.project
    is EditOutcome.Rejected -> failure("Expected '${command.label}' to apply but it was rejected: ${outcome.rejection}")
}

/** Applies [command] and fails the test unless it is rejected. */
fun Project.rejection(command: EditCommand): Rejection = when (val outcome = command.apply(this)) {
    is EditOutcome.Applied -> failure("Expected '${command.label}' to be rejected but it applied")
    is EditOutcome.Rejected -> outcome.rejection
}

val Project.main: Track get() = track(Project.MAIN_TRACK_ID)!!

fun Project.clipIds(trackId: String): List<String> = track(trackId)!!.clips.map { it.id }

class SequentialIds(private val prefix: String = "id") : IdGenerator {
    private var next = 0
    override fun newId(): String = "$prefix${++next}"
}

class FakeProbe(private val results: Map<String, ProbeResult>) : MediaProbe {
    val probed = mutableListOf<String>()

    override suspend fun probe(uri: String): ProbeResult {
        probed += uri
        return results[uri] ?: ProbeResult.Failed("unknown file")
    }

    override suspend fun isReadable(uri: String): Boolean = results[uri] is ProbeResult.Ok
}
