package org.libreframe.app.studio.ui.timeline

import androidx.compose.runtime.Immutable
import org.libreframe.app.studio.domain.edit.DeleteTrack
import org.libreframe.app.studio.domain.edit.ReorderTrack
import org.libreframe.app.studio.domain.edit.SetTrackFlags
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.Selection

internal enum class TrackActionKind { MUTE, SOLO, HIDE, LOCK, MOVE_UP, MOVE_DOWN, DELETE }

/** One entry of a track's overflow menu; also offered as a TalkBack custom action. */
@Immutable
internal data class TrackAction(
    val kind: TrackActionKind,
    val label: String,
    val enabled: Boolean,
    val intent: EditorIntent,
)

/** Everything a track header draws, derived once per project so header composables can be skipped. */
@Immutable
internal data class TrackHeaderModel(
    val trackId: String,
    val type: TrackType,
    val name: String,
    val isMain: Boolean,
    val muted: Boolean,
    val hidden: Boolean,
    val locked: Boolean,
    val solo: Boolean,
    val volume: Float,
    val selected: Boolean,
    val description: String,
    val actions: List<TrackAction>,
)

/** One entry of the add-track menu; [label] already carries the "used/limit" count. */
@Immutable
internal data class AddTrackChoice(val type: TrackType, val label: String, val enabled: Boolean)

internal object AddTrackChoices {
    fun of(project: Project): List<AddTrackChoice> = listOf(
        choice(project, TrackType.OVERLAY_VIDEO, "Overlay", StudioLimits.MAX_OVERLAY_TRACKS),
        choice(project, TrackType.TEXT, "Text", StudioLimits.MAX_TEXT_TRACKS),
        choice(project, TrackType.GRAPHIC, "Stickers", StudioLimits.MAX_GRAPHIC_TRACKS),
        choice(project, TrackType.AUDIO, "Audio", StudioLimits.MAX_AUDIO_TRACKS),
    )

    private fun choice(project: Project, type: TrackType, word: String, limit: Int): AddTrackChoice {
        val used = project.tracks.count { it.type == type }
        return AddTrackChoice(type, "$word ($used/$limit)", enabled = used < limit)
    }
}

internal object TrackActions {
    /**
     * Only flag changes stay enabled on a locked track (so it can be unlocked); structural changes are rejected by
     * the editor on locked tracks, so they are shown disabled instead of failing silently.
     */
    fun forTrack(track: Track, lane: LaneBox?): List<TrackAction> = buildList {
        val id = track.id
        if (track.type.carriesSound()) {
            add(flag(TrackActionKind.MUTE, if (track.muted) "Unmute" else "Mute", SetTrackFlags(id, muted = !track.muted)))
        }
        if (track.type == TrackType.AUDIO) {
            add(flag(TrackActionKind.SOLO, if (track.solo) "Solo off" else "Solo", SetTrackFlags(id, solo = !track.solo)))
        }
        if (track.isVisual) {
            add(flag(TrackActionKind.HIDE, if (track.hidden) "Show" else "Hide", SetTrackFlags(id, hidden = !track.hidden)))
        }
        add(flag(TrackActionKind.LOCK, if (track.locked) "Unlock" else "Lock", SetTrackFlags(id, locked = !track.locked)))
        if (lane?.canMoveUp == true) {
            add(TrackAction(TrackActionKind.MOVE_UP, "Move up", !track.locked, EditorIntent.Edit(ReorderTrack(id, moveUp = true))))
        }
        if (lane?.canMoveDown == true) {
            add(TrackAction(TrackActionKind.MOVE_DOWN, "Move down", !track.locked, EditorIntent.Edit(ReorderTrack(id, moveUp = false))))
        }
        if (!track.isMain) {
            add(TrackAction(TrackActionKind.DELETE, "Delete track", !track.locked, EditorIntent.Edit(DeleteTrack(id))))
        }
    }

    fun headers(project: Project, lanes: LaneLayout, selection: Selection): List<TrackHeaderModel> =
        lanes.lanes.mapNotNull { lane ->
            val track = project.track(lane.trackId) ?: return@mapNotNull null
            TrackHeaderModel(
                trackId = track.id,
                type = track.type,
                name = TrackNaming.displayName(project, track),
                isMain = track.isMain,
                muted = track.muted,
                hidden = track.hidden,
                locked = track.locked,
                solo = track.solo,
                volume = track.volume,
                selected = selection.trackId == track.id,
                description = TimelineText.trackDescription(project, track),
                actions = forTrack(track, lane),
            )
        }

    private fun flag(kind: TrackActionKind, label: String, command: SetTrackFlags) =
        TrackAction(kind, label, enabled = true, intent = EditorIntent.Edit(command))
}
