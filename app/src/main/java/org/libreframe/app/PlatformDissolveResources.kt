package org.libreframe.app

import java.util.Collections

internal data class PlatformDissolveResourceSnapshot(
    val activeDecoders: Int,
    val peakDecoders: Int,
    val activeEncoders: Int,
    val peakEncoders: Int,
    val decoderInitializations: Map<String, Int>,
    val allResourcesReleased: Boolean,
    val compositor: DissolveEglSnapshot?,
    val activeAudioDecoders: Int = 0,
    val peakAudioDecoders: Int = 0,
    val activeAudioEncoders: Int = 0,
    val peakAudioEncoders: Int = 0,
    val activeAudioExtractors: Int = 0,
    val peakAudioExtractors: Int = 0,
    val peakTotalDecoders: Int = 0,
    val peakTotalEncoders: Int = 0,
    val audioDecoderInitializations: Map<String, Int> = emptyMap(),
    val nativeAudioCleanupUncertain: Boolean = false,
)

internal class PlatformDissolveResources(private val layeredVideo: Boolean = false) {
    private var decoders = 0
    private var peakDecoders = 0
    private var encoders = 0
    private var peakEncoders = 0
    private val initializations = linkedMapOf<String, Int>()
    private var finished = false
    private var compositor: DissolveEglSnapshot? = null
    private var audioDecoders = 0
    private var peakAudioDecoders = 0
    private var audioEncoders = 0
    private var peakAudioEncoders = 0
    private var audioExtractors = 0
    private var peakAudioExtractors = 0
    private var peakTotalDecoders = 0
    private var peakTotalEncoders = 0
    private val audioInitializations = linkedMapOf<String, Int>()
    private var nativeAudioCleanupUncertain = false

    @Synchronized fun decoderCreated(sourceId: String) {
        check(!finished && audioDecoders == 0 && audioEncoders == 0 &&
            decoders < (if (layeredVideo) 3 else 2) && sourceId !in initializations) {
            "PLATFORM_DISSOLVE_DECODER_BUDGET: Profile decoder-role cap exceeded or a role was initialized twice."
        }
        initializations[sourceId] = 1
        decoders++
        peakDecoders = maxOf(peakDecoders, decoders)
        peakTotalDecoders = maxOf(peakTotalDecoders, decoders + audioDecoders)
    }

    @Synchronized fun decoderReleased() {
        check(decoders > 0)
        decoders--
    }

    @Synchronized fun encoderCreated() {
        check(!finished && audioEncoders == 0 && audioDecoders == 0 && encoders == 0 && peakEncoders == 0)
        encoders++
        peakEncoders = 1
        peakTotalEncoders = maxOf(peakTotalEncoders, encoders + audioEncoders)
    }

    @Synchronized fun encoderReleased() {
        check(encoders == 1)
        encoders--
    }

    @Synchronized fun compositorSnapshot(value: DissolveEglSnapshot) { compositor = value }

    @Synchronized fun audioDecoderCreated(sourceId: String) {
        check(!finished && decoders == 0 && encoders == 0 && audioEncoders == 0 &&
            audioDecoders == 0 && sourceId !in audioInitializations)
        audioInitializations[sourceId] = 1
        audioDecoders++
        peakAudioDecoders = maxOf(peakAudioDecoders, audioDecoders)
        peakTotalDecoders = maxOf(peakTotalDecoders, decoders + audioDecoders)
    }

    @Synchronized fun audioDecoderReleased() { check(audioDecoders == 1); audioDecoders-- }
    @Synchronized fun audioExtractorCreated() {
        check(!finished && audioExtractors == 0)
        audioExtractors++
        peakAudioExtractors = maxOf(peakAudioExtractors, audioExtractors)
    }
    @Synchronized fun audioExtractorReleased() { check(audioExtractors == 1); audioExtractors-- }
    @Synchronized fun requireAudioEncodingStage() {
        check(!finished && decoders == 0 && encoders == 0 && audioDecoders == 0 && audioEncoders == 0)
        check(compositor == null || compositor!!.closed && !compositor!!.nativeCleanupUncertain)
    }
    @Synchronized fun audioEncoderCreated() {
        requireAudioEncodingStage()
        check(peakAudioEncoders == 0)
        audioEncoders++
        peakAudioEncoders = 1
        peakTotalEncoders = maxOf(peakTotalEncoders, encoders + audioEncoders)
    }
    @Synchronized fun audioEncoderReleased() { check(audioEncoders == 1); audioEncoders-- }
    @Synchronized fun audioCleanupUncertain() { nativeAudioCleanupUncertain = true }

    @Synchronized fun finish() {
        check(decoders == 0 && encoders == 0 && audioDecoders == 0 && audioEncoders == 0 && audioExtractors == 0 &&
            !nativeAudioCleanupUncertain)
        check(compositor == null || compositor!!.closed && !compositor!!.nativeCleanupUncertain)
        compositor?.let {
            check(it.currentOverlayTextures == 0 && it.currentGraphicBitmaps == 0 &&
                it.currentGraphicTextures == 0 && it.currentGraphicBitmapBytes == 0L &&
                it.currentGraphicTextureBytes == 0L && it.currentTitleBitmaps == 0 &&
                it.currentCaptionBitmaps == 0 && it.currentTextTextures == 0 &&
                it.currentTextBitmapBytes == 0L && it.currentTextTextureBytes == 0L)
        }
        finished = true
    }

    @Synchronized fun snapshot() = PlatformDissolveResourceSnapshot(
        decoders, peakDecoders, encoders, peakEncoders,
        Collections.unmodifiableMap(LinkedHashMap(initializations)), finished, compositor,
        audioDecoders, peakAudioDecoders, audioEncoders, peakAudioEncoders, audioExtractors, peakAudioExtractors,
        peakTotalDecoders, peakTotalEncoders, Collections.unmodifiableMap(LinkedHashMap(audioInitializations)),
        nativeAudioCleanupUncertain,
    )

    companion object {
        @Volatile private var current: PlatformDissolveResources? = null
        internal fun track(resources: PlatformDissolveResources) { current = resources }
        fun snapshot(): PlatformDissolveResourceSnapshot = current?.snapshot()
            ?: PlatformDissolveResourceSnapshot(0, 0, 0, 0, emptyMap(), true, null)
    }
}
