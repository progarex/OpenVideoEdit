package org.libreframe.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

/** UI policy only. The service/chooser integration selector validates actual output and Intent bytes. */
@RunWith(AndroidJUnit4::class)
class CompletedOutputDeliveryWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val scopes = mutableListOf<CoroutineScope>()
    private val controllers = mutableListOf<OutputDeliveryController>()
    private val fakes = mutableListOf<FakeActions>()

    @After fun closeWorkers() {
        fakes.forEach { it.release.countDown() }
        main {
            controllers.forEach { it.cancelPreparation() }
            scopes.forEach { it.cancel() }
        }
    }

    @Test fun legacyCompleteAndActiveExportNeverEnableSharing() {
        val job = completed()
        val actions = FakeActions(job)
        val controller = controller(job, actions)
        await { controller.state.value.canShare }
        main {
            controller.updateJob(job.copy(completedOutput = null), false)
            assertFalse(controller.state.value.canShare)
            assertTrue(controller.state.value.message.contains("Re-export to enable verified sharing"))
            controller.updateJob(job, true)
            assertFalse(controller.state.value.canShare)
            controller.updateJob(job.copy(state = ExportJobState.FAILED, completedOutput = null), false)
            assertFalse(controller.state.value.canShare)
        }
        assertEquals(0, actions.prepares.get())
    }

    @Test fun onlyExplicitTapOpensOnceAndReturningDoesNotClaimDelivery() {
        val job = completed()
        val actions = FakeActions(job).apply { blocked = true }
        val controller = controller(job, actions)
        val launches = AtomicInteger()
        await { controller.state.value.canShare }
        main {
            controller.share({ true }) { assertEquals(Intent.ACTION_CHOOSER, it.action); launches.incrementAndGet() }
            controller.share({ true }) { fail("A second tap cannot launch a concurrent chooser.") }
            assertEquals(OutputDeliveryPhase.PREPARING, controller.state.value.phase)
            assertFalse(controller.state.value.canShare)
        }
        assertTrue(actions.entered.await(5, TimeUnit.SECONDS))
        actions.release.countDown()
        await { controller.state.value.canShare && controller.state.value.phase == OutputDeliveryPhase.CHOOSER_OPENED }
        assertEquals(1, actions.prepares.get())
        assertEquals(1, actions.opened.get())
        assertEquals(1, launches.get())
        assertEquals(ExportJobState.COMPLETE, job.state)
        val saved = main { controller.capture() }
        assertEquals(setOf("jobId", "phase", "message"), saved.keySet())
        val recreated = controller(job, actions)
        main { recreated.restore(saved) }
        await { recreated.state.value.canShare }
        main {
            assertEquals(OutputDeliveryPhase.CHOOSER_OPENED, recreated.state.value.phase)
            assertTrue(recreated.state.value.message.contains("not confirmed"))
        }
        assertEquals(1, launches.get())
        assertEquals(1, actions.prepares.get())
    }

    @Test fun cancellingPreparationWaitsForWorkerCloseAndNeverLaunchesItsLateResult() {
        val job = completed()
        val actions = FakeActions(job).apply { blocked = true }
        val controller = controller(job, actions)
        await { controller.state.value.canShare }
        main { controller.share({ true }) { fail("Cancelled preparation cannot open a chooser.") } }
        assertTrue(actions.entered.await(5, TimeUnit.SECONDS))
        main {
            controller.cancelPreparation()
            assertFalse(controller.state.value.canShare)
            assertTrue(controller.state.value.working)
        }
        actions.release.countDown()
        await { controller.state.value.canShare && !controller.state.value.working }
        main {
            assertEquals(OutputDeliveryPhase.COMPLETE, controller.state.value.phase)
            assertTrue(controller.state.value.message.contains("export is unchanged"))
        }
        assertEquals(0, actions.opened.get())
        assertEquals(0, actions.unavailable.get())
    }

    @Test fun restoredPreparingOrReadyMetadataRequiresANewExplicitTap() {
        val job = completed()
        val receipt = requireNotNull(job.completedOutput)
        val actions = FakeActions(job).apply {
            record = OutputDeliveryRecord(id(), job.id, receipt, OutputDeliveryState.READY, "Prepared only.")
        }
        val controller = controller(job, actions)
        main {
            controller.restore(Bundle().apply {
                putString("jobId", job.id)
                putString("phase", OutputDeliveryPhase.PREPARING.name)
                putString("message", "An old preparation must not resume.")
            })
        }
        await { controller.state.value.canShare }
        main {
            assertEquals(OutputDeliveryPhase.COMPLETE, controller.state.value.phase)
            assertTrue(controller.state.value.message.contains("stopped"))
        }
        assertEquals(0, actions.prepares.get())
        assertEquals(0, actions.opened.get())
    }

    @Test fun staleCurrentJobOrNoLongerAllowedPickerCannotLaunchPreparedOutput() {
        val job = completed()
        val actions = FakeActions(job).apply { blocked = true }
        val controller = controller(job, actions)
        await { controller.state.value.canShare }
        main { controller.share({ true }) { fail("Superseded output cannot open.") } }
        assertTrue(actions.entered.await(5, TimeUnit.SECONDS))
        val next = completed()
        main { controller.updateJob(next, false) }
        actions.release.countDown()
        await { controller.state.value.canShare && controller.state.value.jobId == next.id }
        assertEquals(0, actions.opened.get())

        var allowed = true
        val pickerActions = FakeActions(job).apply { blocked = true }
        val pickerController = controller(job, pickerActions)
        await { pickerController.state.value.canShare }
        main { pickerController.share({ allowed }) { fail("A newer pending picker must block sharing.") } }
        assertTrue(pickerActions.entered.await(5, TimeUnit.SECONDS))
        main { allowed = false }
        pickerActions.release.countDown()
        await { !pickerController.state.value.working }
        assertEquals(0, pickerActions.opened.get())
    }

    @Test fun missingSharingActivityAndUnreadableOutputKeepExportComplete() {
        val job = completed()
        val actions = FakeActions(job)
        val controller = controller(job, actions)
        await { controller.state.value.canShare }
        main { controller.share({ true }) { throw ActivityNotFoundException("No chooser") } }
        await { !controller.state.value.working && controller.state.value.phase == OutputDeliveryPhase.UNAVAILABLE }
        assertEquals(1, actions.unavailable.get())
        assertEquals(0, actions.opened.get())
        assertEquals(ExportJobState.COMPLETE, job.state)

        actions.failure = IOException("Completed output bytes changed")
        main { controller.share({ true }) { fail("Changed output must not launch.") } }
        await { !controller.state.value.working && controller.state.value.message.contains("bytes changed") }
        assertEquals(1, actions.unavailable.get())
        assertEquals(ExportJobState.COMPLETE, job.state)
    }

    @Test fun corruptDeliveryStatusIsExplicitRetryOnlyAndPreservesMetadata() {
        val job = completed()
        val actions = FakeActions(job).apply { loadFailure = IOException("Unsupported output-delivery schema") }
        val controller = controller(job, actions)
        await { controller.state.value.canRetry }
        main {
            assertFalse(controller.state.value.canShare)
            assertTrue(controller.state.value.message.contains("preserved"))
            controller.share({ true }) { fail("Corrupt metadata cannot share.") }
        }
        actions.loadFailure = null
        main { controller.retryReading() }
        await { controller.state.value.canShare }
        assertEquals(0, actions.prepares.get())
        assertNull(actions.record)
    }

    @Test fun trayUsesAccessibleWrappingControlsAndExplicitNonSuccessStatesAt200Percent() {
        main {
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(context.resources.configuration).apply {
                    fontScale = 2f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
                val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_Corto)
                val widget = OutputDeliveryTrayView(themed)
                var taps = 0
                widget.onShare = { taps++ }
                val complete = OutputDeliveryUiState(true, id(), message = "Export is unchanged.", canShare = true)
                widget.bind(complete)
                val share = widget.findViewById<MaterialButton>(R.id.delivery_share)
                val status = widget.findViewById<TextView>(R.id.delivery_status)
                assertTrue(share.minimumHeight >= themed.editorDp(48))
                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, status.accessibilityLiveRegion)
                widget.bind(complete, externallyBusy = true)
                assertFalse(share.isEnabled)
                share.performClick()
                assertEquals(0, taps)
                widget.bind(complete)
                share.performClick()
                assertEquals(1, taps)
                widget.bind(complete.copy(phase = OutputDeliveryPhase.PREPARING, working = true, canShare = false))
                assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.delivery_cancel).visibility)
                widget.bind(complete.copy(phase = OutputDeliveryPhase.UNAVAILABLE, canShare = false, canRetry = true))
                assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.delivery_retry).visibility)
                assertTrue(status.text.contains("Unavailable"))
                widget.measure(View.MeasureSpec.makeMeasureSpec(themed.editorDp(360), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                widget.layout(0, 0, widget.measuredWidth, widget.measuredHeight)
                assertTrue(widget.measuredHeight > 0)
                assertFalse(share.maxLines == 1)
            }
        }
    }

    private fun controller(job: ExportJobRecord, actions: FakeActions): OutputDeliveryController = main {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }
        fakes += actions
        OutputDeliveryController(context, scope, actions).also {
            controllers += it
            it.updateJob(job, false)
            it.retryReading()
        }
    }

    private fun completed(): ExportJobRecord {
        val project = EditProject.create("Delivery UI fixture", "content://delivery-ui/source", "source.mp4", 1_000_000)
        val jobId = id()
        return ExportJobRecord(jobId, ExportApproval(project, 0, 1_000_000, "metadata-fixture", true),
            "content://delivery-ui/output/$jobId", ExportJobState.COMPLETE, "Export complete.",
            completedOutput = CompletedOutputReceipt(jobId, "content://delivery-ui/output/$jobId",
                "video/mp4", 128, "a".repeat(64)))
    }

    private class FakeActions(private val job: ExportJobRecord) : OutputDeliveryActions {
        @Volatile var record: OutputDeliveryRecord? = null
        @Volatile var blocked = false
        @Volatile var failure: Exception? = null
        @Volatile var loadFailure: Exception? = null
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val prepares = AtomicInteger()
        val opened = AtomicInteger()
        val unavailable = AtomicInteger()
        override fun load(): OutputDeliveryRecord? {
            loadFailure?.let { throw it }
            return record
        }
        override fun prepare(jobId: String, operationId: String, isCancelled: () -> Boolean): PreparedOutputShare {
            prepares.incrementAndGet()
            entered.countDown()
            if (blocked) check(release.await(5, TimeUnit.SECONDS)) { "UI fixture release was not acknowledged." }
            if (isCancelled()) throw CancellationException("Cancelled")
            failure?.let { throw it }
            return PreparedOutputShare(requireNotNull(job.completedOutput), operationId).also {
                record = OutputDeliveryRecord(operationId, jobId, it.receipt, OutputDeliveryState.READY, "Prepared.")
            }
        }
        override fun chooserIntent(prepared: PreparedOutputShare) = Intent(Intent.ACTION_CHOOSER)
        override fun markChooserOpened(prepared: PreparedOutputShare): OutputDeliveryRecord {
            opened.incrementAndGet()
            return requireNotNull(record).copy(state = OutputDeliveryState.CHOOSER_OPENED).also { record = it }
        }
        override fun markUnavailable(prepared: PreparedOutputShare, message: String): OutputDeliveryRecord {
            unavailable.incrementAndGet()
            return requireNotNull(record).copy(state = OutputDeliveryState.UNAVAILABLE, message = message).also { record = it }
        }
    }

    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < end) {
            if (main(condition)) return
            SystemClock.sleep(20)
        }
        assertTrue("Delivery UI state did not settle.", main(condition))
    }

    private fun <T> main(block: () -> T): T {
        val value = AtomicReference<T>()
        instrumentation.runOnMainSync { value.set(block()) }
        return value.get()
    }

    private fun id() = UUID.randomUUID().toString()
}
