package org.libreframe.app.studio.data

import org.junit.rules.ExternalResource
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import java.io.File
import java.util.UUID

/** Per-test scratch folder under the module's build directory (never the system temp folder); removed afterwards. */
class ScratchDir : ExternalResource() {
    lateinit var root: File
        private set

    override fun before() {
        val cwd = File(requireNotNull(System.getProperty("user.dir")))
        val module = if (File(cwd, "studio-data/build.gradle.kts").isFile) File(cwd, "studio-data") else cwd
        val base = File(module, "build/test-scratch")
        base.mkdirs()
        root = File(base, "t-" + UUID.randomUUID().toString().take(12))
        check(root.mkdirs()) { "cannot create ${root.path}" }
    }

    override fun after() {
        root.deleteRecursively()
    }

    fun dir(name: String): File = File(root, name).also { it.mkdirs() }
}

internal fun sampleProject(id: String = "p1", name: String = "Draft"): Project {
    val media = MediaInfo(
        uri = "content://media/external/video/media/42",
        displayName = "clip.mp4",
        durationUs = 5_000_000L,
        width = 1920,
        height = 1080,
        rotationDegrees = 90,
        frameRate = 29.97f,
        hasVideo = true,
        hasAudio = true,
        mimeType = "video/mp4",
    )
    val clip = Clip(
        id = "c1",
        media = media,
        startInTimelineUs = 0L,
        sourceInUs = 500_000L,
        sourceOutUs = 4_500_000L,
        speed = 1.5f,
        volume = 0.8f,
        label = "clip",
    )
    val main = Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, zIndex = 0, name = "Main", clips = listOf(clip))
    return Project(
        id = id,
        name = name,
        aspectRatio = AspectRatio.R9_16,
        backgroundColorArgb = 0xFF112233.toInt(),
        tracks = listOf(main),
        createdAtMs = 1L,
        updatedAtMs = 2L,
    )
}

/** Little-endian 16-bit PCM bytes for [samples]. */
internal fun pcm16(vararg samples: Int): ByteArray {
    val out = ByteArray(samples.size * 2)
    samples.forEachIndexed { i, s ->
        out[i * 2] = (s and 0xFF).toByte()
        out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
    }
    return out
}
