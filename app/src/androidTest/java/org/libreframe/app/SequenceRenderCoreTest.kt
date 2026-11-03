package org.libreframe.app

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException

@RunWith(AndroidJUnit4::class)
class SequenceRenderCoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private val workspaces = mutableListOf<RenderWorkspace>()
    private val sources = mutableListOf<ProjectSource>()
    private var previousGrants = emptySet<Uri>()

    @Before
    fun setUp() {
        root = File(context.cacheDir, "render-core-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
    }

    @After
    fun tearDown() {
        for (workspace in workspaces) Media3SequenceRenderer(context).cleanup(workspace)
        val access = MediaAccess(context)
        for (uri in sources.map { Uri.parse(it.uri) }.distinct()) {
            if (uri !in previousGrants) access.releaseRead(uri)
        }
        root.deleteRecursively()
    }

    @Test
    fun nonIdrSequenceRendersFiftyOneIdentifiedFramesAndActualPreviewMatches() {
        val a = source(1)
        val b = source(2)
        val project = SequenceRenderFixtures.sequence(a, b)
        val approval = approve(project)
        val originalHashes = hashes(project)
        val output = output()
        Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), workspace(project), { false })
        val evidence = SequenceRenderOracle.decode(context, Uri.fromFile(output), 0)
        val observed = mutableListOf<ObservedSequenceFrame>()
        Media3HeadlessSequencePreview(context).capture(approval, workspace(project), { false }) { frame ->
            observed += SequenceRenderOracle.preview(frame)
        }
        SequenceRenderOracle.assertPrimaryFrames(observed)
        assertEquals(evidence.frames.map { it.source to it.sourceFrame }, observed.map { it.source to it.sourceFrame })
        assertEquals(originalHashes, hashes(project))
        report("video-and-actual-preview", output, evidence, observed.size)
    }

    @Test
    fun everyRightAngleIsAppliedOnceIntoLandscapePixels() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val project = SequenceRenderFixtures.sequence(source(1, rotation), source(2, rotation))
            val originalHashes = hashes(project)
            val output = output()
            Media3SequenceRenderer(context).execute(approve(project), Uri.fromFile(output), workspace(project), { false })
            val evidence = SequenceRenderOracle.decode(context, Uri.fromFile(output), 0)
            assertEquals(originalHashes, hashes(project))
            report("orientation-$rotation", output, evidence)
        }
    }

    @Test
    fun monoAndStereoRetainAudioPulsesAndSourceChannelIdentity() {
        for (channels in 1..2) {
            val project = SequenceRenderFixtures.sequence(source(1, channels = channels), source(2, channels = channels))
            val originalHashes = hashes(project)
            val output = output()
            Media3SequenceRenderer(context)
                .execute(approve(project), Uri.fromFile(output), workspace(project), { false })
            val evidence = SequenceRenderOracle.decode(context, Uri.fromFile(output), channels)
            assertEquals(3 * channels, evidence.audioOffsetsUs.size)
            assertEquals(originalHashes, hashes(project))
            report("aac-$channels", output, evidence)
        }
    }

    @Test
    fun cancelledAudioCannotTouchDestinationOrOriginals() {
        val project = SequenceRenderFixtures.sequence(source(1, channels = 1), source(2, channels = 1))
        val output = output()
        val before = hashes(project)
        val approval = approve(project)
        assertThrows(CancellationException::class.java) {
            Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), workspace(project), { true })
        }
        assertTrue(output.isFile)
        assertEquals(0L, output.length())
        assertEquals(before, hashes(project))
    }

    @Test
    fun offGridDraftRemainsExactAndIsRejectedInsteadOfQuantized() {
        val project = SequenceRenderFixtures.sequence(source(1), source(2))
        approve(project)
        val clips = project.sequence.clips.toMutableList()
        clips[0] = clips[0].copy(sourceStartUs = 100_123, sourceEndUs = 700_123)
        val offGrid = project.copy(sequence = EditSequence(project.sequence.id, project.sources, clips))
        val before = ProjectJson.encode(offGrid)
        expectFailure(Regex("frame|grid|align", RegexOption.IGNORE_CASE)) { approve(offGrid) }
        assertEquals(before, ProjectJson.encode(offGrid))
    }

    @Test
    fun mixedAudioTrackPresenceIsNotSilentlyDroppedOrFilled() {
        val a = source(1)
        val b = source(2)
        approve(SequenceRenderFixtures.sequence(a, b))
        val mixed = SequenceRenderFixtures.sequence(a, source(2, channels = 1))
        val before = ProjectJson.encode(mixed)
        expectFailure(Regex("audio|layout|track", RegexOption.IGNORE_CASE)) { approve(mixed) }
        assertEquals(before, ProjectJson.encode(mixed))
    }

    @Test
    fun changedOriginalBytesFailBeforeDestinationAccess() {
        val a = source(1)
        val b = source(2)
        val project = SequenceRenderFixtures.sequence(a, b)
        val approval = approve(project)
        val original = SequenceRenderFixtures.hash(context, Uri.parse(a.uri))
        SequenceRenderFixtures.mutateOwnedFixture(context, Uri.parse(a.uri))
        val changed = SequenceRenderFixtures.hash(context, Uri.parse(a.uri))
        assertNotEquals(original, changed)
        val output = output()
        expectFailure(Regex("chang|fingerprint|hash|approved|match", RegexOption.IGNORE_CASE)) {
            Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), workspace(project), { false })
        }
        assertTrue("An unverified destination was deleted.", output.isFile)
        assertEquals(0L, output.length())
        assertEquals(changed, SequenceRenderFixtures.hash(context, Uri.parse(a.uri)))
    }

    @Test
    fun nonFirstSourceCannotBeAnOutputDestination() {
        val a = source(1)
        val b = source(2)
        val project = SequenceRenderFixtures.sequence(a, b)
        val before = hashes(project)
        expectFailure(Regex("destination|alias", RegexOption.IGNORE_CASE)) {
            Media3SequenceRenderer(context).execute(approve(project), Uri.parse(b.uri), workspace(project), { false })
        }
        assertEquals(before, hashes(project))
    }

    @Test
    fun preCancelledRenderCannotTouchExistingBytes() {
        val project = SequenceRenderFixtures.sequence(source(1), source(2))
        val output = output().apply { writeText("owned-test-sentinel") }
        val approval = approve(project)
        val before = hashes(project)
        assertThrows(CancellationException::class.java) {
            Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), workspace(project), { true })
        }
        assertEquals("owned-test-sentinel", output.readText())
        assertEquals(before, hashes(project))
    }

    private fun source(id: Int, rotation: Int = 0, channels: Int = 0): ProjectSource =
        SequenceRenderFixtures.source(context, id, rotation, channels).also { sources += it }

    private fun approve(project: EditProject): RenderApproval =
        RenderApproval(SequenceRenderPlanner(context).plan(project, 0), confirmed = true)

    private fun workspace(project: EditProject): RenderWorkspace = RenderWorkspace(
        UUID.randomUUID().toString(), project.sources.map { it.id },
    ).also { workspaces += it }

    private fun output(): File = File(root, "${UUID.randomUUID()}.mp4").apply { check(createNewFile()) }

    private fun hashes(project: EditProject): List<String> =
        project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }

    private fun expectFailure(message: Regex, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            assertTrue(error.toString(), message.containsMatchIn(error.message.orEmpty()))
            return
        }
        fail("Expected an explicit supported-profile/source rejection.")
    }

    private fun report(case: String, output: File, evidence: SequenceDecodeEvidence, previewFrames: Int = 0) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val json = JSONObject().put("case", case).put("api", Build.VERSION.SDK_INT)
            .put("fingerprint", Build.FINGERPRINT).put("profile", "720p30-baseline-v1")
            .put("decodedVideoFrames", evidence.frames.size).put("previewFrames", previewFrames)
            .put("audioChannels", evidence.audioChannels).put("audioOffsetsUs", JSONArray(evidence.audioOffsetsUs))
            .put("identifiedFrames", JSONArray(evidence.frames.map { "${it.source}:${it.sourceFrame}" }))
            .put("outputSha256", SequenceRenderFixtures.hash(context, Uri.fromFile(output)))
            .put("appApkSha256", SequenceRenderFixtures.hash(context, Uri.fromFile(File(context.applicationInfo.sourceDir))))
            .put("testApkSha256", SequenceRenderFixtures.hash(
                context, Uri.fromFile(File(instrumentation.context.applicationInfo.sourceDir)),
            )).toString()
        check(json.toByteArray(Charsets.UTF_8).size < 3800)
        Log.i("CortoRenderQualification", "RENDER_JSON $json")
    }
}
