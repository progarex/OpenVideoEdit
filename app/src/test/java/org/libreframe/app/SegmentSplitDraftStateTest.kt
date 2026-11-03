package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SegmentSplitDraftStateTest {
    @Test fun invalidRawTimingRetainsExactOperationAndRightSegmentIdentity() {
        val pending = pending()
        for (raw in listOf("", "-", "not a time", "600000", Long.MAX_VALUE.toString())) {
            val changed = pending.copy(rawProjectTimeUs = raw)
            assertEquals(raw, changed.rawProjectTimeUs)
            assertEquals(pending.operationId, changed.operationId)
            assertEquals(pending.rightClipId, changed.rightClipId)
            assertEquals(pending.selectedClipId, changed.selectedClipId)
        }
    }

    @Test fun malformedIdentityRevisionAndOversizedRawInputFailExplicitly() {
        val pending = pending()
        reject { pending.copy(expectedRevision = -1) }
        reject { pending.copy(operationId = "1-1-1-1-1") }
        reject { pending.copy(rightClipId = pending.selectedClipId) }
        reject { pending.copy(rawProjectTimeUs = "1".repeat(129)) }
        assertEquals(128, pending.copy(rawProjectTimeUs = "1".repeat(128)).rawProjectTimeUs.length)
    }

    @Test fun pendingDraftMustMatchEditorProjectAndCannotSharePickerOwnership() {
        val pending = pending()
        assertEquals(pending, EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending).pendingSegmentSplit)
        reject { EditorSession(pendingSegmentSplit = pending) }
        reject { EditorSession(projectId = UUID.randomUUID().toString(), pendingSegmentSplit = pending) }
        reject { EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending, picker = Picker.IMPORT) }
        reject {
            EditorSession(
                projectId = pending.projectId, pendingSegmentSplit = pending,
                relink = PendingRelink(pending.projectId, SourceMedia("content://fixture/video", "Video.mp4", 1, 0)),
            )
        }
    }

    private fun pending() = PendingSegmentSplit(
        UUID.randomUUID().toString(), 7, UUID.randomUUID().toString(), UUID.randomUUID().toString(),
        UUID.randomUUID().toString(), "600000",
    )

    private fun reject(action: () -> Unit) {
        try {
            action()
            fail("Expected explicit invalid pending split rejection.")
        } catch (_: IllegalArgumentException) {
        }
    }
}
