package org.libreframe.app.studio.presentation

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.port.GraphicProbeResult
import org.libreframe.app.studio.domain.usecase.EditPlan
import org.libreframe.app.studio.domain.usecase.SkippedImport
import kotlin.coroutines.cancellation.CancellationException

/**
 * Turns picker results into edits. Probing and planning run off the main thread against a snapshot taken when the
 * import starts (the editor refuses other edits meanwhile); the resulting command always goes through the
 * [EditorCore.editor], so the whole import is one undo step and the 60:00 cap is enforced there.
 */
internal class MediaImporter(
    private val core: EditorCore,
    private val playback: PlaybackController,
) {
    private var job: Job? = null

    fun import(kind: PickerKind, uris: List<String>) {
        if (uris.isEmpty()) return
        if (job?.isActive == true || core.current.busyMessage != null) {
            core.snackbar("Please wait for the current import to finish.")
            return
        }
        val project = core.current.project
        val playheadUs = core.playhead.positionUs
        core.update { it.copy(busyMessage = busyMessage(kind, uris.size)) }
        job = core.scope.launch {
            try {
                val plan = withContext(core.deps.ioDispatcher) {
                    uris.forEach { runCatching { core.deps.persistReadGrant(it) } }
                    plan(kind, project, uris, playheadUs)
                }
                apply(kind, uris, plan)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                core.snackbar("Couldn't add that file. Please try again.")
            } finally {
                core.update { it.copy(busyMessage = null) }
            }
        }
    }

    private suspend fun plan(kind: PickerKind, project: Project, uris: List<String>, playheadUs: Long): EditPlan = when (kind) {
        PickerKind.VIDEOS_APPEND -> core.planner.appendVideos(project, uris)
        PickerKind.VIDEOS_AT_PLAYHEAD -> core.planner.appendVideos(project, uris, insertAtUs = playheadUs)
        PickerKind.OVERLAY_VIDEO -> core.planner.addOverlay(project, uris.first(), playheadUs)
        PickerKind.AUDIO_FILE -> core.planner.addAudio(project, uris.first(), playheadUs)
        PickerKind.STICKER_FILE -> planGraphic(GraphicKind.STICKER, project, uris.first(), playheadUs)
        PickerKind.PICTURE -> planGraphic(GraphicKind.PICTURE, project, uris.first(), playheadUs)
    }

    /** Probes the image header (size limits, orientation) before the clip exists, so a bad file never reaches the model. */
    private suspend fun planGraphic(kind: GraphicKind, project: Project, uri: String, playheadUs: Long): EditPlan =
        when (val probe = core.deps.graphicProbe.probe(uri)) {
            is GraphicProbeResult.Ok -> core.planner.addGraphic(
                project,
                GraphicContent(
                    kind = kind,
                    uri = uri,
                    widthPx = probe.widthPx,
                    heightPx = probe.heightPx,
                    sourceBytes = probe.sizeBytes,
                ),
                playheadUs,
                label = probe.displayName,
            )
            is GraphicProbeResult.Failed -> EditPlan(
                command = null,
                skipped = listOf(SkippedImport(uri, probe.reason.ifBlank { "Couldn't open that image." })),
            )
        }

    private fun apply(kind: PickerKind, uris: List<String>, plan: EditPlan) {
        val videos = kind == PickerKind.VIDEOS_APPEND || kind == PickerKind.VIDEOS_AT_PLAYHEAD
        val requested = if (videos) uris.size else 1
        val command = plan.command
        if (command == null) {
            report(requested, added = 0, plan)
            if (plan.rejection is Rejection.DurationCapExceeded) core.haptic(HapticKind.LIMIT_REACHED)
            return
        }
        // A rejection from the editor itself (for example the cap) is already on screen; nothing was added.
        if (core.execute(command) !is EditOutcome.Applied) return

        val skipped = plan.skipped.mapTo(HashSet()) { it.uri }
        core.markReadable(uris.filterNot { it in skipped })
        plan.addedClipIds.firstOrNull()?.let { clipId ->
            core.current.project.trackOf(clipId)?.let { core.selectClip(it.id, clipId) }
        }
        if (videos) plan.firstStartUs?.let { playback.seek(it, scrubbing = false) }
        report(requested, plan.addedClipIds.size, plan)
        if (plan.rejection is Rejection.DurationCapExceeded) core.haptic(HapticKind.LIMIT_REACHED)
    }

    private fun report(requested: Int, added: Int, plan: EditPlan) {
        val message = ImportReport.message(requested, added, plan.skipped, plan.rejection)
            ?: "Nothing was added.".takeIf { added == 0 }
        message?.let { core.snackbar(it) }
    }

    private fun busyMessage(kind: PickerKind, count: Int): String = when (kind) {
        PickerKind.VIDEOS_APPEND, PickerKind.VIDEOS_AT_PLAYHEAD ->
            if (count == 1) "Importing video\u2026" else "Importing $count videos\u2026"
        PickerKind.OVERLAY_VIDEO -> "Adding overlay\u2026"
        PickerKind.AUDIO_FILE -> "Adding audio\u2026"
        PickerKind.STICKER_FILE -> "Adding sticker\u2026"
        PickerKind.PICTURE -> "Adding picture\u2026"
    }
}
