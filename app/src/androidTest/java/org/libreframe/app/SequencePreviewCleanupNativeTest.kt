package org.libreframe.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class SequencePreviewCleanupNativeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun cancellationAfterAnActualNativeFrameSettlesOwnersAndAllowsLaterAdmission() {
        val previous = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val source = SequenceRenderFixtures.source(context, 1)
        val hash = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
        val root = File(context.cacheDir, "sequence-render-v1")
        val priorWorkspaces = root.listFiles().orEmpty().map { it.name }.toSet()
        val workspace = RenderWorkspace(id(), listOf(source.id))
        try {
            val project = EditProject(id(), "Actual frame cancellation", EditSequence(id(), listOf(source),
                listOf(SequenceClip(id(), source.id, 100_000, 1_800_000, 0)), CanvasVisual()))
            val plan = SequenceRenderPlanner(context).plan(project, 0)
            val cancelled = AtomicBoolean()
            var actualFrames = 0
            assertThrows(CancellationException::class.java) {
                Media3HeadlessSequencePreview(context, detailedInfoLogging = true)
                    .capture(RenderApproval(plan, true), workspace, cancelled::get) { image ->
                        assertEquals(100_000L, plan.schedule.frame(actualFrames).sourceTimeUs)
                        assertTrue(kotlin.math.abs(image.actualPresentationTimeNs / 1000) <= 1)
                        actualFrames++
                        cancelled.set(true)
                    }
            }
            assertEquals(1, actualFrames)
            assertFalse(SequenceRenderSession.isPoisoned())
            Media3SequenceRenderer(context).cleanup(workspace)
            assertEquals(priorWorkspaces, root.listFiles().orEmpty().map { it.name }.toSet())
            assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
            SequenceRenderSession.acquire().use { next -> next.withOwner { assertTrue(cancelled.get()) } }
        } finally {
            Media3SequenceRenderer(context).cleanup(workspace)
            if (Uri.parse(source.uri) !in previous) MediaAccess(context).releaseRead(Uri.parse(source.uri))
        }
    }
    private fun id() = UUID.randomUUID().toString()
}
