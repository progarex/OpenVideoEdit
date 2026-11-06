package org.libreframe.app

/** An audio role, not a persisted clip: shared originals retain independent clocks and gains. */
internal data class SequencePcmInput(
    val role: String,
    val sourceId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val gainMilliDb: Int,
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
) {
    val startFrame = SequenceAudioClock.frameAtOrAfter(projectStartUs)
    val frameCount = SequenceAudioClock.sourceFrameCount(sourceStartUs, sourceEndUs)
    val endFrame = startFrame + frameCount
    private val sourceStartFrame = SequenceAudioClock.frameAtOrAfter(sourceStartUs)
    val gainLinear = StrictMath.pow(10.0, gainMilliDb / 20_000.0)
    init {
        require(frameCount > 0 && gainMilliDb in -60_000..12_000)
        val input = SequenceAudioClock.fadeFrames(fadeInUs)
        val output = SequenceAudioClock.fadeFrames(fadeOutUs)
        require((fadeInUs == 0L || input >= 2) && (fadeOutUs == 0L || output >= 2) &&
            input <= frameCount && output <= frameCount - input) {
            "Effective sample-clock fades overlap or contain fewer than two samples; authored times were not changed."
        }
    }
    fun sourceFrame(projectFrame: Long): Long = sourceStartFrame + projectFrame - startFrame
    fun gainAt(projectFrame: Long): Double {
        require(projectFrame in startFrame until endFrame)
        val offset = projectFrame - startFrame
        val input = SequenceAudioClock.fadeFrames(fadeInUs)
        val output = SequenceAudioClock.fadeFrames(fadeOutUs)
        val fade = when {
            input > 0 && offset < input -> offset.toDouble() / (input - 1)
            output > 0 && offset >= frameCount - output -> (frameCount - 1 - offset).toDouble() / (output - 1)
            else -> 1.0
        }
        return gainLinear * fade
    }
}

internal fun supplementalPcmInputs(project: EditProject): List<SequencePcmInput> = buildList {
    project.sequence.videoOverlay?.takeUnless { it.audio.muted }?.let {
        add(SequencePcmInput("OVERLAY", it.sourceId, it.sourceStartUs, it.sourceEndUs,
            it.projectStartUs, it.audio.gainMilliDb))
    }
    listOf(project.sequence.musicTrack, project.sequence.secondMusicTrack).forEachIndexed { slot, track ->
        track?.let {
            add(SequencePcmInput("MUSIC_$slot", it.sourceId, it.sourceStartUs, it.sourceEndUs,
                it.projectStartUs, it.gainMilliDb, it.fadeInUs, it.fadeOutUs))
        }
    }
}

internal fun sequencePcmProfile(project: EditProject): String = when {
    project.hasFourLaneAudio || project.requiresLayeredVideoRender -> SEQUENCE_FOUR_LANE_PCM_PROFILE
    project.hasRetime -> SEQUENCE_RETIME_PCM_PROFILE
    else -> SEQUENCE_AUDIO_PROFILE
}
