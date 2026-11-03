package org.libreframe.app

import android.app.Application
import android.content.ContentResolver
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MediaRecoveryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var store: ProjectStore
    private lateinit var media: ProjectMedia
    private lateinit var app: Application

    @Before
    fun setUp() {
        root = File(context.cacheDir, "media-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
        }
        app = object : Application() {
            override fun getFilesDir() = root
            override fun getContentResolver(): ContentResolver = context.contentResolver
        }
        store = ProjectStore(isolated)
        media = ProjectMedia(store, MediaAccess(context))
    }

    @After
    fun tearDown() {
        context.contentResolver.persistedUriPermissions.filter { it.uri.authority == "org.libreframe.app.test.media" }
            .forEach { media.access.releaseRead(it.uri) }
        root.deleteRecursively()
    }

    @Test
    fun realVideoImportHasDurableAccessAndValidatedMetadata() {
        val uri = MediaFixtures.grant("long.mp4")
        val source = media.select(uri, MediaFixtures.flags)
        assertTrue(source.durationUs > 1_000_000L)
        assertTrue(requireNotNull(source.sizeBytes) > 0)
        val project = media.import(source)
        assertTrue(media.access.hasReadGrant(uri))
        assertEquals(source, media.access.preflight(project))
        assertEquals(project, store.get(project.id))
    }

    @Test
    fun revokedReadAccessIsExplicitAndKeepsDraft() {
        val uri = MediaFixtures.grant("long.mp4")
        val project = media.import(media.select(uri, MediaFixtures.flags))
        media.access.releaseRead(uri)
        expectFailure("missing or revoked") { media.access.preflight(project) }
        assertEquals(project, store.get(project.id))
    }

    @Test
    fun relinkingRevokedSameUriRestoresAccessAndPreservesExactTrim() {
        val owner = EditorViewModel(app)
        val uri = MediaFixtures.grant("long.mp4")
        val imported = owner.importSource(uri, MediaFixtures.flags)
        val original = imported.withTrim(100_123, 1_500_456)
        store.commitFixture(original)
        media.access.releaseRead(uri)
        owner.prepareRelink(original.id, MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        assertEquals(original, store.get(original.id))
        val reviewed = owner.refreshRelink()
        val expectedRevision = requireNotNull(store.readEditState(original.id)).revision
        val (updated, cleanup) = owner.confirmRelink(original, reviewed, expectedRevision)
        assertEquals(original.id, updated.id)
        assertEquals(original.trimStartUs, updated.trimStartUs)
        assertEquals(original.trimEndUs, updated.trimEndUs)
        assertEquals(GrantCleanup.SHARED, cleanup)
        assertTrue(media.access.hasReadGrant(uri))
        media.access.preflight(updated)
    }

    @Test
    fun invalidOrUnavailableMediaDoesNotCreateDraftOrLeakNewGrant() {
        for (name in listOf("offline.mp4", "invalid.mp4")) {
            val uri = MediaFixtures.grant(name)
            expectFailure("unavailable or unreadable") { media.select(uri, MediaFixtures.flags) }
            assertFalse(media.access.hasReadGrant(uri))
            assertTrue(store.list().projects.isEmpty())
        }
    }

    @Test
    fun missingPersistableFlagCannotAcknowledgeImport() {
        val uri = MediaFixtures.grant("long.mp4")
        expectFailure("persistent read access") { media.select(uri, 0) }
        assertFalse(media.access.hasReadGrant(uri))
        assertTrue(store.list().projects.isEmpty())
    }

    @Test
    fun sourcePreflightCannotStartExportAfterEditorLeavesForeground() {
        val owner = EditorViewModel(app)
        val project = owner.importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        owner.setForeground(true)
        owner.setForeground(false)
        expectFailure("foreground") { owner.startExport(project, Uri.parse("content://fixture/new-output")) }
        assertNull(owner.session.export)
        assertFalse(owner.isExporting)
    }

    @Test
    fun approvedExportRequiresPersistedReadAndWriteDestinationAccess() {
        val owner = EditorViewModel(app)
        val project = owner.importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        val approval = owner.prepareExport(project)
        owner.confirmExport(approval)
        owner.setForeground(true)
        expectFailure("persistent read/write") {
            owner.startExport(
                project, Uri.parse("content://fixture/write-only-output"),
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        assertNull(owner.exportJobs.record.value)
        assertFalse(owner.isExporting)
    }

    @Test
    fun confirmedShorterRelinkSurvivesFreshOwnerAndKeepsProjectIdentity() {
        val owner = EditorViewModel(app)
        val oldUri = MediaFixtures.grant("long.mp4")
        val imported = owner.importSource(oldUri, MediaFixtures.flags)
        val original = imported.withTrim(100_123, 1_500_000)
        store.commitFixture(original)
        val oldHash = hash(oldUri)
        val newUri = MediaFixtures.grant("short.mp4")
        owner.prepareRelink(original.id, newUri, MediaFixtures.flags)
        assertEquals(original, store.get(original.id))
        val newHash = hash(newUri)
        val restored = EditorViewModel(app)
        val pending = restored.refreshRelink()
        val expectedRevision = requireNotNull(store.readEditState(original.id)).revision
        val (updated, cleanup) = restored.confirmRelink(original, pending, expectedRevision)
        assertEquals(original.id, updated.id)
        assertEquals(original.name, updated.name)
        assertEquals(original.createdAtEpochMillis, updated.createdAtEpochMillis)
        assertEquals(100_123L, updated.trimStartUs)
        assertEquals(pending.source.durationUs, updated.trimEndUs)
        assertEquals(updated, store.get(original.id))
        assertEquals(GrantCleanup.SHARED, cleanup)
        assertTrue(media.access.hasReadGrant(oldUri))
        assertNull(EditorJournal(app).load().relink)
        assertEquals(newHash, hash(newUri))
        media.access.acquireRead(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        assertEquals(oldHash, hash(oldUri))
    }

    @Test
    fun cancellingRelinkPreservesDraftAndReleasesUnusedCandidate() {
        val owner = EditorViewModel(app)
        val original = owner.importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        val candidate = MediaFixtures.grant("short.mp4")
        owner.prepareRelink(original.id, candidate, MediaFixtures.flags)
        assertEquals(GrantCleanup.RELEASED, owner.cancelRelink())
        assertEquals(original, store.get(original.id))
        assertNull(EditorJournal(app).load().relink)
        assertFalse(media.access.hasReadGrant(candidate))
    }

    @Test
    fun changedSourceMetadataOrStaleConfirmationCannotBeAccepted() {
        val owner = EditorViewModel(app)
        val original = owner.importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        expectFailure("changed") {
            media.access.preflight(original.withSource(original.sourceUri, original.sourceDisplayName, original.sourceDurationUs + 1))
        }
        val candidate = MediaFixtures.grant("short.mp4")
        owner.prepareRelink(original.id, candidate, MediaFixtures.flags)
        val reviewed = owner.refreshRelink()
        val expectedRevision = requireNotNull(store.readEditState(original.id)).revision
        val changed = original.withTrim(1_000, 1_000_000)
        store.commitFixture(changed)
        expectFailure("project changed") { owner.confirmRelink(original, reviewed, expectedRevision) }
        assertEquals(changed, store.get(original.id))
        assertNotNull(owner.session.relink)
    }

    @Test
    fun sharedGrantSurvivesFirstDeletionButNotLastAndMediaHashesStayUnchanged() {
        val uri = MediaFixtures.grant("long.mp4")
        val source = media.select(uri, MediaFixtures.flags)
        val first = media.import(source)
        val second = media.import(source)
        val before = hash(uri)
        media.delete(first.id)
        assertNull(store.get(first.id))
        assertTrue(media.access.hasReadGrant(uri))
        assertEquals(before, hash(uri))
        assertEquals(second, store.get(second.id))
        media.delete(second.id)
        assertFalse(media.access.hasReadGrant(uri))
        assertTrue(store.list().projects.isEmpty())
        media.access.acquireRead(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        assertEquals(before, hash(uri))
    }

    @Test
    fun unreadableProjectsRetainPotentiallySharedGrants() {
        val uri = MediaFixtures.grant("long.mp4")
        val project = media.import(media.select(uri, MediaFixtures.flags))
        val corrupt = File(File(root, "projects"), "${UUID.randomUUID()}.json")
        corrupt.writeText("{unreadable")
        assertTrue(media.delete(project.id).contains("unreadable"))
        assertTrue(media.access.hasReadGrant(uri))
        assertEquals(1, store.list().failures.size)
    }

    @Test
    fun migrationSourceGrantsAreRetainedThenReleasedWhenDeletingRecoveryCopies() {
        val oldUri = MediaFixtures.grant("long.mp4")
        val original = media.import(media.select(oldUri, MediaFixtures.flags))
        val file = File(File(root, "projects"), "${original.id}.json")
        file.writeText(legacyProjectJson(original, 1))
        val source = media.select(MediaFixtures.grant("short.mp4"), MediaFixtures.flags)
        store.commitFixture(original.withSource(source.uri, source.displayName, source.durationUs), EditKind.RELINK)
        assertEquals(GrantCleanup.SHARED, media.releaseUnused(oldUri))
        media.delete(original.id)
        assertFalse(media.access.hasReadGrant(oldUri))
        assertFalse(media.access.hasReadGrant(Uri.parse(source.uri)))
        assertTrue(File(root, "projects").listFiles()!!.isEmpty())
    }

    @Test
    fun sequenceDeletionKeepsSharedGrantsAndEveryOriginalHash() {
        val first = media.import(media.select(MediaFixtures.grant("long.mp4"), MediaFixtures.flags))
        val second = media.import(media.select(MediaFixtures.grant("short.mp4"), MediaFixtures.flags))
        val sources = first.sources + second.sources
        val firstClip = first.sequence.clips.single()
        val secondClip = second.sequence.clips.single().copy(projectStartUs = firstClip.projectEndUs)
        val sequence = first.copy(sequence = EditSequence(first.sequence.id, sources, listOf(firstClip, secondClip)))
        writeProjectFixture(app, sequence)
        val firstUri = Uri.parse(first.sourceUri)
        val secondUri = Uri.parse(second.sourceUri)
        val firstHash = hash(firstUri)
        val secondHash = hash(secondUri)
        assertEquals(GrantCleanup.SHARED, media.releaseUnused(secondUri))
        media.delete(first.id)
        assertFalse(media.access.hasReadGrant(firstUri))
        assertTrue(media.access.hasReadGrant(secondUri))
        assertEquals(secondHash, hash(secondUri))
        media.access.acquireRead(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        assertEquals(firstHash, hash(firstUri))
        assertEquals(second, store.get(second.id))
    }

    @Test
    fun failedDeletionKeepsMetadataAndGrant() {
        val uri = MediaFixtures.grant("long.mp4")
        val project = media.import(media.select(uri, MediaFixtures.flags))
        val obstruction = File(File(root, "projects"), "${project.id}.json.new").apply { check(mkdirs()) }
        File(obstruction, "blocks-delete").writeText("fixture")
        expectFailure("Cannot delete project metadata") { media.delete(project.id) }
        assertEquals(project, store.get(project.id))
        assertTrue(media.access.hasReadGrant(uri))
    }

    private fun hash(uri: Uri): String {
        val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun expectFailure(message: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains(message, ignoreCase = true))
            return
        }
        fail("Expected an explicit failure containing: $message")
    }
}
