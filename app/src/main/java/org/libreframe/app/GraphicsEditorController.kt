package org.libreframe.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min
import kotlin.math.roundToLong

internal class GraphicsEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: GraphicsEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onPick: (GraphicPickerContext) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    private val onExport: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var draft = accepted()
    private var draftRevision = restored?.let {
        if (it.containsKey("graphicDraftRevision")) it.getLong("graphicDraftRevision")
        else it.getLong("editorRevision", initial.revision)
    } ?: initial.revision
    private var selectedId = restored?.getString("graphicSelectedId") ?: draft.overlays.lastOrNull()?.id
    private var review: GraphicReview? = null
    private var previewReady = false
    private var frameDescription: String? = null
    private var message: String? = null
    private var busy = false
    private var active = true
    private var previewJob: Job? = null
    private var workJob: Job? = null
    private var bitmap: Bitmap? = null
    private val generation = AtomicLong()
    private val pending get() = editor.session.pendingGraphicEdit
    private val selection get() = editor.session.pendingGraphicSelection
    val isBusy: Boolean get() = busy

    init {
        pending?.let { draft = it.change; selectedId = it.selectedGraphicId }
        if (pending == null) restored?.getString("graphicDraft")?.let {
            try { draft = GraphicJson.decodeChange(JSONObject(it)) }
            catch (error: Exception) { message = error.message; Log.e("CortoGraphics", "Draft restore failed", error) }
        }
        adoptSelection()
        view.onSelect = { id -> if (!busy && pending == null) { selectedId = id; bind(); refresh() } }
        view.onGeometry = { x, y, size, alpha ->
            modify { it.copy(centerX = x ?: it.centerX, centerY = y ?: it.centerY,
                sizeFraction = size ?: it.sizeFraction, opacity = alpha ?: it.opacity) }
        }
        view.onPositionPreset = ::position
        view.onTiming = { start, end ->
            val a = (start * 1_000_000).roundToLong()
            val b = (end * 1_000_000).roundToLong()
            if (a >= b) { message = "Start must precede end. The previous interval is kept."; bind() }
            else modify { it.copy(startUs = a, endUs = b) }
        }
        view.onRights = { confirmed ->
            work(refreshAfter = false) {
                withContext(Dispatchers.IO + NonCancellable) { editor.confirmGraphicRights(confirmed) }
                draft = accepted()
                adoptSelection()
                previewReady = false
                message = activity.getString(R.string.graphics_unsaved)
            }
        }
        view.onAction = ::action
        bind()
    }

    fun start() {
        if (editor.session.renderApproval != null || editor.session.exportApproval != null ||
            editor.session.hasSubtitleWork || editor.session.subtitleApproval != null) { bind(); return }
        when {
            pending != null -> reviewDraft()
            editor.session.graphicPicker != null -> { message = activity.getString(R.string.graphics_picker_pending); bind() }
            selection?.source == null && selection != null -> retrySource()
            else -> refresh()
        }
    }

    fun capture() = Bundle().apply {
        putBoolean("graphicsEditorOpen", true)
        putString("graphicSelectedId", selectedId)
        putString("graphicDraft", GraphicJson.encodeChange(draft).toString())
        putLong("graphicDraftRevision", draftRevision)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
    }

    fun diagnostics() = "graphics revision=${edit.revision} layers=${draft.overlays.size} " +
        "selected=$selectedId busy=$busy pending=${pending != null} picker=${editor.session.graphicPicker != null} " +
        "sourcePending=${selection != null} reviewed=${review?.canApply} frame=$previewReady dirty=${dirty()} " +
        "media=${editor.isMediaBusy} approval=${editor.session.renderApproval != null} message=$message"

    fun updateEnabled() { if (editor.isExporting) pause(); bind() }
    fun resume() { if (active && !busy && editor.session.graphicPicker == null) start() }
    fun pause() { generation.incrementAndGet(); previewJob?.cancel(); previewReady = false; frameDescription = null; clearImage() }
    suspend fun awaitPreviewStopped() { pause(); previewJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel() }
    fun leave() = afterDiscard { onBack(edit) }

    fun completePicker(requestId: String, uri: Uri?, flags: Int) = work {
        withContext(Dispatchers.IO + NonCancellable) { editor.completeGraphicSelection(requestId, uri, flags) }
        draft = accepted()
        adoptSelection()
        message = if (uri == null) null else activity.getString(R.string.graphics_permission_needed)
    }

    private fun accepted() = GraphicChange(edit.project.sequence.graphicAssets, edit.project.sequence.graphicOverlays)
    private fun selected() = draft.overlays.firstOrNull { it.id == selectedId }
    private fun dirty() = draft != accepted() || editor.session.hasGraphicWork

    private fun adoptSelection() {
        val item = selection ?: return
        if (!item.rightsConfirmed) return
        val asset = item.source?.confirmedAsset(item.context.assetId) ?: return
        val prior = draft.overlays.firstOrNull { it.id == item.context.nodeId }
        val node = prior?.copy(assetId = asset.id) ?: GraphicOverlay(item.context.nodeId, asset.id,
            item.context.defaultStartUs, item.context.defaultEndUs)
        val overlays = if (prior == null) draft.overlays + node else draft.overlays.map { if (it.id == node.id) node else it }
        draft = catalog(draft.assets + asset, overlays)
        selectedId = node.id
    }

    private fun catalog(assets: List<GraphicAsset>, nodes: List<GraphicOverlay>) =
        GraphicChange(assets.distinctBy { it.id }.filter { asset -> nodes.any { it.assetId == asset.id } }, nodes)

    private fun bind() {
        if (active) view.bind(GraphicsEditorState(edit, draft, selectedId, selection, pending,
            busy || editor.isExporting || editor.isMediaBusy || editor.session.hasSubtitleWork ||
                editor.session.subtitleApproval != null, message, review?.canApply == true,
            review?.alreadyAccepted == true, previewReady, frameDescription))
    }

    private fun modify(change: (GraphicOverlay) -> GraphicOverlay) {
        if (busy || pending != null || editor.session.hasSubtitleWork || editor.session.subtitleApproval != null) return
        val node = selected() ?: return
        try {
            draft = catalog(draft.assets, draft.overlays.map { if (it.id == node.id) change(it) else it })
            message = activity.getString(R.string.graphics_unsaved)
            pause()
            bind()
        } catch (error: Exception) {
            message = activity.getString(R.string.graphics_error, error.message)
            Log.w("CortoGraphics", "Graphic input rejected", error)
            bind()
        }
    }

    private fun position(column: Int, row: Int) {
        val node = selected() ?: return
        val asset = draft.assets.first { it.id == node.assetId }
        val profile = visualRenderProfile(edit.project)
        val swapped = node.rotationDegrees % 180 != 0
        val width = if (swapped) asset.height else asset.width
        val height = if (swapped) asset.width else asset.height
        val scale = min(profile.width * node.sizeFraction / width, profile.height * node.sizeFraction / height)
        val halfX = width * scale / profile.width / 2
        val halfY = height * scale / profile.height / 2
        modify { it.copy(
            centerX = when (column) { 0 -> halfX; 1 -> .5; else -> 1 - halfX },
            centerY = when (row) { 0 -> halfY; 1 -> .5; else -> 1 - halfY },
        ) }
    }

    private fun action(name: String) {
        if (busy || editor.isExporting || editor.isMediaBusy || editor.session.hasSubtitleWork ||
            editor.session.subtitleApproval != null) return
        when (name) {
            "add", "replace" -> afterDiscard {
                work(refreshAfter = false) {
                    val request = withContext(Dispatchers.IO + NonCancellable) {
                        editor.beginGraphicSelection(edit.project.id,
                            if (name == "add") GraphicPickerPurpose.ADD else GraphicPickerPurpose.REPLACE, selectedId)
                    }
                    onPick(request)
                }
            }
            "visible" -> modify { it.copy(visible = !it.visible) }
            "rotate" -> modify { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) }
            "whole" -> modify { it.copy(startUs = 0, endUs = edit.project.outputDurationUs) }
            "segment" -> {
                val clip = edit.project.sequence.clips.first { it.id == edit.selectedClipId }
                modify { it.copy(startUs = clip.projectStartUs, endUs = clip.projectEndUs) }
            }
            "delete" -> if (pending == null) {
                val nodes = draft.overlays.filterNot { it.id == selectedId }
                draft = catalog(draft.assets, nodes)
                selectedId = nodes.lastOrNull()?.id
                changed()
            }
            "up", "down" -> if (pending == null) {
                val nodes = draft.overlays.toMutableList()
                val index = nodes.indexOfFirst { it.id == selectedId }
                val other = index + if (name == "up") 1 else -1
                if (index >= 0 && other in nodes.indices) {
                    java.util.Collections.swap(nodes, index, other)
                    draft = catalog(draft.assets, nodes)
                    changed()
                }
            }
            "review" -> if (selection != null && selection?.source == null) retrySource() else reviewDraft()
            "apply" -> apply()
            "discard" -> afterDiscard { refresh() }
            "undo", "redo" -> afterDiscard {
                work {
                    val state = withContext(Dispatchers.IO + NonCancellable) {
                        editor.applySegmentHistory(edit.project.id, edit.revision, UUID.randomUUID().toString(), name == "redo")
                    }
                    adopt(state)
                }
            }
            "export" -> {
                if (dirty() || !previewReady) {
                    message = "Finish reviewing and saving the layers before exporting."
                    Log.w("CortoGraphics", "Export refused: ${diagnostics()}")
                    bind()
                } else {
                    Log.d("CortoGraphics", "Export review requested at revision=${edit.revision}")
                    pause()
                    onExport(edit)
                }
            }
            "back" -> leave()
        }
    }

    private fun changed() {
        pause()
        message = activity.getString(R.string.graphics_unsaved)
        bind()
    }

    private fun retrySource() = work(refreshAfter = false) {
        withContext(Dispatchers.IO) { editor.refreshGraphicSelection() }
        adoptSelection()
        message = activity.getString(R.string.graphics_permission_needed)
    }

    private fun reviewDraft() = work(refreshAfter = false) {
        check(selection == null || selection?.rightsConfirmed == true) { activity.getString(R.string.graphics_permission_needed) }
        val proposal = pending ?: PendingGraphicEdit(edit.project.id, draftRevision,
            selection?.context?.operationId ?: UUID.randomUUID().toString(), selectedId, draft)
        withContext(Dispatchers.IO + NonCancellable) { editor.stageGraphicEdit(proposal) }
        val request = generation.get()
        val result = withContext(Dispatchers.IO) {
            nativeMutex.withLock { editor.reviewGraphicEdit(proposal) { !active || generation.get() != request } }
        }
        review = result
        message = result.reviewText
        if (result.alreadyAccepted) {
            edit = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
            onState(edit)
        } else if (result.canApply && result.plan != null) capture(result.plan)
    }

    private fun apply() {
        val checked = review ?: return
        if (!checked.canApply || (!checked.alreadyAccepted && !previewReady)) return
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) { editor.commitGraphicEdit(checked) }
            adopt(saved)
            message = activity.getString(R.string.graphics_saved)
        }
    }

    private fun adopt(state: ProjectEditState) {
        edit = state
        draft = accepted()
        draftRevision = state.revision
        review = null
        if (draft.overlays.none { it.id == selectedId }) selectedId = draft.overlays.lastOrNull()?.id
        onState(state)
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!dirty()) { action(); return }
        MaterialAlertDialogBuilder(activity).setMessage(R.string.graphics_discard_question)
            .setNegativeButton(R.string.graphics_keep, null)
            .setPositiveButton(R.string.graphics_discard) { _, _ ->
                work(refreshAfter = false) {
                    withContext(Dispatchers.IO + NonCancellable) { editor.discardGraphicWork() }
                    draft = accepted()
                    draftRevision = edit.revision
                    review = null
                    message = null
                }.invokeOnCompletion {
                    activity.runOnUiThread {
                        if (active && !editor.session.hasGraphicWork && draft == accepted()) action()
                    }
                }
            }.show()
    }

    private fun refresh() {
        if (!active || busy || editor.session.graphicPicker != null || pending != null || editor.isExporting ||
            editor.session.renderApproval != null || editor.session.exportApproval != null ||
            editor.session.hasSubtitleWork || editor.session.subtitleApproval != null) { bind(); return }
        previewJob?.cancel()
        previewReady = false
        bind()
        previewJob = activity.lifecycleScope.launch {
            try {
                val token = generation.get()
                val plan = withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        SequenceRenderPlanner(activity).plan(edit.project, edit.revision,
                            isCancelled = { !active || generation.get() != token })
                    }
                }
                capture(plan)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure(error); bind() }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan) {
        val token = generation.incrementAndGet()
        val node = draft.overlays.firstOrNull { it.id == selectedId }
        val index = (0 until plan.schedule.frameCount).firstOrNull {
            node == null || plan.schedule.frame(it).projectTimeUs in node.startUs until node.endUs
        } ?: 0
        val transfer = AtomicReference<Bitmap?>()
        try {
            val frame = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    Media3HeadlessSequencePreview(activity).captureFrame(plan, index,
                        isCancelled = { !active || generation.get() != token }).also { transfer.set(it.bitmap) }
                }
            }
            if (!active || generation.get() != token ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(frame.projectRevision == plan.projectRevision && frame.frameIndex == index)
            check(kotlin.math.abs(frame.actualPresentationTimeUs - plan.schedule.frame(index).projectTimeUs) <= 1)
            check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                "The saved project changed during graphic preview."
            }
            clearImage()
            bitmap = frame.bitmap
            transfer.set(null)
            view.image.setImageBitmap(frame.bitmap)
            previewReady = true
            frameDescription = plan.mixedFrameDescription(index)
            bind()
        } finally { transfer.getAndSet(null)?.recycle() }
    }

    private fun clearImage() {
        view.image.setImageDrawable(null)
        bitmap?.takeIf { !it.isRecycled }?.recycle()
        bitmap = null
    }

    private fun failure(error: Exception) {
        message = activity.getString(R.string.graphics_error, error.message ?: error.javaClass.simpleName)
        Log.e("CortoGraphics", "Graphic operation failed", error)
    }

    private fun work(refreshAfter: Boolean = true, operation: suspend () -> Unit): Job {
        pause()
        busy = true
        message = activity.getString(R.string.graphics_working)
        bind()
        return activity.lifecycleScope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (active) failure(error) }
            finally {
                busy = false
                bind()
                if (active && refreshAfter && pending == null) refresh()
            }
        }.also { workJob = it }
    }
}
