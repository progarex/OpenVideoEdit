package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class MusicPickerStateTest {
    @Test fun addHasIndependentStableSourceAndTrackIdentitiesBeforeMetadata() {
        val request = request()
        val pending = selection(request)
        assertNull(pending.source)
        assertEquals(request, pending.context)
        assertNotEquals(pending.sourceId, pending.trackId)
        val checked = pending.copy(source = SourceMedia(pending.uri, "Local music.m4a", 1_234_567, null))
        assertEquals(pending.sourceId, checked.sourceId)
        assertEquals(pending.trackId, checked.trackId)
        assertEquals(pending.context.requestId, checked.context.requestId)
    }

    @Test fun replacementAndRelinkRequireTheExistingTrackIdentity() {
        val existing = UUID.randomUUID().toString()
        for (purpose in listOf(MusicPickerPurpose.REPLACE, MusicPickerPurpose.RELINK)) {
            reject { request().copy(purpose = purpose) }
            val request = request().copy(purpose = purpose, existingMusicId = existing)
            reject { selection(request) }
            assertEquals(existing, selection(request, existing).trackId)
        }
        reject { request().copy(existingMusicId = existing) }
    }

    @Test fun malformedIdentityRevisionAndMismatchedMetadataAreRejected() {
        reject { request().copy(projectId = "not-a-project") }
        reject { request().copy(requestId = "1-1-1-1-1") }
        reject { request().copy(expectedRevision = -1) }
        val pending = selection(request())
        reject { pending.copy(sourceId = pending.trackId) }
        reject { pending.copy(uri = "") }
        reject { pending.copy(source = SourceMedia("content://fixture/other", "Other.m4a", 1, 0)) }
    }

    @Test fun onlyOneGlobalPickerOrPendingSelectionCanOwnMusic() {
        val request = request()
        reject { EditorSession(picker = Picker.MUSIC) }
        reject { EditorSession(musicPicker = request) }
        reject { EditorSession(picker = Picker.MUSIC, musicPicker = request, pendingProjectId = UUID.randomUUID().toString()) }
        reject { EditorSession(picker = Picker.IMPORT, pendingMusic = selection(request)) }
        val pending = selection(request)
        val state = EditorSession(projectId = request.projectId, pendingMusic = pending)
        assertEquals(pending, state.pendingMusic)
        reject {
            state.copy(relink = PendingRelink(
                request.projectId, SourceMedia("content://fixture/video", "Video.mp4", 1, 0),
            ))
        }
    }

    private fun request() = MusicPickerContext(
        UUID.randomUUID().toString(), 0, UUID.randomUUID().toString(), MusicPickerPurpose.ADD,
    )

    private fun selection(request: MusicPickerContext, trackId: String = UUID.randomUUID().toString()) =
        PendingMusicSelection(
            request, UUID.randomUUID().toString(), trackId, "content://fixture/music", 0, false,
        )

    private fun reject(action: () -> Unit) {
        try {
            action()
            fail("Expected invalid picker state rejection.")
        } catch (_: IllegalArgumentException) {
        }
    }
}
