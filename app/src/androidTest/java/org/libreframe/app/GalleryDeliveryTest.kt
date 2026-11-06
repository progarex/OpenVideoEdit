package org.libreframe.app

import android.content.ContentValues
import android.content.ContextWrapper
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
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

/** Real owned MediaStore transport using the short native fixture; not a process-kill qualification. */
@RunWith(AndroidJUnit4::class)
class GalleryDeliveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var backend: AndroidGalleryMediaStore
    private lateinit var job: ExportJobRecord
    private lateinit var receipt: CompletedOutputReceipt
    private lateinit var jobs: GalleryDeliveryJobs
    private val rows = linkedSetOf<String>()
    private val allowedNames = mutableSetOf<String>()
    private var insertions = 0
    private var copies = 0
    private var publications = 0
    private var refuseDelete = false
    private var failPublishedVerify = false
    private var throwAfterPublish = false
    private var duringCopy: () -> Unit = {}

    @Before
    fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(target.filesDir, "gallery-delivery-test-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(target) { override fun getFilesDir() = root }
        backend = AndroidGalleryMediaStore(context)
        val sourceName = "corto-gallery-test-source-${id()}.mp4"
        allowedNames.add(sourceName)
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val source = context.contentResolver.insert(collection, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, sourceName)
            put(MediaStore.Video.Media.RELATIVE_PATH, AndroidGalleryMediaStore.RELATIVE_PATH)
            put(MediaStore.Video.Media.MIME_TYPE, CompletedOutputReceipt.MP4_MIME)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        })!!
        rows.add(source.toString())
        val nativeFixture = MediaFixtures.grant("corpus-short-two-frame.mp4")
        val nativeBytes = context.contentResolver.openInputStream(nativeFixture)!!.use { it.readBytes() }
        // A legal trailing free box lets the hash-change case alter padding without corrupting MP4.
        val bytes = nativeBytes + byteArrayOf(0, 0, 0, 12, 102, 114, 101, 101, 0, 0, 0, 0)
        val pfd = context.contentResolver.openFileDescriptor(source, "rw")!!
        ParcelFileDescriptor.AutoCloseOutputStream(pfd).use {
            it.write(bytes)
            it.flush()
            it.fd.sync()
        }
        assertEquals(1, context.contentResolver.update(source, ContentValues().apply {
            put(MediaStore.Video.Media.IS_PENDING, 0)
        }, null, null))
        val proof = AndroidCompletedOutputReadback(context).read(source.toString(), bytes.size.toLong(), true) { false }
        val project = EditProject.create("Gallery transport fixture", "content://fixture/protected-original",
            "original.mp4", 1_000_000)
        val approval = ExportApproval(project, 0, 1_000_000, "source-proof-not-an-output-hash", true)
        val jobId = id()
        receipt = CompletedOutputReceipt(jobId, source.toString(), "video/mp4", proof.byteCount, proof.sha256)
        job = ExportJobRecord(jobId, approval, receipt.uri, ExportJobState.COMPLETE, "Verified completed fixture.",
            completedOutput = receipt)
        saveJob(job)
        jobs = newJobs()
    }

    @After
    fun tearDown() {
        // Only explicit row IDs created by this fixture, with exact owned names, are removed.
        rows.forEach { uri ->
            val row = backend.query(uri)
            if (row != null) {
                assertEquals(context.packageName, row.owner)
                assertEquals(AndroidGalleryMediaStore.RELATIVE_PATH, row.relativePath)
                assertTrue("Unexpected fixture row name: ${row.displayName}", row.displayName in allowedNames)
                assertEquals(1, context.contentResolver.delete(Uri.parse(uri), null, null))
                assertNull(backend.query(uri))
            }
        }
        check(root.deleteRecursively())
    }

    @Test
    fun realPendingCopyPublishesExactHashAndRepeatedSaveReusesSameRowWithoutInsert() {
        val originalJob = File(root, "export-job.json").readBytes()
        val queued = start()
        assertEquals(GalleryDeliveryState.QUEUED, queued.state)
        assertNull(queued.rowUri)
        assertEquals(0, insertions)
        jobs.execute(queued.operationId)
        val saved = jobs.record.value!!
        assertEquals(saved.message, GalleryDeliveryState.SAVED, saved.state)
        assertEquals(GalleryDeliveryPhase.VERIFIED, saved.phase)
        assertFalse(jobs.isBusy)
        assertFalse(jobs.busy.value)
        val row = backend.query(saved.rowUri!!)!!
        assertFalse(row.isPending)
        assertEquals(context.packageName, row.owner)
        assertEquals(saved.displayName, row.displayName)
        assertEquals(receipt.byteCount, row.byteCount)
        assertEquals(receipt.sha256, saved.savedIdentity!!.sha256)
        assertEquals(saved, jobs.start(job.id))
        assertEquals(1, insertions)
        assertEquals(1, copies)
        assertEquals(1, publications)
        assertArrayEquals(originalJob, File(root, "export-job.json").readBytes())
        assertFalse(File(root, "output-delivery.json").exists())
        assertSourceUnchanged()
    }

    @Test
    fun anotherCompletedJobWithSameNameCreatesFreshRowWithoutOverwritingExistingVideo() {
        val name = "corto-gallery-test-collision-${id()}.mp4"
        allowedNames.add(name)
        val firstQueued = jobs.start(job.id, name)
        jobs.execute(firstQueued.operationId)
        val first = jobs.record.value!!
        assertEquals(first.message, GalleryDeliveryState.SAVED, first.state)
        val firstIdentity = backend.verify(first, false) { false }
        val firstRow = backend.query(first.rowUri!!)!!
        val nextId = id()
        val nextReceipt = receipt.copy(jobId = nextId)
        saveJob(job.copy(id = nextId, completedOutput = nextReceipt))

        val nextQueued = jobs.start(nextId, name)
        jobs.execute(nextQueued.operationId)
        val next = jobs.record.value!!
        next.rowUri?.let(backend::query)?.let { allowedNames.add(it.displayName) }
        assertEquals(next.message, GalleryDeliveryState.SAVED, next.state)
        assertNotEquals(first.operationId, next.operationId)
        assertNotEquals(first.rowUri, next.rowUri)
        assertNotEquals(firstIdentity.displayName, next.savedIdentity!!.displayName)
        assertEquals(firstRow, backend.query(first.rowUri))
        assertEquals(firstIdentity, backend.verify(first, false) { false })
        assertEquals(receipt.sha256, next.savedIdentity.sha256)
        assertEquals(next, jobs.start(nextId))
        assertEquals(2, insertions)
        assertEquals(2, copies)
        assertEquals(2, publications)
        assertSourceUnchanged()
    }

    @Test
    fun coldQueuedMetadataNeverInsertsCopiesOrPublishesAndBecomesInterrupted() {
        val queued = start()
        val cold = newJobs()
        assertEquals(GalleryDeliveryState.INTERRUPTED, cold.record.value!!.state)
        assertEquals(queued.operationId, cold.record.value!!.operationId)
        assertFalse(cold.isBusy)
        cold.restore()
        assertEquals(0, insertions)
        assertEquals(0, copies)
        assertEquals(0, publications)
        assertSourceUnchanged()
    }

    @Test
    fun insertionToJournalWindowFindsOnlyExactPendingTokenAndNeverAutoCopies() {
        val queued = start()
        val ours = insertOwned(queued)
        val other = freshRecord()
        val unrelated = insertOwned(other)
        val cold = newJobs()
        assertNull(cold.record.value!!.rowUri)
        cold.restore()
        val recovered = cold.record.value!!
        assertEquals(ours, recovered.rowUri)
        assertEquals(GalleryDeliveryState.INTERRUPTED, recovered.state)
        assertTrue(backend.query(ours)!!.isPending)
        assertTrue(backend.query(unrelated)!!.isPending)
        assertEquals(0, copies)
        assertEquals(0, publications)
    }

    @Test
    fun verifiedPublishedColdMarkerReconcilesSavedWithoutCopyPublishOrInsert() {
        val verified = seedVerified()
        backend.publish(verified)
        val cold = newJobs()
        assertEquals(GalleryDeliveryState.INTERRUPTED, cold.record.value!!.state)
        cold.restore()
        assertEquals(cold.recoveryError ?: cold.record.value!!.message,
            GalleryDeliveryState.SAVED, cold.record.value!!.state)
        assertEquals(verified.rowUri, cold.record.value!!.savedIdentity!!.uri)
        assertEquals(0, insertions)
        assertEquals(0, copies)
        assertEquals(0, publications)
        assertSourceUnchanged()
    }

    @Test
    fun verifiedButPendingColdMarkerIsInterruptedAndNeverAutomaticallyPublished() {
        val verified = seedVerified()
        val cold = newJobs()
        cold.restore()
        assertEquals(GalleryDeliveryState.INTERRUPTED, cold.record.value!!.state)
        assertEquals(GalleryDeliveryPhase.VERIFIED, cold.record.value!!.phase)
        assertTrue(backend.query(verified.rowUri!!)!!.isPending)
        assertEquals(0, copies)
        assertEquals(0, publications)
    }

    @Test
    fun cancellationAcknowledgesOnlyAfterWorkerStopsAndDeletesOnlyOwnedPendingRow() {
        val queued = start()
        val unrelated = insertOwned(freshRecord())
        duringCopy = {
            assertTrue(jobs.cancel(queued.operationId))
            assertEquals(GalleryDeliveryState.CANCELLING, jobs.record.value!!.state)
            assertTrue(jobs.isBusy)
            assertTrue(backend.query(jobs.record.value!!.rowUri!!)!!.isPending)
        }
        jobs.execute(queued.operationId)
        val cancelled = jobs.record.value!!
        assertEquals(GalleryDeliveryState.CANCELLED, cancelled.state)
        assertEquals(GalleryDeliveryPhase.CLEANED, cancelled.phase)
        assertFalse(jobs.isBusy)
        assertNull(backend.query(cancelled.rowUri!!))
        assertNotNull(backend.query(unrelated))
        assertEquals(0, publications)
        assertSourceUnchanged()
    }

    @Test
    fun deleteRefusalRetainsExactSurvivorAndRetryCleansBeforeCreatingFreshOperation() {
        val queued = start()
        refuseDelete = true
        duringCopy = { jobs.cancel(queued.operationId) }
        jobs.execute(queued.operationId)
        val failed = jobs.record.value!!
        assertEquals(GalleryDeliveryState.CLEANUP_REQUIRED, failed.state)
        assertTrue(failed.message.contains(failed.rowUri!!))
        assertTrue(backend.query(failed.rowUri)!!.isPending)
        rejected { jobs.start(job.id) }
        rejected { jobs.retry(failed.operationId) }
        assertEquals(1, insertions)
        refuseDelete = false
        duringCopy = {}
        val retry = jobs.retry(failed.operationId)
        assertNotEquals(failed.operationId, retry.operationId)
        assertNotEquals(failed.pendingDisplayName, retry.pendingDisplayName)
        assertNull(backend.query(failed.rowUri))
        assertEquals(GalleryDeliveryState.QUEUED, retry.state)
        jobs.execute(retry.operationId)
        assertEquals(jobs.record.value!!.message, GalleryDeliveryState.SAVED, jobs.record.value!!.state)
        assertEquals(2, insertions)
        assertSourceUnchanged()
    }

    @Test
    fun providerThrowsAfterPublicationReconcilesExactPublishedHashInsteadOfDeletingOrDuplicating() {
        throwAfterPublish = true
        val queued = start()
        jobs.execute(queued.operationId)
        assertEquals(jobs.record.value!!.message, GalleryDeliveryState.SAVED, jobs.record.value!!.state)
        assertFalse(backend.query(jobs.record.value!!.rowUri!!)!!.isPending)
        assertEquals(1, insertions)
        assertEquals(1, publications)
        assertSourceUnchanged()
    }

    @Test
    fun publishedVerificationFailureNeverDeletesPublishedRowAndCannotSilentlyDuplicate() {
        failPublishedVerify = true
        val queued = start()
        jobs.execute(queued.operationId)
        val failed = jobs.record.value!!
        assertEquals(failed.message, GalleryDeliveryState.CLEANUP_REQUIRED, failed.state)
        assertFalse(backend.query(failed.rowUri!!)!!.isPending)
        rejected { jobs.retry(failed.operationId) }
        rejected { jobs.start(job.id) }
        assertNotNull(backend.query(failed.rowUri))
        assertEquals(1, insertions)
        assertSourceUnchanged()
    }

    @Test
    fun missingSavedRowBecomesUnavailableAndDoesNotCreateAnAutomaticReplacement() {
        val queued = start()
        jobs.execute(queued.operationId)
        val saved = jobs.record.value!!
        assertEquals(saved.message, GalleryDeliveryState.SAVED, saved.state)
        assertEquals(1, context.contentResolver.delete(Uri.parse(saved.rowUri), null, null))
        rejected { jobs.start(job.id) }
        assertEquals(GalleryDeliveryState.UNAVAILABLE, jobs.record.value!!.state)
        assertEquals(saved.savedIdentity, jobs.record.value!!.savedIdentity)
        rejected { jobs.retry(saved.operationId) }
        rejected { jobs.start(job.id) }
        assertEquals(1, insertions)
        assertSourceUnchanged()
    }

    @Test
    fun changedSameLengthSavedBytesBecomeUnavailableWithoutDuplicateOrDeletion() {
        val queued = start()
        jobs.execute(queued.operationId)
        val saved = jobs.record.value!!
        assertEquals(saved.message, GalleryDeliveryState.SAVED, saved.state)
        context.contentResolver.openFileDescriptor(Uri.parse(saved.rowUri), "rw")!!.use { pfd ->
            android.system.Os.pwrite(pfd.fileDescriptor, byteArrayOf(99), 0, 1, receipt.byteCount - 1)
            android.system.Os.fsync(pfd.fileDescriptor)
        }
        rejected { jobs.start(job.id) }
        assertEquals(GalleryDeliveryState.UNAVAILABLE, jobs.record.value!!.state)
        assertEquals(saved.savedIdentity, jobs.record.value!!.savedIdentity)
        assertNotNull(backend.query(saved.rowUri!!))
        assertEquals(receipt.byteCount, backend.query(saved.rowUri)!!.byteCount)
        assertEquals(1, insertions)
        assertSourceUnchanged()
    }

    @Test
    fun changedSourceHashIsRejectedBeforeInsertWithoutChangingSourceOrJob() {
        val changedReceipt = receipt.copy(sha256 = "f".repeat(64))
        saveJob(job.copy(completedOutput = changedReceipt))
        val queued = start()
        jobs.execute(queued.operationId)
        assertEquals(GalleryDeliveryState.FAILED, jobs.record.value!!.state)
        assertNull(jobs.record.value!!.rowUri)
        assertEquals(0, insertions)
        assertEquals(changedReceipt, ExportJobStore(context).load().record!!.completedOutput)
        assertSourceUnchanged()
    }

    @Test
    fun changedSourceMimeIsRejectedBeforeAnyPendingInsert() {
        val source = Uri.parse(receipt.uri)
        val originalName = backend.query(receipt.uri)!!.displayName
        val changedName = originalName.removeSuffix(".mp4") + ".webm"
        allowedNames.add(changedName)
        try {
            // Protected metadata becomes writable only after the row is already pending.
            assertEquals(1, context.contentResolver.update(source, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }, null, null))
            assertTrue(backend.query(receipt.uri)!!.isPending)
            assertEquals(1, context.contentResolver.update(source, ContentValues().apply {
                put(MediaStore.Video.Media.MIME_TYPE, "video/webm")
                put(MediaStore.Video.Media.DISPLAY_NAME, changedName)
            }, null, null))
            assertEquals("The fixture must expose the mismatching type before exercising gallery admission.",
                "video/webm", context.contentResolver.getType(source))
            assertEquals(changedName, backend.query(receipt.uri)!!.displayName)
            val queued = start()
            jobs.execute(queued.operationId)
            val failed = jobs.record.value!!
            assertEquals(failed.message, GalleryDeliveryState.FAILED, failed.state)
            assertTrue(failed.message, failed.message.contains("no longer identifies video/mp4"))
            assertNull(failed.rowUri)
            assertEquals(0, insertions)
        } finally {
            assertEquals(1, context.contentResolver.update(source, ContentValues().apply {
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.DISPLAY_NAME, originalName)
            }, null, null))
            assertEquals(1, context.contentResolver.update(source, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }, null, null))
        }
        assertSourceUnchanged()
    }

    @Test
    fun supersededSourceJobBeforePublishCannotPublishAndCleansOnlyPendingDestination() {
        duringCopy = {
            val nextId = id()
            saveJob(job.copy(id = nextId, completedOutput = receipt.copy(jobId = nextId)))
        }
        val queued = start()
        jobs.execute(queued.operationId)
        assertEquals(GalleryDeliveryState.FAILED, jobs.record.value!!.state)
        assertEquals(0, publications)
        assertNull(backend.query(jobs.record.value!!.rowUri!!))
        assertSourceUnchanged()
    }

    @Test
    fun corruptUnknownNewerOrIncompleteGalleryRecordsArePreservedWithoutDestructiveQueries() {
        start()
        val file = File(root, "gallery-delivery.json")
        val good = file.readText()
        val missing = JSONObject(good).apply { getJSONObject("record").remove("rowUri") }.toString()
        val unknown = JSONObject(good).put("future", true).toString()
        for (text in listOf("{broken", """{"schemaVersion":2,"record":{}}""", missing, unknown)) {
            file.writeText(text)
            val cold = newJobs()
            assertNotNull(cold.recoveryError)
            cold.restore()
            rejected { cold.start(job.id) }
            assertEquals(text, file.readText())
        }
        assertEquals(0, insertions)
        assertEquals(0, copies)
        assertEquals(0, publications)
        assertSourceUnchanged()
    }

    @Test
    fun staleOwnerCancelAndCancelledPrequeueGuardCannotAdmitOrCancelAnotherOperation() {
        rejected { jobs.start(job.id, "guard.mp4") { false } }
        assertNull(jobs.record.value)
        assertFalse(File(root, "gallery-delivery.json").exists())
        val queued = start()
        assertFalse(jobs.cancel(id()))
        assertTrue(jobs.cancel(queued.operationId))
        assertEquals(GalleryDeliveryState.CANCELLED, jobs.record.value!!.state)
        assertFalse(jobs.isBusy)
        assertEquals(0, insertions)
        rejected { jobs.execute(queued.operationId) }
        assertSourceUnchanged()
    }

    @Test
    fun readonlyPreflightRejectsLegacyNonCompleteAndWrongJobWithoutHashSynthesis() {
        val original = File(root, "export-job.json").readBytes()
        assertEquals(receipt, jobs.preflight(job.id))
        assertArrayEquals(original, File(root, "export-job.json").readBytes())
        rejected { jobs.preflight(id()) }
        saveJob(job.copy(completedOutput = null))
        rejected { jobs.preflight(job.id) }
        for (state in ExportJobState.entries.filter { it != ExportJobState.COMPLETE }) {
            saveJob(job.copy(state = state, completedOutput = null))
            rejected { jobs.preflight(job.id) }
        }
        assertEquals(0, insertions)
        assertNull(jobs.record.value)
        assertSourceUnchanged()
    }

    @Test
    fun durableQueuedGalleryOperationExcludesNewExportAdmissionWithoutRewritingCompletedJob() {
        val destination = insertOwned(freshRecord())
        val originalJob = File(root, "export-job.json").readBytes()
        val queued = start()
        val exports = ExportJobs(context)
        try {
            exports.submit(job.approval, Uri.parse(destination))
            fail("A new export superseded an active service-owned gallery copy.")
        } catch (error: IllegalStateException) {
            assertTrue(error.message!!.contains("service-owned gallery"))
        }
        assertArrayEquals(originalJob, File(root, "export-job.json").readBytes())
        assertEquals(queued, jobs.record.value)
        jobs.cancel(queued.operationId)
        assertSourceUnchanged()
    }

    @Test
    fun pendingCatalogCannotHideAnActualDescriptorSizeMismatch() {
        val prepared = freshRecord()
        val uri = insertOwned(prepared)
        val copying = prepared.copy(state = GalleryDeliveryState.RUNNING, rowUri = uri,
            phase = GalleryDeliveryPhase.COPYING)
        backend.copy(copying) { false }
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "rw")!!.use { pfd ->
            android.system.Os.ftruncate(pfd.fileDescriptor, receipt.byteCount - 1)
            android.system.Os.fsync(pfd.fileDescriptor)
        }
        rejected { backend.verify(copying, true) { false } }
        assertTrue(backend.query(uri)!!.isPending)
        assertEquals(0, publications)
        assertSourceUnchanged()
    }

    private fun start(): GalleryDeliveryRecord {
        val name = "corto-gallery-test-copy-${id()}.mp4"
        allowedNames.add(name)
        return jobs.start(job.id, name).also { allowedNames.add(it.pendingDisplayName) }
    }

    private fun freshRecord(): GalleryDeliveryRecord {
        val operation = id()
        return GalleryDeliveryRecord(operation, job.id, receipt, GalleryDeliveryState.QUEUED,
            galleryPendingName(operation), "corto-gallery-test-unrelated-${id()}.mp4", message = "Fixture pending row.")
    }

    private fun insertOwned(record: GalleryDeliveryRecord): String {
        allowedNames.add(record.pendingDisplayName)
        allowedNames.add(record.displayName)
        return backend.insert(record).also(rows::add)
    }

    private fun seedVerified(): GalleryDeliveryRecord {
        val queued = freshRecord()
        GalleryDeliveryStore(context).save(queued)
        val uri = insertOwned(queued)
        val copying = queued.copy(state = GalleryDeliveryState.RUNNING, rowUri = uri,
            phase = GalleryDeliveryPhase.COPYING)
        GalleryDeliveryStore(context).save(copying)
        backend.copy(copying) { false }
        backend.verify(copying, true) { false }
        return copying.copy(phase = GalleryDeliveryPhase.VERIFIED).also { GalleryDeliveryStore(context).save(it) }
    }

    private fun newJobs(): GalleryDeliveryJobs {
        val fixture = object : GalleryMediaBackend by backend {
            override fun insert(record: GalleryDeliveryRecord): String {
                insertions++
                return insertOwned(record)
            }
            override fun copy(record: GalleryDeliveryRecord, isCancelled: () -> Boolean) {
                copies++
                backend.copy(record, isCancelled)
                duringCopy()
            }
            override fun publish(record: GalleryDeliveryRecord) {
                publications++
                backend.publish(record)
                if (throwAfterPublish) throw IOException("Fixture: committed publication then lost acknowledgement.")
            }
            override fun verify(
                record: GalleryDeliveryRecord, pending: Boolean, isCancelled: () -> Boolean,
            ): GallerySavedIdentity {
                if (!pending && failPublishedVerify) throw IOException("Fixture: published readback refused.")
                return backend.verify(record, pending, isCancelled)
            }
            override fun deletePending(record: GalleryDeliveryRecord) {
                if (refuseDelete) throw IOException("Fixture: exact pending deletion refused: ${record.rowUri}")
                backend.deletePending(record)
            }
        }
        return GalleryDeliveryJobs(context, fixture, launchService = { operation ->
            val saved = GalleryDeliveryStore(context).load()!!
            assertEquals(operation, saved.operationId)
            assertEquals(GalleryDeliveryState.QUEUED, saved.state)
            assertNull(saved.rowUri)
            allowedNames.add(saved.pendingDisplayName)
            allowedNames.add(saved.displayName)
        })
    }

    private fun saveJob(record: ExportJobRecord) =
        ExportJobStore(context).save(ExportJobSnapshot(record, setOf(record.destination)))

    private fun assertSourceUnchanged() {
        val bytes = AndroidCompletedOutputReadback(context).read(receipt.uri, receipt.byteCount, true) { false }
        assertEquals(receipt.sha256, bytes.sha256)
        assertFalse(backend.query(receipt.uri)!!.isPending)
    }

    private fun id() = UUID.randomUUID().toString()

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("Unsafe gallery operation was accepted.")
        } catch (_: Exception) {
        }
    }
}
