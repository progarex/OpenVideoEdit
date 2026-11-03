package org.libreframe.app

import android.content.ContextWrapper
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MusicJournalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var journal: EditorJournal

    @Before fun setUp() {
        root = File(context.cacheDir, "music-journal-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
        }
        journal = EditorJournal(isolated)
    }

    @After fun tearDown() {
        check(root.deleteRecursively()) { "Music journal test cleanup failed." }
    }

    @Test fun launchContextAndUnprobedUriRoundTripWithoutInventingMetadata() {
        val request = request()
        val launching = EditorSession(
            projectId = request.projectId, picker = Picker.MUSIC,
            pendingProjectId = request.projectId, musicPicker = request,
        )
        journal.save(launching)
        assertEquals(launching, EditorJournal(isolated).load())
        val pending = selection(request)
        val acquiring = EditorSession(projectId = request.projectId, pendingMusic = pending)
        journal.save(acquiring)
        val restored = EditorJournal(isolated).load()
        assertEquals(acquiring, restored)
        assertNull(restored.pendingMusic!!.source)
        assertEquals(pending.uri, restored.pendingMusic!!.uri)
        assertFalse(restored.pendingMusic!!.hadReadGrant)
        assertEquals(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            restored.pendingMusic!!.offeredFlags,
        )
    }

    @Test fun checkedMetadataAndPreexistingGrantOwnershipSurviveReopen() {
        val pending = selection(request()).let {
            it.copy(hadReadGrant = true, source = SourceMedia(it.uri, "Local music.m4a", 9_876_543, 123_456))
        }
        val state = EditorSession(projectId = pending.context.projectId, pendingMusic = pending)
        journal.save(state)
        assertEquals(state, EditorJournal(isolated).load())
        assertTrue(EditorJournal(isolated).load().pendingMusic!!.hadReadGrant)
    }

    @Test fun versionFourIsUntouchedUntilChangedSaveAndRecoveryCopyIsExact() {
        journal.save(EditorSession())
        val file = File(root, "editor-session.json")
        val legacy = JSONObject(file.readText()).put("schemaVersion", 4).apply {
            remove("musicPicker")
            remove("pendingMusic")
        }.toString(2).toByteArray(Charsets.UTF_8)
        file.writeBytes(legacy)
        assertEquals(EditorSession(), journal.load())
        assertArrayEquals(legacy, file.readBytes())
        val request = request()
        journal.save(EditorSession(
            projectId = request.projectId, picker = Picker.MUSIC,
            pendingProjectId = request.projectId, musicPicker = request,
        ))
        assertEquals(6L, JSONObject(file.readText()).longValue("schemaVersion"))
        assertArrayEquals(legacy, File(root, "editor-session.json.v4").readBytes())
        journal.save(EditorSession())
        assertArrayEquals(legacy, File(root, "editor-session.json.v4").readBytes())
    }

    @Test fun malformedOrFutureMusicStateCannotBeOverwritten() {
        journal.save(EditorSession(pendingMusic = selection(request())))
        val file = File(root, "editor-session.json")
        val valid = JSONObject(file.readText())
        val originals = listOf(
            JSONObject(valid.toString()).put("schemaVersion", 99),
            JSONObject(valid.toString()).apply { getJSONObject("pendingMusic").remove("source") },
            JSONObject(valid.toString()).apply { getJSONObject("pendingMusic").put("hadReadGrant", "false") },
            JSONObject(valid.toString()).apply { getJSONObject("pendingMusic").put("offeredFlags", 1.5) },
            JSONObject(valid.toString()).apply { getJSONObject("pendingMusic").put("unknown", true) },
            JSONObject(valid.toString()).put("schemaVersion", 4),
        )
        for (original in originals) {
            val bytes = original.toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            expectFailure { journal.load() }
            expectFailure { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun conflictingLaunchAndPendingContextsFailBeforePersistence() {
        val request = request()
        expectFailure { EditorSession(picker = Picker.MUSIC) }
        expectFailure { EditorSession(musicPicker = request) }
        expectFailure {
            EditorSession(
                picker = Picker.MUSIC, pendingProjectId = UUID.randomUUID().toString(), musicPicker = request,
            )
        }
        expectFailure {
            EditorSession(
                picker = Picker.IMPORT, pendingMusic = selection(request),
            )
        }
        val existing = UUID.randomUUID().toString()
        val replacement = request.copy(purpose = MusicPickerPurpose.RELINK, existingMusicId = existing)
        expectFailure { selection(replacement) }
        assertFalse(File(root, "editor-session.json").exists())
    }

    @Test fun unprobedPendingUriIsAProtectedSourceReference() {
        val pending = selection(request())
        journal.save(EditorSession(pendingMusic = pending))
        assertEquals(SourceUsage.USED, ProjectStore(isolated).sourceUsage(pending.uri))
        assertEquals(pending, EditorJournal(isolated).load().pendingMusic)
    }

    private fun request() = MusicPickerContext(
        UUID.randomUUID().toString(), 7, UUID.randomUUID().toString(), MusicPickerPurpose.ADD,
    )

    private fun selection(request: MusicPickerContext) = PendingMusicSelection(
        request, UUID.randomUUID().toString(), UUID.randomUUID().toString(),
        "content://fixture/music-${UUID.randomUUID()}", Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        false,
    )

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
            fail("Expected explicit invalid music-state rejection.")
        } catch (_: IllegalArgumentException) {
        }
    }
}
