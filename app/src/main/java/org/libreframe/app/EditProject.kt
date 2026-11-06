package org.libreframe.app

import java.util.UUID

data class ProjectMediaReference(val id: String, val uri: String, val displayName: String)

data class EditProject(
    val id: String,
    val name: String,
    val sequence: EditSequence,
    val createdAtEpochMillis: Long = System.currentTimeMillis(),
    val updatedAtEpochMillis: Long = createdAtEpochMillis,
) {
    init {
        requireStableId(id)
        require(name.isNotBlank())
    }

    val sources: List<ProjectSource> get() = sequence.sources
    val videoSources: List<ProjectSource> get() = sources.filterNot { source -> sequence.musicTracks.any { it.sourceId == source.id } }
    /** Narrow visual predicate; title/audio edits have separate rendered-export boundaries. */
    val hasVisualEdits: Boolean get() = sequence.canvas != null
    val hasAudioEdits: Boolean get() = sequence.musicTracks.isNotEmpty() || sequence.clips.any { it.audio != ClipAudio() } ||
        sequence.videoOverlay?.audio?.let { it != ClipAudio(muted = true) } == true
    val hasFourLaneAudio: Boolean get() = sequence.secondMusicTrack != null ||
        sequence.videoOverlay?.audio?.let { it != ClipAudio(muted = true) } == true
    val hasRetime: Boolean get() = sequence.clips.any { it.speed != ClipSpeed.NORMAL }
    val hasGraphics: Boolean get() = sequence.graphicOverlays.isNotEmpty()
    val hasCaptions: Boolean get() = sequence.captionTrack != null
    val hasTransition: Boolean get() = sequence.crossDissolve != null
    val hasVideoOverlay: Boolean get() = sequence.videoOverlay != null
    val requiresLayeredVideoRender: Boolean get() = hasVideoOverlay && (hasTransition || sequence.clips.size > 1)
    val referencedMedia: List<ProjectMediaReference> get() =
        sources.map { ProjectMediaReference(it.id, it.uri, it.displayName) } +
            sequence.graphicAssets.map { ProjectMediaReference(it.id, it.uri, it.displayName) }
    /** Includes hidden graphics: visibility never releases source access or permits output aliasing. */
    val renderSourceIds: Set<String> get() = referencedMedia.map { it.id }.toSet()
    val renderSourceUris: Set<String> get() = referencedMedia.map { it.uri }.toSet()
    val requiresPcmPreparation: Boolean get() = hasAudioEdits || hasRetime || requiresLayeredVideoRender
    val requiresRenderedExport: Boolean get() = sequence.clips.size > 1 || hasVisualEdits || sequence.staticTitle != null || requiresPcmPreparation || hasGraphics || hasCaptions || hasTransition || hasVideoOverlay
    val supportsSingleClipWorkflow: Boolean get() = videoSources.size == 1 && sequence.clips.size == 1 && !hasRetime && !hasVideoOverlay
    val sourceUri: String get() = singleSource().uri
    val sourceDisplayName: String get() = singleSource().displayName
    val sourceDurationUs: Long get() = singleSource().durationUs
    val trimStartUs: Long get() = singleClip().sourceStartUs
    val trimEndUs: Long get() = singleClip().sourceEndUs
    val outputDurationUs: Long get() = sequence.durationUs

    fun requireSingleClipWorkflow() {
        require(supportsSingleClipWorkflow) {
            "This sequence requires a qualified sequence editor and renderer. The complete draft is kept; single-clip preview/export is unavailable."
        }
    }

    private fun singleClip(): SequenceClip {
        requireSingleClipWorkflow()
        return sequence.clips.single()
    }

    private fun singleSource(): ProjectSource {
        requireSingleClipWorkflow()
        return sources.single { it.id == sequence.clips.single().sourceId }
    }

    fun withTrim(startUs: Long, endUs: Long): EditProject {
        val clip = singleClip().copy(sourceStartUs = startUs, sourceEndUs = endUs)
        return copy(
            sequence = EditSequence(sequence.id, sources, listOf(clip), sequence.canvas, sequence.staticTitle, sequence.musicTrack,
                sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack),
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
    }

    fun withVisuals(change: VisualChange): EditProject = visualProject(this, change)
    fun withTitle(change: TitleChange): EditProject = titleProject(this, change)
    fun withAudio(change: AudioChange): EditProject = audioProject(this, change)
    fun withGraphics(change: GraphicChange): EditProject = graphicProject(this, change)
    fun withCaptions(change: CaptionChange): EditProject = captionProject(this, change)
    fun withTransition(change: TransitionChange): EditProject = transitionProject(this, change)
    fun withVideoOverlay(change: VideoOverlayChange): EditProject = videoOverlayProject(this, change)

    fun withSource(uri: String, displayName: String, durationUs: Long): EditProject {
        require(durationUs > 0 && displayName.isNotBlank()) { "The replacement source has no usable metadata." }
        val reset = trimStartUs >= durationUs
        val source = singleSource().copy(uri = uri, displayName = displayName, durationUs = durationUs)
        val clip = singleClip().copy(
            sourceStartUs = if (reset) 0 else trimStartUs,
            sourceEndUs = if (reset) durationUs else minOf(trimEndUs, durationUs),
        )
        return copy(
            sequence = EditSequence(sequence.id, sources.map { if (it.id == source.id) source else it },
                listOf(clip), sequence.canvas, sequence.staticTitle, sequence.musicTrack,
                sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack),
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
    }

    companion object {
        fun create(name: String, uri: String, displayName: String, durationUs: Long): EditProject {
            val now = System.currentTimeMillis()
            return singleSource(
                id = UUID.randomUUID().toString(),
                name = name.ifBlank { displayName },
                sourceUri = uri,
                sourceDisplayName = displayName,
                sourceDurationUs = durationUs,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            )
        }

        internal fun singleSource(
            id: String,
            name: String,
            sourceUri: String,
            sourceDisplayName: String,
            sourceDurationUs: Long,
            trimStartUs: Long = 0,
            trimEndUs: Long = sourceDurationUs,
            createdAtEpochMillis: Long,
            updatedAtEpochMillis: Long,
        ): EditProject {
            val source = ProjectSource(legacyNodeId(id, "source"), sourceUri, sourceDisplayName, sourceDurationUs)
            return EditProject(
                id, name,
                EditSequence(
                    legacyNodeId(id, "sequence"), listOf(source),
                    listOf(SequenceClip(legacyNodeId(id, "clip"), source.id, trimStartUs, trimEndUs, 0)),
                ),
                createdAtEpochMillis, updatedAtEpochMillis,
            )
        }
    }
}
