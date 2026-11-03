package org.libreframe.app

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MusicSelectionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var app: Application
    private lateinit var store: ProjectStore
    private lateinit var access: MediaAccess
    private lateinit var project: EditProject
    private val owners = mutableListOf<ViewModelStore>()

    @Before fun setUp() {
        root = File(context.cacheDir, "music-selection-${UUID.randomUUID()}").apply { check(mkdirs()) }
        app = object : Application() {
            override fun getFilesDir() = root
            override fun getContentResolver(): ContentResolver = context.contentResolver
        }
        store = ProjectStore(app)
        access = MediaAccess(context)
        project = owner().importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
    }

    @After fun tearDown() {
        owners.forEach(ViewModelStore::clear)
        context.contentResolver.persistedUriPermissions.filter { it.uri.authority == "org.libreframe.app.test.media" }
            .forEach { access.releaseRead(it.uri) }
        check(root.deleteRecursively()) { "Music-selection test cleanup failed." }
    }

    @Test fun cancelAndStaleResultsNeverAcquireAccessOrConsumeNewerRequest() {
        val owner = owner()
        val first = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        assertNull(owner.completeMusicSelection(first.requestId, null, 0))
        val current = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        val uri = MediaFixtures.grant("invalid.mp4")
        val before = EditorJournal(app).load()
        expectFailure("older request") { owner.completeMusicSelection(first.requestId, uri, MediaFixtures.flags) }
        assertFalse(access.hasReadGrant(uri))
        assertEquals(before, EditorJournal(app).load())
        assertEquals(current, owner.session.musicPicker)
        assertEquals(project, store.get(project.id))
        owner.completeMusicSelection(current.requestId, null, 0)
    }

    @Test fun projectChangedDuringPickerIsRejectedBeforeAcquisition() {
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        val updated = project.withTrim(100_000, 900_000)
        store.commitFixture(updated)
        val uri = MediaFixtures.grant("invalid.mp4")
        expectFailure("project changed") { owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags) }
        assertFalse(access.hasReadGrant(uri))
        assertEquals(request, EditorJournal(app).load().musicPicker)
        assertEquals(updated, store.get(project.id))
        owner.completeMusicSelection(request.requestId, null, 0)
    }

    @Test fun failedProbeKeepsKnownUriAndGrantUntilExplicitRecoverableDiscard() {
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        val uri = MediaFixtures.grant("invalid.mp4")
        val originalHash = hash(uri)
        expectFailure("music unavailable") { owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags) }
        val pending = checkNotNull(EditorJournal(app).load().pendingMusic)
        assertEquals(uri.toString(), pending.uri)
        assertNull(pending.source)
        assertFalse(pending.hadReadGrant)
        assertTrue(access.hasReadGrant(uri))
        assertEquals(SourceUsage.USED, store.sourceUsage(uri.toString()))
        assertEquals(project, store.get(project.id))
        val restored = owner()
        assertEquals(pending, restored.session.pendingMusic)
        expectFailure("music unavailable") { restored.refreshMusicSelection() }
        assertEquals(GrantCleanup.RELEASED, restored.discardMusicSelection())
        assertFalse(access.hasReadGrant(uri))
        assertNull(EditorJournal(app).load().pendingMusic)
        assertEquals(originalHash, hash(uri))
    }

    @Test fun preexistingGrantIsNeverOwnedByFailedSelection() {
        val owner = owner()
        val uri = MediaFixtures.grant("invalid.mp4")
        access.acquireRead(uri, MediaFixtures.flags)
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        expectFailure("music unavailable") { owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags) }
        assertTrue(checkNotNull(owner.session.pendingMusic).hadReadGrant)
        assertEquals(GrantCleanup.PREEXISTING, owner.discardMusicSelection())
        assertTrue(access.hasReadGrant(uri))
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(uri.toString()))
    }

    @Test fun failedJournalSaveCannotAcquireGrantOrAcknowledgePendingMedia() {
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        val uri = MediaFixtures.grant("render-music-mono.m4a")
        val journal = File(root, "editor-session.json")
        val before = journal.readBytes()
        val directoryMode = Os.stat(root.path).st_mode and 0x1ff
        val fileMode = Os.stat(journal.path).st_mode and 0x1ff
        try {
            Os.chmod(journal.path, OsConstants.S_IRUSR)
            Os.chmod(root.path, OsConstants.S_IRUSR or OsConstants.S_IXUSR)
            try {
                owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags)
                fail("Expected a denied atomic journal write before permission acquisition.")
            } catch (error: IOException) {
                assertFalse("Expected storage failure before probing: $error", error.message.orEmpty().startsWith("Music unavailable"))
                assertEquals(0, Os.stat(journal.path).st_mode and OsConstants.S_IWUSR)
            }
            assertFalse(access.hasReadGrant(uri))
            assertEquals(request, owner.session.musicPicker)
            assertNull(owner.session.pendingMusic)
            assertArrayEquals(before, journal.readBytes())
            assertEquals(project, store.get(project.id))
        } finally {
            Os.chmod(root.path, directoryMode)
            Os.chmod(journal.path, fileMode)
        }
    }

    @Test fun unavailablePendingMusicBlocksConflictingOperationsWithoutLosingData() {
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD)
        val uri = MediaFixtures.grant("invalid.mp4")
        expectFailure("music unavailable") { owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags) }
        val before = EditorJournal(app).load()
        expectFailure("pending") { owner.deleteProject(project.id) }
        expectFailure("pending") { owner.prepareExport(project) }
        expectFailure("pending") { owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD) }
        assertEquals(before, EditorJournal(app).load())
        assertEquals(project, store.get(project.id))
        owner.discardMusicSelection()
    }

    @Test fun videoIsNotAcceptedAsAudioOnlyMusicAndOriginalHashIsPreserved() {
        val uri = MediaFixtures.grant("long.mp4")
        val originalHash = hash(uri)
        expectFailure("music") { ProjectMedia(store, access).selectMusic(uri, MediaFixtures.flags) }
        assertTrue(access.hasReadGrant(uri))
        assertEquals(project, store.get(project.id))
        assertEquals(originalHash, hash(uri))
    }

    @Test fun liveAcquisitionPinsKeepReadAccessWithoutInventingAnExportJob() {
        val uri = MediaFixtures.grant("invalid.mp4")
        access.acquireRead(uri, MediaFixtures.flags)
        val pins = ExportJobStore(app)
        val lease = "music-test-${UUID.randomUUID()}"
        val uris = mutableSetOf(uri.toString())
        pins.pinSourceUris(lease, uris)
        try {
            uris.clear()
            assertNull(pins.load().record)
            assertEquals(SourceUsage.USED, store.sourceUsage(uri.toString()))
            expectFailure("already active") { pins.pinSourceUris(lease, setOf("content://fixture/other")) }
            assertEquals(GrantCleanup.SHARED, ProjectMedia(store, access).releaseUnused(uri))
            assertTrue(access.hasReadGrant(uri))
        } finally {
            pins.unpinSources(lease)
        }
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(uri.toString()))
        assertEquals(GrantCleanup.RELEASED, ProjectMedia(store, access).releaseUnused(uri))
    }

    private fun owner(): EditorViewModel = EditorViewModel(app).also { model ->
        owners += ViewModelStore().apply { put("music-test", model) }
    }

    private fun hash(uri: Uri): String = context.contentResolver.openInputStream(uri)!!.use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun expectFailure(text: String, action: () -> Unit) {
        try {
            action()
            fail("Expected explicit music-selection failure.")
        } catch (error: Exception) {
            assertTrue("Expected '$text', got '${error.message}'.", error.message.orEmpty().contains(text, ignoreCase = true))
        }
    }
}
