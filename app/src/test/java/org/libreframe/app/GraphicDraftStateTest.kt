package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GraphicDraftStateTest {
    @Test fun pickerAndProposalPreserveStableIdentitiesAndExactProjectClock() {
        val request = request()
        val metadata = GraphicImportMetadata("content://fixture/png", "Original.png", 1024, 1024, 4_194_304, "a".repeat(64))
        val selection = PendingGraphicSelection(request, metadata.uri, 65, false, metadata, true)
        val asset = metadata.confirmedAsset(request.assetId)
        val node = GraphicOverlay(request.nodeId, asset.id, request.defaultStartUs, request.defaultEndUs)
        val edit = PendingGraphicEdit(request.projectId, request.expectedRevision, request.operationId,
            node.id, GraphicChange(listOf(asset), listOf(node)))
        val state = EditorSession(projectId = request.projectId, pendingGraphicSelection = selection, pendingGraphicEdit = edit)
        assertTrue(state.hasGraphicWork)
        assertEquals(33_333L, state.pendingGraphicEdit!!.change.overlays.single().startUs)
        assertEquals(request.operationId, state.pendingGraphicSelection!!.context.operationId)
        assertEquals(request.assetId, state.pendingGraphicEdit!!.change.assets.single().id)
    }

    @Test fun unprobedPickerResultDoesNotInventMetadataOrPermission() {
        val pending = PendingGraphicSelection(request(), "content://fixture/png", 65, false)
        assertNull(pending.source)
        assertFalse(pending.rightsConfirmed)
        val state = EditorSession(projectId = pending.context.projectId, pendingGraphicSelection = pending)
        assertTrue(state.hasGraphicWork)
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(picker = Picker.IMPORT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(projectId = id())
        }
    }

    @Test fun invalidGraphicRecoveryIdentityAndOversizedRasterRejectExplicitly() {
        val request = request()
        assertThrows(IllegalArgumentException::class.java) { request.copy(expectedRevision = -1) }
        assertThrows(IllegalArgumentException::class.java) { request.copy(nodeId = request.assetId) }
        assertThrows(IllegalArgumentException::class.java) { request.copy(defaultEndUs = request.defaultStartUs) }
        assertThrows(IllegalArgumentException::class.java) {
            GraphicImportMetadata("content://fixture/png", "Too large.png", 1025, 1, 100, "a".repeat(64))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GraphicImportMetadata("content://fixture/png", "Too large.png", 1, 1, 4_194_305, "a".repeat(64))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditorSession(projectId = request.projectId, picker = Picker.GRAPHIC,
                pendingProjectId = request.projectId, graphicPicker = request,
                pendingGraphicSelection = PendingGraphicSelection(request, "content://fixture/png", 65, false))
        }
    }

    private fun request() = GraphicPickerContext(id(), 9, id(), id(), id(), GraphicPickerPurpose.ADD,
        id(), 33_333, 1_666_667)
    private fun id() = UUID.randomUUID().toString()
}
