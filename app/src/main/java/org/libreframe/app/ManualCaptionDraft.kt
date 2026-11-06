package org.libreframe.app

import android.os.Bundle
import java.util.UUID

/** Unaccepted per-cue input, including invalid numbers and unfinished keyboard composition. */
internal data class ManualCaptionDraft(
    val token: EditorWidgetToken,
    val trackId: String,
    val cues: List<EditorTitleDraft>,
    val selectedCueId: String?,
    val operationId: String,
    val adoptDefaultCanvas: Boolean = false,
    val submitted: Boolean = false,
    val projectTime: TitleTextState = TitleTextState(""),
    val projectTimeFocused: Boolean = false,
) {
    val selected: EditorTitleDraft? get() = cues.firstOrNull { it.titleId == selectedCueId }
    val isComposing: Boolean get() = cues.any { it.isComposing } || projectTime.isComposing

    fun change(): CaptionChange {
        require(!isComposing) { "Finish keyboard composition before reviewing manual captions." }
        val parsed = cues.mapIndexed { index, raw ->
            try {
                val title = raw.title()
                CaptionCue(title.id, title.text, title.startUs, title.endUs)
            } catch (error: Exception) {
                throw IllegalArgumentException("Cue ${index + 1}: ${error.message}", error)
            }
        }.sortedBy { it.startUs }
        parsed.zipWithNext().forEachIndexed { index, (left, right) ->
            require(left.endUs <= right.startUs) {
                "Cue ${index + 2} overlaps cue ${index + 1}. Review exact Start and End; no timing was changed."
            }
        }
        val title = cues.firstOrNull()?.title()
        val track = title?.let {
            CaptionTrack(trackId, parsed, CaptionStyle(it.fontSize, it.bold, it.rgb, it.alignment, it.box))
        }
        return CaptionChange(track, CanvasVisual().takeIf { adoptDefaultCanvas && track != null })
    }

    fun matches(review: CaptionReview): Boolean = token.projectId == review.projectId &&
        token.revision == review.expectedRevision && operationId == review.operationId &&
        runCatching { change() == review.change }.getOrDefault(false)

    fun isStale(edit: ProjectEditState): Boolean = token.projectId != edit.project.id ||
        token.revision != edit.revision || token.selectedClipId != edit.selectedClipId

    fun withCue(raw: EditorTitleDraft): ManualCaptionDraft {
        require(raw.token == token && cues.any { it.titleId == raw.titleId })
        val updated = cues.map { old ->
            if (old.titleId == raw.titleId) raw else old.copy(
                numbers = old.numbers + raw.numbers.filterKeys { it != TitleNumber.START && it != TitleNumber.END },
                bold = raw.bold, rgb = raw.rgb, alignment = raw.alignment,
            )
        }
        val changed = cues.zip(updated).any { (old, next) -> !old.sameContent(next) }
        return copy(cues = updated, operationId = if (changed) UUID.randomUUID().toString() else operationId)
    }

    fun add(startUs: Long?, endUs: Long?): ManualCaptionDraft {
        require(cues.size < 32) { "At most 32 manual cues are supported." }
        val style = selected ?: cues.firstOrNull()
        val base = EditorTitleDraft.from(token, null, endUs ?: 0).let { raw ->
            raw.copy(numbers = raw.numbers + mapOf(
                TitleNumber.START to (startUs?.toString() ?: ""),
                TitleNumber.END to (endUs?.toString() ?: ""),
                TitleNumber.LEFT to ".10", TitleNumber.TOP to ".70",
                TitleNumber.WIDTH to ".80", TitleNumber.HEIGHT to ".20",
            ), focusedField = "text")
        }
        val raw = if (style == null) base else base.copy(
            numbers = base.numbers + style.numbers.filterKeys { it != TitleNumber.START && it != TitleNumber.END },
            bold = style.bold, rgb = style.rgb, alignment = style.alignment,
        )
        return copy(cues = cues + raw, selectedCueId = raw.titleId, operationId = UUID.randomUUID().toString())
    }

    fun deleteSelected(): ManualCaptionDraft {
        val index = cues.indexOfFirst { it.titleId == selectedCueId }
        require(index >= 0)
        val remaining = cues.filterIndexed { position, _ -> position != index }
        return copy(cues = remaining, selectedCueId = remaining.getOrNull(index.coerceAtMost(remaining.lastIndex))?.titleId,
            operationId = UUID.randomUUID().toString())
    }

    fun splitAtProjectTime(durationUs: Long, isGraphemeBoundary: (String, Int) -> Boolean): ManualCaptionDraft {
        val track = operationTrack(durationUs)
        val source = requireNotNull(selected) { "Select a manual cue before splitting." }
        val splitUs = projectTime.text.toLongOrNull()
            ?: throw IllegalArgumentException("Enter an exact integer split project time in microseconds.")
        val split = ManualCaptionCueOperations.split(track, selectedCueId, source.text.selectionStart,
            source.text.selectionEnd, splitUs, durationUs, isGraphemeBoundary)
        val leftIndex = split.cues.indexOfFirst { it.id == source.titleId }
        val left = split.cues[leftIndex]
        val right = split.cues[leftIndex + 1]
        fun updated(cue: CaptionCue) = source.copy(
            titleId = cue.id, text = TitleTextState(cue.text),
            numbers = source.numbers + mapOf(TitleNumber.START to cue.startUs.toString(),
                TitleNumber.END to cue.endUs.toString()),
            numberSelections = source.numberSelections - TitleNumber.START - TitleNumber.END,
            generation = source.generation + 1, focusedField = "text",
        )
        return copy(cues = cues.flatMap { if (it.titleId == source.titleId) listOf(updated(left), updated(right)) else listOf(it) },
            operationId = UUID.randomUUID().toString())
    }

    fun mergeWithNext(durationUs: Long): ManualCaptionDraft {
        val track = operationTrack(durationUs)
        val source = requireNotNull(selected) { "Select a manual cue before merging." }
        val index = track.cues.indexOfFirst { it.id == source.titleId }
        val mergedTrack = ManualCaptionCueOperations.mergeWithNext(track, selectedCueId, durationUs)
        val merged = mergedTrack.cues[index]
        val removedId = track.cues[index + 1].id
        val updated = source.copy(text = TitleTextState(merged.text, source.text.text.length),
            numbers = source.numbers + (TitleNumber.END to merged.endUs.toString()),
            numberSelections = source.numberSelections - TitleNumber.END,
            generation = source.generation + 1, focusedField = "text")
        return copy(cues = cues.filterNot { it.titleId == removedId }.map { if (it.titleId == source.titleId) updated else it },
            operationId = UUID.randomUUID().toString())
    }

    private fun operationTrack(durationUs: Long): CaptionTrack {
        require(!submitted) { "Reconcile the submitted caption receipt before splitting or merging." }
        val track = requireNotNull(change().track) { "Select a manual cue first." }
        require(cues.all { raw ->
            val title = raw.title()
            CaptionStyle(title.fontSize, title.bold, title.rgb, title.alignment, title.box) == track.style
        }) { "All cue styles must match the shared style before splitting or merging." }
        requireCaptionIntervals(track, durationUs)
        return track
    }

    fun reconcileAccepted(current: EditorWidgetToken, track: CaptionTrack?): ManualCaptionDraft? {
        if (current.projectId != token.projectId || !runCatching { change().track == track }.getOrDefault(false)) return null
        return copy(token = current, cues = cues.map { it.copy(token = current) },
            submitted = false, adoptDefaultCanvas = false)
    }

    fun toBundle(): Bundle = Bundle().apply {
        putString("project", token.projectId)
        putLong("revision", token.revision)
        putString("clip", token.selectedClipId)
        putLong("widgetGeneration", token.generation)
        putString("track", trackId)
        putString("selected", selectedCueId)
        putString("operation", operationId)
        putBoolean("adoptCanvas", adoptDefaultCanvas)
        putBoolean("submitted", submitted)
        putParcelableArrayList("cues", ArrayList(cues.map { it.toBundle() }))
        putString("projectTime", projectTime.text)
        putIntArray("projectTimeSelection", intArrayOf(projectTime.selectionStart, projectTime.selectionEnd,
            projectTime.composingStart, projectTime.composingEnd))
        putBoolean("projectTimeFocused", projectTimeFocused)
    }

    companion object {
        fun from(token: EditorWidgetToken, track: CaptionTrack?): ManualCaptionDraft = ManualCaptionDraft(
            token, track?.id ?: UUID.randomUUID().toString(),
            track?.cues?.map { EditorTitleDraft.from(token, it.asTitle(track.style), it.endUs) }.orEmpty(),
            track?.cues?.firstOrNull()?.id, UUID.randomUUID().toString(),
        )

        @Suppress("DEPRECATION")
        fun restore(saved: Bundle, current: EditorWidgetToken): ManualCaptionDraft {
            require(saved.get("revision") is Long && saved.get("widgetGeneration") is Long &&
                saved.get("adoptCanvas") is Boolean && saved.get("submitted") is Boolean) {
                "Recovered manual caption transaction is malformed."
            }
            val token = current.copy(projectId = requireNotNull(saved.getString("project")),
                revision = saved.getLong("revision"), selectedClipId = saved.getString("clip"),
                generation = saved.getLong("widgetGeneration"))
            require(token.projectId == current.projectId && token.revision >= 0)
            val rawBundles = requireNotNull(saved.getParcelableArrayList<Bundle>("cues"))
            require(rawBundles.size <= 32)
            val cues = rawBundles.map { EditorTitleDraft.restore(it, token) }
            require(cues.all { it.token == token && it.text.text.length <= 4096 })
            require(cues.map { it.titleId }.distinct().size == cues.size)
            cues.forEach { requireStableId(it.titleId) }
            val track = requireNotNull(saved.getString("track")).also(::requireStableId)
            val selected = saved.getString("selected")
            require(if (cues.isEmpty()) selected == null else cues.any { it.titleId == selected })
            val operation = requireNotNull(saved.getString("operation")).also { require(it.isNotBlank()) }
            val time = requireNotNull(saved.getString("projectTime")).also { require(it.length <= 64) }
            val selection = requireNotNull(saved.getIntArray("projectTimeSelection")).also { require(it.size == 4) }
            return ManualCaptionDraft(token, track, cues, selected, operation, saved.getBoolean("adoptCanvas"),
                saved.getBoolean("submitted"), TitleTextState(time, selection[0], selection[1], selection[2], selection[3]).valid(),
                saved.getBoolean("projectTimeFocused"))
        }
    }
}
