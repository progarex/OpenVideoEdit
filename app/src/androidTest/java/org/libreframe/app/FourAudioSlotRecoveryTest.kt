package org.libreframe.app

import android.app.Application
import android.content.ContentResolver
import android.system.Os
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FourAudioSlotRecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var app: Application
    private lateinit var store: ProjectStore
    private lateinit var access: MediaAccess
    private lateinit var project: EditProject
    private var previousReadGrants: Set<String> = emptySet()
    private val owners = mutableListOf<ViewModelStore>()

    @Before fun prepare() {
        previousReadGrants = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }
            .map { it.uri.toString() }.toSet()
        root = File(context.filesDir, "four-audio-slot-${id()}").apply { check(mkdirs()) }
        app = object : Application() {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun getContentResolver(): ContentResolver = context.contentResolver
        }
        store = ProjectStore(app)
        access = MediaAccess(app)
        project = EditProject.singleSource(id(), "Slot recovery", "content://four/base", "base.mp4", 2_000_000,
            createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
        store.create(project)
    }

    @After fun cleanup() {
        owners.forEach(ViewModelStore::clear)
        assertTrue(root.deleteRecursively())
        val sharedMedia = ProjectMedia(ProjectStore(context), access)
        context.contentResolver.persistedUriPermissions.filter {
            it.uri.authority == "org.libreframe.app.test.media" && it.uri.toString() !in previousReadGrants
        }.forEach { sharedMedia.releaseUnused(it.uri) }
    }

    @Test fun oldSlotResultCannotConsumeNewSlotRequestOrAcquireItsGrant() {
        val owner = owner()
        val first = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD, slot = 0)
        owner.completeMusicSelection(first.requestId, null, 0)
        val second = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD, slot = 1)
        val uri = MediaFixtures.grant("invalid.mp4")
        val session = EditorJournal(app).load()
        assertEquals(1, second.slot)
        assertThrows(IllegalStateException::class.java) {
            owner.completeMusicSelection(first.requestId, uri, MediaFixtures.flags)
        }
        assertFalse(access.hasReadGrant(uri))
        assertEquals(session, EditorJournal(app).load())
        assertEquals(second, owner.session.musicPicker)
        assertEquals(project, store.get(project.id))
        owner.completeMusicSelection(second.requestId, null, 0)
    }

    @Test fun secondSlotUnprobedUriSurvivesRecreationRetryAndStaleRevisionRejection() {
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD, slot = 1)
        val uri = MediaFixtures.grant("invalid.mp4")
        assertThrows(Exception::class.java) { owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags) }
        val pending = checkNotNull(EditorJournal(app).load().pendingMusic)
        assertEquals(1, pending.context.slot)
        assertNull(pending.source)
        assertEquals(uri.toString(), pending.uri)
        assertTrue(access.hasReadGrant(uri))
        assertEquals(SourceUsage.USED, store.sourceUsage(uri.toString()))
        val recreated = owner()
        assertEquals(pending, recreated.session.pendingMusic)
        assertThrows(Exception::class.java) { recreated.refreshMusicSelection() }
        assertEquals(pending, EditorJournal(app).load().pendingMusic)
        store.commit(project.id, 0, "change", EditAction.SetAudio(
            AudioChange(clips = mapOf(project.sequence.clips.single().id to ClipAudio(true)))))
        assertThrows(IllegalStateException::class.java) { recreated.refreshMusicSelection() }
        assertEquals(pending, EditorJournal(app).load().pendingMusic)
        assertEquals(GrantCleanup.RELEASED, recreated.discardMusicSelection())
        assertFalse(access.hasReadGrant(uri))
        assertNull(recreated.session.pendingMusic)
    }

    @Test fun secondSlotJournalFailurePrecedesAcquisitionAndKeepsBoundRequest() {
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD, slot = 1)
        val uri = MediaFixtures.grant("render-music-mono.m4a")
        val journal = File(root, "editor-session.json")
        val bytes = journal.readBytes()
        val directoryMode = Os.stat(root.path).st_mode and 0x1ff
        val fileMode = Os.stat(journal.path).st_mode and 0x1ff
        try {
            Os.chmod(root.path, 0x140)
            Os.chmod(journal.path, 0x100)
            assertThrows(Exception::class.java) { owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags) }
            assertFalse(access.hasReadGrant(uri))
            assertEquals(request, owner.session.musicPicker)
            assertNull(owner.session.pendingMusic)
            assertArrayEquals(bytes, journal.readBytes())
            assertEquals(project, store.get(project.id))
        } finally {
            Os.chmod(root.path, directoryMode)
            Os.chmod(journal.path, fileMode)
        }
        assertEquals(request, EditorJournal(app).load().musicPicker)
        assertEquals(1, EditorJournal(app).load().musicPicker!!.slot)
        owner.completeMusicSelection(request.requestId, null, 0)
    }

    @Test fun sameMusicUriReusesCatalogIdentityAndNeverOwnsTheSharedGrant() {
        val uri = MediaFixtures.grant("render-music-mono.m4a")
        assertEquals("Do not replace an original referenced by another saved project, approval or job.",
            SourceUsage.UNUSED, ProjectStore(context).sourceUsage(uri.toString()))
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(uri.toString()))
        val published = MusicAudioFixtures.source(app)
        assertEquals(uri.toString(), published.uri)
        access.acquireRead(uri, MediaFixtures.flags)
        val metadata = access.probeMusic(uri)
        assertEquals(published.displayName, metadata.displayName)
        assertEquals(published.durationUs, metadata.durationUs)
        val source = ProjectSource(id(), uri.toString(), metadata.displayName, metadata.durationUs)
        val first = MusicTrack(id(), source.id, 0, minOf(300_000, source.durationUs), 0)
        val saved = store.commit(project.id, 0, "first", EditAction.SetAudio(AudioChange(music = MusicEdit.Put(source, first))))
        val owner = owner()
        val request = owner.beginMusicSelection(project.id, MusicPickerPurpose.ADD, slot = 1)
        val pending = checkNotNull(owner.completeMusicSelection(request.requestId, uri, MediaFixtures.flags))
        assertEquals(1, pending.context.slot)
        assertEquals(source.id, pending.sourceId)
        assertNotEquals(first.id, pending.trackId)
        assertTrue(pending.hadReadGrant)
        assertNotNull(pending.source)
        assertEquals(saved.project, store.get(project.id))
        assertEquals(GrantCleanup.PREEXISTING, owner.discardMusicSelection())
        assertTrue(access.hasReadGrant(uri))
        assertEquals(SourceUsage.USED, store.sourceUsage(uri.toString()))
    }

    private fun owner() = EditorViewModel(app).also { model ->
        owners += ViewModelStore().apply { put("four-audio", model) }
    }
    private fun id() = UUID.randomUUID().toString()
}
