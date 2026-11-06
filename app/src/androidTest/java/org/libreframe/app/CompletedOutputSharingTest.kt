package org.libreframe.app

import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException

/** Transport/store contracts with synthetic byte proofs; not media-render or provider qualification. */
@RunWith(AndroidJUnit4::class)
class CompletedOutputSharingTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var job: ExportJobRecord
    private lateinit var store: ExportJobStore
    private lateinit var receipt: CompletedOutputReceipt
    private var reads = 0
    private var beforeReadReturns: () -> Unit = {}
    private var readError: Exception? = null
    private lateinit var actualBytes: CompletedOutputBytes
    private lateinit var sharing: CompletedOutputSharing

    @Before
    fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(target.cacheDir, "completed-output-sharing-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(target) { override fun getFilesDir() = root }
        val project = EditProject.create("Receipt metadata", "content://fixture/source", "source.mp4", 1_000_000)
        val approval = ExportApproval(project, 0, 1_000_000, "source-proof-not-an-output-hash", true)
        val jobId = id()
        receipt = CompletedOutputReceipt(jobId, "content://fixture/document/export%2Fone?generation=3",
            "video/mp4", 8192, "a".repeat(64))
        job = ExportJobRecord(jobId, approval, receipt.uri, ExportJobState.COMPLETE, "Export complete.",
            completedOutput = receipt)
        store = ExportJobStore(context)
        save(job)
        actualBytes = CompletedOutputBytes(receipt.byteCount, receipt.sha256)
        sharing = CompletedOutputSharing(context, CompletedOutputReadback { uri, bytes, mp4, cancelled ->
            reads++
            assertEquals(receipt.uri, uri)
            assertEquals(receipt.byteCount, bytes)
            assertTrue(mp4)
            assertFalse(cancelled())
            readError?.let { throw it }
            beforeReadReturns()
            actualBytes
        })
    }

    @After
    fun tearDown() {
        check(root.deleteRecursively())
    }

    @Test
    fun exactReceiptColdRoundTripIsSeparateFromProjectAndJobState() {
        val originalJob = File(root, "export-job.json").readBytes()
        val operation = id()
        val prepared = sharing.prepare(job.id, operation)
        assertEquals(receipt, prepared.receipt)
        assertEquals(operation, prepared.operationId)
        val loaded = CompletedOutputSharing(context).load()!!
        assertEquals(receipt, loaded.receipt)
        assertEquals(operation, loaded.operationId)
        assertEquals(OutputDeliveryState.READY, loaded.state)
        assertArrayEquals(originalJob, File(root, "export-job.json").readBytes())
        assertEquals(setOf("export-job.json", "output-delivery.json"), root.list()!!.toSet())
        assertEquals(1, reads)
    }

    @Test
    fun coldReadyDoesNotReadMediaLaunchChooserOrClaimDelivery() {
        val prepared = sharing.prepare(job.id, id())
        val loaded = CompletedOutputSharing(context, CompletedOutputReadback { _, _, _, _ ->
            fail("Offline delivery restore tried to read media.")
            actualBytes
        }).load()!!
        assertEquals(OutputDeliveryState.READY, loaded.state)
        assertEquals(prepared.receipt, loaded.receipt)
        assertTrue(loaded.message.contains("No chooser"))
        assertTrue(loaded.message.contains("no delivery"))
    }

    @Test
    fun chooserUsesOneExactMp4ReadOnlyStreamWithoutSourcesOrPrivatePaths() {
        val prepared = sharing.prepare(job.id, id())
        val chooser = sharing.chooserIntent(prepared)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("video/mp4", send.type)
        assertNull(send.data)
        @Suppress("DEPRECATION")
        val stream = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(receipt.uri, stream.toString())
        assertEquals(1, send.clipData!!.itemCount)
        assertEquals(1, send.clipData!!.description.mimeTypeCount)
        assertEquals("video/mp4", send.clipData!!.description.getMimeType(0))
        assertEquals(stream, send.clipData!!.getItemAt(0).uri)
        assertEquals(1, chooser.clipData!!.itemCount)
        assertEquals(stream, chooser.clipData!!.getItemAt(0).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, chooser.flags)
        assertEquals(setOf(Intent.EXTRA_STREAM), send.extras!!.keySet())
        assertFalse(send.toUri(0).contains(job.approval.project.sourceUri))
        assertFalse(send.toUri(0).contains(root.absolutePath))
        assertEquals(OutputDeliveryState.READY, sharing.load()!!.state)
        assertEquals(ExportJobState.COMPLETE, store.load().record!!.state)
    }

    @Test
    fun openedIsOnlyAnExplicitAcknowledgementNotAnUploadOrCompletionResult() {
        val prepared = sharing.prepare(job.id, id())
        sharing.chooserIntent(prepared)
        assertEquals(OutputDeliveryState.READY, sharing.load()!!.state)
        val opened = sharing.markChooserOpened(prepared)
        assertEquals(OutputDeliveryState.CHOOSER_OPENED, opened.state)
        assertTrue(opened.message.contains("not confirmed"))
        assertEquals(opened, CompletedOutputSharing(context).load())
        assertEquals(receipt, store.load().record!!.completedOutput)
    }

    @Test
    fun noTargetOrLaunchFailureIsUnavailableAndRetryPreservesExactIdentity() {
        val prepared = sharing.prepare(job.id, id())
        val unavailable = sharing.markUnavailable(prepared, "No Android chooser target is available.")
        assertEquals(OutputDeliveryState.UNAVAILABLE, unavailable.state)
        rejected { sharing.chooserIntent(prepared) }
        rejected { sharing.markChooserOpened(prepared) }
        val retry = sharing.prepare(unavailable.jobId, unavailable.operationId)
        assertEquals(prepared, retry)
        assertEquals(OutputDeliveryState.READY, sharing.load()!!.state)
        assertEquals(2, reads)
    }

    @Test
    fun changedSameLengthBytesCannotShareOrReuseCachedSuccess() {
        sharing.prepare(job.id, id())
        actualBytes = actualBytes.copy(sha256 = "b".repeat(64))
        rejected { sharing.prepare(job.id, id()) }
        assertEquals(OutputDeliveryState.UNAVAILABLE, sharing.load()!!.state)
        assertEquals(receipt, sharing.load()!!.receipt)
        assertEquals(receipt, store.load().record!!.completedOutput)
        assertEquals(2, reads)
    }

    @Test
    fun truncatedOrGrownOutputCannotBePrepared() {
        for (size in listOf(0L, receipt.byteCount - 1, receipt.byteCount + 1)) {
            actualBytes = actualBytes.copy(byteCount = size)
            rejected { sharing.prepare(job.id, id()) }
            assertEquals(OutputDeliveryState.UNAVAILABLE, sharing.load()!!.state)
        }
    }

    @Test
    fun revokedOrUnreadableOutputIsExplicitlyUnavailableWithoutGrantFallback() {
        for (error in listOf(SecurityException("Read grant revoked."), IOException("Provider unavailable offline."))) {
            readError = error
            rejected { sharing.prepare(job.id, id()) }
            assertEquals(OutputDeliveryState.UNAVAILABLE, sharing.load()!!.state)
            assertTrue(sharing.load()!!.message.contains("read access"))
            assertEquals(receipt, store.load().record!!.completedOutput)
        }
    }

    @Test
    fun providerMimeMismatchCannotFallbackToAnExtensionOrCachedMp4Receipt() {
        val mismatched = CompletedOutputSharing(context, CompletedOutputReadback { _, _, requireMp4, _ ->
            assertTrue(requireMp4)
            throw IOException("Provider MIME is application/octet-stream, not video/mp4.")
        })
        rejected { mismatched.prepare(job.id, id()) }
        assertEquals(OutputDeliveryState.UNAVAILABLE, mismatched.load()!!.state)
        assertTrue(mismatched.load()!!.message.contains("MIME"))
        assertEquals(receipt, store.load().record!!.completedOutput)
    }

    @Test
    fun staleJobAndEveryNonCompleteStateAreRejectedBeforeAnyOutputRead() {
        rejected { sharing.prepare(id(), id()) }
        for (state in ExportJobState.entries.filter { it != ExportJobState.COMPLETE }) {
            save(job.copy(state = state, completedOutput = null))
            rejected { sharing.prepare(job.id, id()) }
        }
        assertEquals(0, reads)
        assertNull(sharing.load())
    }

    @Test
    fun supersededJobDuringWholeReadCannotBecomeReady() {
        beforeReadReturns = {
            val nextId = id()
            save(job.copy(id = nextId, completedOutput = receipt.copy(jobId = nextId)))
        }
        rejected { sharing.prepare(job.id, id()) }
        assertEquals(1, reads)
        assertNull(sharing.load())
    }

    @Test
    fun receiptReplacedDuringReadCannotBecomeReady() {
        beforeReadReturns = { save(job.copy(completedOutput = receipt.copy(sha256 = "b".repeat(64)))) }
        rejected { sharing.prepare(job.id, id()) }
        assertNull(sharing.load())
    }

    @Test
    fun supersededPreparedOperationCannotLaunchOrAcknowledgeAnotherOperation() {
        val first = sharing.prepare(job.id, id())
        val next = sharing.prepare(job.id, id())
        rejected { sharing.chooserIntent(first) }
        rejected { sharing.markChooserOpened(first) }
        assertEquals(next.operationId, sharing.load()!!.operationId)
        val newId = id()
        save(job.copy(id = newId, completedOutput = receipt.copy(jobId = newId)))
        rejected { sharing.chooserIntent(next) }
    }

    @Test
    fun cancellationBeforeOrAfterReadNeverPersistsNewPreparedSuccess() {
        try {
            sharing.prepare(job.id, id()) { true }
            fail("Cancelled sharing was prepared.")
        } catch (_: CancellationException) {
        }
        assertEquals(0, reads)
        var cancelled = false
        beforeReadReturns = { cancelled = true }
        try {
            sharing.prepare(job.id, id()) { cancelled }
            fail("Cancellation after read was ignored.")
        } catch (_: CancellationException) {
        }
        assertEquals(1, reads)
        assertNull(sharing.load())
    }

    @Test
    fun completedReceiptMustBindExactJobDestinationAndNeverOriginalSource() {
        rejected { job.copy(id = id()) }
        rejected { job.copy(destination = "content://fixture/different") }
        rejected { job.copy(destination = job.approval.project.sourceUri,
            completedOutput = receipt.copy(uri = job.approval.project.sourceUri)) }
        for (state in ExportJobState.entries.filter { it != ExportJobState.COMPLETE }) {
            rejected { job.copy(state = state) }
        }
    }

    @Test
    fun legacyOneThroughFourStayMetadataReopenableAndMigrateByteExactlyToFiveWithoutReceipt() {
        val file = File(root, "export-job.json")
        for (version in 1..4) {
            val json = JSONObject(file.readText()).put("schemaVersion", version)
            val record = json.getJSONObject("record")
            record.remove("completedOutput")
            if (version < 3) { record.remove("mode"); record.remove("workspace") }
            if (version == 1) record.remove("ownedDestinationFlags")
            val original = (" \n" + json.toString(2) + "\n").toByteArray()
            file.writeBytes(original)
            val loaded = store.load()
            assertEquals(ExportJobState.COMPLETE, loaded.record!!.state)
            assertNull(loaded.record.completedOutput)
            rejected { sharing.prepare(job.id, id()) }
            assertArrayEquals(original, file.readBytes())
            store.save(loaded)
            assertEquals(5L, JSONObject(file.readText()).longValue("schemaVersion"))
            assertArrayEquals(original, File(root, "export-job.json.v$version").readBytes())
            assertNull(store.load().record!!.completedOutput)
            save(job)
        }
        assertEquals(0, reads)
    }

    @Test
    fun corruptNewerAndMalformedReceiptJobFilesAreNeverOverwrittenByLoadOrSave() {
        val file = File(root, "export-job.json")
        val good = file.readText()
        val invalidReceipt = JSONObject(good).apply {
            getJSONObject("record").getJSONObject("completedOutput").put("byteCount", "8192")
        }.toString()
        for (text in listOf("{broken", """{"schemaVersion":999}""", invalidReceipt)) {
            val original = text.toByteArray()
            file.writeBytes(original)
            rejected { store.load() }
            rejected { store.save(ExportJobSnapshot(job, setOf(job.destination))) }
            rejected { sharing.prepare(job.id, id()) }
            assertArrayEquals(original, file.readBytes())
        }
        assertEquals(0, reads)
    }

    @Test
    fun corruptUnknownAndNewerDeliveryMetadataIsPreservedWithoutMediaAccess() {
        val file = File(root, "output-delivery.json")
        sharing.prepare(job.id, id())
        val good = file.readText()
        val unknown = JSONObject(good).put("future", true).toString()
        for (text in listOf("{broken", """{"schemaVersion":2,"record":{}}""", unknown)) {
            file.writeText(text)
            rejected { sharing.load() }
            rejected { sharing.prepare(job.id, id()) }
            assertEquals(text, file.readText())
        }
        assertEquals(1, reads)
    }

    @Test
    fun deliveryOperationCannotChangeJobOrReceiptSnapshot() {
        val prepared = sharing.prepare(job.id, id())
        val current = sharing.load()!!
        rejected { AtomicDeliveryStore(context).save(current.copy(receipt = receipt.copy(sha256 = "b".repeat(64)))) }
        rejected { sharing.markChooserOpened(prepared.copy(receipt = receipt.copy(uri = "content://fixture/other"))) }
        assertEquals(current, sharing.load())
    }

    @Test
    fun backupOnlyDeliveryRecoversReadyReceiptWithoutSendingAnything() {
        sharing.prepare(job.id, id())
        val current = sharing.load()
        val file = File(root, "output-delivery.json")
        check(file.renameTo(File(root, "output-delivery.json.bak")))
        assertEquals(current, CompletedOutputSharing(context).load())
        assertEquals(OutputDeliveryState.READY, sharing.load()!!.state)
        assertTrue(file.exists())
        assertEquals(1, reads)
    }

    private fun save(value: ExportJobRecord) =
        store.save(ExportJobSnapshot(value, setOf(value.destination)))

    private fun id() = UUID.randomUUID().toString()

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("Unsafe or unavailable completed-output sharing was accepted.")
        } catch (_: Exception) {
        }
    }
}
