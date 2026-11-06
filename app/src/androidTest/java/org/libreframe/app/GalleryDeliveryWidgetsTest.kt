package org.libreframe.app

import android.content.res.Configuration
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Presentation/ownership policy only; no MediaStore copy or service verification is performed here. */
@RunWith(AndroidJUnit4::class)
class GalleryDeliveryWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val scopes = mutableListOf<CoroutineScope>()
    private val fakes = mutableListOf<FakeActions>()

    @After fun closeWorkers() {
        fakes.forEach { it.release.countDown() }
        main { scopes.forEach { it.cancel() } }
    }

    @Test fun legacyFailedAndActiveExportNeverEnableGallery() {
        val job = completed()
        val actions = fake(job)
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main {
            controller.updateJob(job.copy(completedOutput = null), false)
            assertFalse(controller.state.value.canSave)
            assertTrue(controller.state.value.message.contains("Re-export"))
            controller.updateJob(job, true)
            assertFalse(controller.state.value.canSave)
            controller.updateJob(job.copy(state = ExportJobState.FAILED, completedOutput = null), false)
            assertFalse(controller.state.value.canSave)
        }
        assertEquals(0, actions.starts.get())
    }

    @Test fun explicitTapQueuesOnceAndSavedWaitsForOwnerRelease() {
        val job = completed()
        val actions = fake(job)
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main {
            controller.save { true }
            controller.save { true }
            assertTrue(controller.state.value.working)
        }
        await { actions.starts.get() == 1 && controller.state.value.phase == GalleryDeliveryUiPhase.SAVING }
        main {
            actions.saved(releaseBusy = false)
            assertTrue(controller.isBusy)
        }
        await { controller.state.value.phase == GalleryDeliveryUiPhase.SAVING }
        main { actions.busy.value = false }
        await { controller.state.value.phase == GalleryDeliveryUiPhase.SAVED && !controller.state.value.working }
        assertEquals(ExportJobState.COMPLETE, job.state)
        assertEquals(1, actions.starts.get())
    }

    @Test fun repeatedSaveRechecksSameExistingCopyAndRemainsClickable() {
        val job = completed()
        val actions = fake(job).apply { saved() }
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        val firstUri = requireNotNull(actions.record.value).rowUri
        main { controller.save { true } }
        await { actions.starts.get() == 1 && !controller.state.value.working }
        main { controller.save { true } }
        await { actions.starts.get() == 2 && !controller.state.value.working }
        assertEquals(firstUri, requireNotNull(actions.record.value).rowUri)
        assertEquals(0, actions.newCopies.get())
        assertEquals(2, actions.preflights.get())
        main {
            assertTrue(controller.state.value.canSave)
            assertEquals(GalleryDeliveryUiPhase.SAVED, controller.state.value.phase)
            assertTrue(controller.state.value.message.contains("same entry"))
        }
    }

    @Test fun staleJobAndLatePendingFrameCannotQueueThePreflightResult() {
        val job = completed()
        val actions = fake(job).apply { blocked = true }
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main { controller.save { true } }
        assertTrue(actions.entered.await(5, TimeUnit.SECONDS))
        val next = completed()
        main { controller.updateJob(next, false) }
        actions.release.countDown()
        await { !controller.state.value.working && controller.state.value.jobId == next.id }
        assertEquals(0, actions.starts.get())

        var allowed = true
        val pendingActions = fake(job).apply { blocked = true }
        val pendingController = controller(job, pendingActions)
        await { pendingController.state.value.canSave }
        main { pendingController.save { allowed } }
        assertTrue(pendingActions.entered.await(5, TimeUnit.SECONDS))
        main { allowed = false }
        pendingActions.release.countDown()
        await { !pendingController.state.value.working }
        assertEquals(0, pendingActions.starts.get())
        assertEquals(ExportJobState.COMPLETE, job.state)
    }

    @Test fun cancelPreflightWaitsForWorkerAndNeverQueuesALateResult() {
        val job = completed()
        val actions = fake(job).apply { blocked = true }
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main { controller.save { true } }
        assertTrue(actions.entered.await(5, TimeUnit.SECONDS))
        main {
            controller.cancel()
            assertTrue(controller.state.value.working)
            assertEquals(GalleryDeliveryUiPhase.CANCELLING, controller.state.value.phase)
            assertFalse(controller.state.value.canSave)
        }
        actions.release.countDown()
        await { controller.state.value.canSave && !controller.state.value.working }
        assertEquals(0, actions.starts.get())
    }

    @Test fun foregroundExitStopsOnlyUnqueuedRequestsAndDoesNotCancelServiceCopy() {
        val job = completed()
        val actions = fake(job).apply { blocked = true }
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main { controller.save { true } }
        assertTrue(actions.entered.await(5, TimeUnit.SECONDS))
        main { controller.leaveForeground() }
        actions.release.countDown()
        await { !controller.state.value.working }
        assertEquals(0, actions.starts.get())

        val activeActions = fake(job)
        val activeController = controller(job, activeActions)
        await { activeController.state.value.canSave }
        main { activeController.save { true } }
        await { activeActions.starts.get() == 1 && activeController.state.value.phase == GalleryDeliveryUiPhase.SAVING }
        main { activeController.leaveForeground() }
        assertEquals(0, activeActions.cancels.get())
        assertTrue(activeActions.busy.value)
    }

    @Test fun checkedCancellationRetainsExactCleanupUriAndAcknowledgesOnlyAfterRelease() {
        val job = completed()
        val actions = fake(job)
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main { controller.save { true } }
        await { actions.starts.get() == 1 && controller.state.value.phase == GalleryDeliveryUiPhase.SAVING }
        val owner = requireNotNull(actions.record.value).operationId
        main { controller.cancel() }
        await { actions.cancels.get() == 1 && controller.state.value.phase == GalleryDeliveryUiPhase.CANCELLING }
        assertEquals(owner, actions.cancelOwner)
        assertTrue(controller.state.value.working)
        val uri = "content://media/external_primary/video/media/73"
        main {
            actions.record.value = requireNotNull(actions.record.value).copy(
                state = GalleryDeliveryState.CLEANUP_REQUIRED, rowUri = uri,
                phase = GalleryDeliveryPhase.ROW_OWNED, message = "Provider refused deletion.",
            )
        }
        await { controller.state.value.working }
        main { actions.busy.value = false }
        await { controller.state.value.phase == GalleryDeliveryUiPhase.CLEANUP_REQUIRED }
        main {
            assertTrue(controller.state.value.message.contains(uri))
            assertTrue(controller.state.value.canRetry)
            assertFalse(controller.state.value.canSave)
        }
    }

    @Test fun coldInterruptedAndRecreatedSavedMetadataNeverStartACopyAutomatically() {
        val job = completed()
        val actions = fake(job).apply {
            record.value = recordFor(GalleryDeliveryState.INTERRUPTED, "Interrupted before publication.")
        }
        val controller = controller(job, actions)
        await { controller.state.value.canRetry }
        val snapshot = main { controller.capture() }
        val recreated = controller(job, actions)
        main { recreated.restore(snapshot) }
        await { recreated.state.value.canRetry }
        assertEquals(0, actions.starts.get())
        assertEquals(0, actions.retries.get())
        main { recreated.retry { true } }
        await { actions.retries.get() == 1 && recreated.state.value.phase == GalleryDeliveryUiPhase.SAVING }

        val savedActions = fake(job).apply { saved() }
        val savedController = controller(job, savedActions)
        await { savedController.state.value.phase == GalleryDeliveryUiPhase.SAVED }
        val savedBundle = main { savedController.capture() }
        val savedRecreated = controller(job, savedActions)
        main { savedRecreated.restore(savedBundle) }
        await { savedRecreated.state.value.canSave }
        assertEquals(0, savedActions.starts.get())
        assertEquals(0, savedActions.newCopies.get())
    }

    @Test fun changedCompletedOutputAndMissingSavedCopyAreUnavailableWithoutReplacement() {
        val job = completed()
        val actions = fake(job).apply { preflightFailure = IOException("Completed MP4 bytes changed.") }
        val controller = controller(job, actions)
        await { controller.state.value.canSave }
        main { controller.save { true } }
        await { controller.state.value.phase == GalleryDeliveryUiPhase.UNAVAILABLE && !controller.state.value.working }
        assertFalse(controller.state.value.canSave)
        assertEquals(0, actions.starts.get())
        assertEquals(ExportJobState.COMPLETE, job.state)

        val savedActions = fake(job).apply {
            saved()
            savedCopyMissing = true
        }
        val savedController = controller(job, savedActions)
        await { savedController.state.value.canSave }
        main { savedController.save { true } }
        await { savedController.state.value.phase == GalleryDeliveryUiPhase.UNAVAILABLE && !savedController.state.value.working }
        assertFalse(savedController.state.value.canSave)
        assertFalse(savedController.state.value.canRetry)
        assertEquals(0, savedActions.newCopies.get())
        assertTrue(savedController.state.value.message.contains("not be silently duplicated"))
        assertEquals(ExportJobState.COMPLETE, job.state)
    }

    @Test fun readErrorsHaveExplicitRetryAndRawRecoveryIsBoundToExactReceipt() {
        val job = completed()
        val actions = fake(job).apply { readFailure = IOException("Newer gallery schema.") }
        val controller = controller(job, actions)
        await { controller.state.value.retryReading }
        main {
            assertFalse(controller.state.value.canSave)
            controller.save { true }
        }
        assertEquals(0, actions.starts.get())
        actions.readFailure = null
        main { controller.retry { true } }
        await { controller.state.value.canSave }
        actions.preflightFailure = IOException("Completed MP4 bytes changed.")
        main { controller.save { true } }
        await { controller.state.value.phase == GalleryDeliveryUiPhase.UNAVAILABLE && !controller.state.value.working }
        val snapshot = main { controller.capture() }
        val same = controller(job, fake(job))
        main { same.restore(snapshot) }
        await { same.state.value.phase == GalleryDeliveryUiPhase.UNAVAILABLE }
        assertFalse(same.state.value.canSave)
        val moved = job.copy(destination = "content://gallery-ui/other",
            completedOutput = requireNotNull(job.completedOutput).copy(uri = "content://gallery-ui/other"))
        val other = controller(moved, fake(moved))
        main { other.restore(snapshot) }
        await { other.state.value.canSave }
        assertEquals(0, actions.starts.get())
    }

    @Test fun activeServiceReattachesWithoutRestoreOrDuplicateStart() {
        val job = completed()
        val actions = fake(job).apply {
            record.value = recordFor(GalleryDeliveryState.RUNNING, "Verifying unpublished copy.")
            busy.value = true
        }
        val controller = controller(job, actions)
        await { controller.state.value.phase == GalleryDeliveryUiPhase.SAVING }
        assertEquals(0, actions.restores.get())
        assertFalse(controller.state.value.canSave)
        main { actions.saved() }
        await { controller.state.value.canSave && controller.state.value.phase == GalleryDeliveryUiPhase.SAVED }
        assertEquals(0, actions.starts.get())
    }

    @Test fun deliveryTrayWrapsAt200PercentAndKeepsShareIndependentOfUnavailableGallery() {
        main {
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(context.resources.configuration).apply {
                    fontScale = 2f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
                val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_Corto)
                val tray = OutputDeliveryTrayView(themed)
                var saves = 0
                var shares = 0
                tray.onGallerySave = { saves++ }
                tray.onShare = { shares++ }
                val longName = "مقطع " + "Long user video name ".repeat(5) + ".mp4"
                val shareState = OutputDeliveryUiState(true, id(), canShare = true, message = "Export complete.")
                val galleryState = GalleryDeliveryUiState(true, shareState.jobId, GalleryDeliveryUiPhase.SAVED,
                    longName, canSave = true)
                tray.bind(shareState, gallery = galleryState)
                val save = tray.findViewById<MaterialButton>(R.id.delivery_gallery_save)
                val share = tray.findViewById<MaterialButton>(R.id.delivery_share)
                val status = tray.findViewById<TextView>(R.id.delivery_gallery_status)
                assertTrue(save.minimumHeight >= themed.editorDp(48))
                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, status.accessibilityLiveRegion)
                assertTrue(status.text.contains(longName))
                assertEquals(themed.getString(R.string.delivery_gallery_recheck), save.text.toString())
                save.performClick()
                save.performClick()
                assertEquals(2, saves)
                tray.bind(shareState, gallery = galleryState, galleryExternallyBusy = true)
                assertFalse(save.isEnabled)
                tray.bind(shareState, gallery = galleryState.copy(
                    phase = GalleryDeliveryUiPhase.UNAVAILABLE, canSave = false,
                ))
                assertFalse(save.isEnabled)
                assertTrue(share.isEnabled)
                share.performClick()
                assertEquals(1, shares)
                tray.bind(shareState, externallyBusy = true, gallery = galleryState.copy(
                    phase = GalleryDeliveryUiPhase.SAVING, canSave = false, canCancel = true, working = true,
                ), galleryExternallyBusy = false)
                assertFalse(share.isEnabled)
                assertEquals(View.VISIBLE, tray.findViewById<View>(R.id.delivery_gallery_cancel).visibility)
                assertTrue(status.text.contains("not published"))
                tray.bind(shareState, gallery = galleryState.copy(
                    phase = GalleryDeliveryUiPhase.CLEANUP_REQUIRED, canSave = false, canRetry = true,
                ))
                assertEquals(View.VISIBLE, tray.findViewById<View>(R.id.delivery_gallery_retry).visibility)
                tray.measure(View.MeasureSpec.makeMeasureSpec(themed.editorDp(360), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                tray.layout(0, 0, tray.measuredWidth, tray.measuredHeight)
                assertTrue(tray.measuredHeight > 0)
                assertFalse(save.maxLines == 1)
            }
        }
    }

    private fun fake(job: ExportJobRecord) = FakeActions(job).also { fakes += it }

    private fun controller(job: ExportJobRecord, actions: FakeActions): GalleryDeliveryController = main {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }
        GalleryDeliveryController(context, scope, actions).also {
            it.updateJob(job, false)
            it.readStatus()
        }
    }

    private fun completed(): ExportJobRecord {
        val project = EditProject.create("Gallery UI", "content://gallery-ui/source", "source.mp4", 1_000_000)
        val jobId = id()
        val uri = "content://gallery-ui/output/$jobId"
        return ExportJobRecord(jobId, ExportApproval(project, 0, 1_000_000, "metadata-fixture", true),
            uri, ExportJobState.COMPLETE, "Export complete.",
            completedOutput = CompletedOutputReceipt(jobId, uri, "video/mp4", 128, "a".repeat(64)))
    }

    private class FakeActions(private val job: ExportJobRecord) : GalleryDeliveryActions {
        override val record = MutableStateFlow<GalleryDeliveryRecord?>(null)
        override val busy = MutableStateFlow(false)
        override val recoveryError: String? get() = null
        @Volatile var blocked = false
        @Volatile var preflightFailure: Exception? = null
        @Volatile var readFailure: Exception? = null
        @Volatile var savedCopyMissing = false
        @Volatile var cancelOwner: String? = null
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val restores = AtomicInteger()
        val preflights = AtomicInteger()
        val starts = AtomicInteger()
        val retries = AtomicInteger()
        val cancels = AtomicInteger()
        val newCopies = AtomicInteger()

        override fun restore() {
            restores.incrementAndGet()
            readFailure?.let { throw it }
        }

        override fun preflight(jobId: String): CompletedOutputReceipt {
            preflights.incrementAndGet()
            entered.countDown()
            if (blocked) check(release.await(5, TimeUnit.SECONDS)) { "Gallery UI fixture was not released." }
            preflightFailure?.let { throw it }
            check(jobId == job.id)
            return requireNotNull(job.completedOutput)
        }

        override fun start(jobId: String, canStart: () -> Boolean): GalleryDeliveryRecord {
            check(canStart()) { "Gallery request cancelled before queue." }
            starts.incrementAndGet()
            check(jobId == job.id)
            val saved = record.value
            if (saved?.state == GalleryDeliveryState.SAVED) {
                if (savedCopyMissing) {
                    record.value = saved.copy(state = GalleryDeliveryState.UNAVAILABLE, message = "Saved copy was deleted or changed.")
                    throw IOException("Saved copy was deleted or changed.")
                }
                return saved
            }
            newCopies.incrementAndGet()
            val queued = recordFor(GalleryDeliveryState.QUEUED, "Queued; not published.")
            record.value = queued
            busy.value = true
            return queued
        }

        override fun cancel(ownerOperationId: String): Boolean {
            val saved = record.value ?: return false
            if (saved.operationId != ownerOperationId || !saved.state.active) return false
            cancelOwner = ownerOperationId
            cancels.incrementAndGet()
            record.value = saved.copy(state = GalleryDeliveryState.CANCELLING, message = "Cancellation requested; awaiting cleanup.")
            return true
        }

        override fun retry(ownerOperationId: String, canStart: () -> Boolean): GalleryDeliveryRecord {
            val saved = requireNotNull(record.value)
            check(saved.operationId == ownerOperationId)
            check(canStart()) { "Gallery retry cancelled before queue." }
            retries.incrementAndGet()
            val queued = saved.copy(state = GalleryDeliveryState.QUEUED, message = "Retry queued; not published.")
            record.value = queued
            busy.value = true
            return queued
        }

        fun recordFor(state: GalleryDeliveryState, message: String): GalleryDeliveryRecord {
            val operationId = UUID.randomUUID().toString()
            return GalleryDeliveryRecord(operationId, job.id, requireNotNull(job.completedOutput), state,
                galleryPendingName(operationId), "Long user video name.mp4", message = message)
        }

        fun saved(releaseBusy: Boolean = true) {
            val uri = "content://media/external_primary/video/media/73"
            val receipt = requireNotNull(job.completedOutput)
            val base = record.value ?: recordFor(GalleryDeliveryState.QUEUED, "Queued.")
            record.value = base.copy(state = GalleryDeliveryState.SAVED, rowUri = uri,
                phase = GalleryDeliveryPhase.VERIFIED,
                savedIdentity = GallerySavedIdentity(uri, base.displayName, receipt.byteCount, receipt.sha256),
                message = "Verified and published.")
            if (releaseBusy) busy.value = false
        }
    }

    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < end) {
            if (main(condition)) return
            SystemClock.sleep(20)
        }
        assertTrue("Gallery UI state did not settle.", main(condition))
    }

    private fun <T> main(block: () -> T): T {
        val value = AtomicReference<T>()
        instrumentation.runOnMainSync { value.set(block()) }
        return value.get()
    }

    private fun id() = UUID.randomUUID().toString()
}
