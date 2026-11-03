package org.libreframe.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal enum class AudioAuditionPhase { READY, PLAYING, PAUSED, ENDED, STOPPING, CLOSED, FAILED }
internal data class AudioAuditionState(
    val phase: AudioAuditionPhase, val projectPositionUs: Long, val message: String? = null,
)
internal interface PreparedAudioAudition : Closeable {
    val durationUs: Long
    val analysis: AudioMixAnalysis
    val state: StateFlow<AudioAuditionState>
    fun play(startUs: Long = 0, endUs: Long = durationUs)
    fun pause()
    fun stop()
}

internal class SequenceAudioAudition(context: Context) {
    private val context = if (context is android.app.Activity) context.applicationContext else context
    fun prepare(
        review: AudioReview, isCancelled: () -> Boolean, isForeground: () -> Boolean,
    ): PreparedAudioAudition = prepare(review, null, isCancelled, isForeground)

    fun prepare(
        review: AudioReview, trace: SequenceRenderTrace?, isCancelled: () -> Boolean, isForeground: () -> Boolean,
    ): PreparedAudioAudition {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Audio preparation requires a worker thread." }
        require(review.canAudition && review.candidate != null && review.plan != null && review.analysis != null)
        val resourceTrace = trace ?: SequenceRenderSession.currentTrace()
        val requested = resourceTrace?.cancellation(isCancelled) ?: isCancelled
        val cancelled = { requested() || !isForeground() }
        checkExportCancellation(cancelled)
        requireCurrentReview(context, review)
        val workspace = RenderWorkspace(UUID.randomUUID().toString(), review.candidate.sources.map { it.id })
        val files = RenderWorkspaceFiles(context, workspace, ROOT, resourceTrace)
        val pinStore = ExportJobStore(context)
        val pinId = "audition-${UUID.randomUUID()}"
        var pin: Closeable? = null
        var sources: PreparedRenderSources? = null
        var track: AudioTrack? = null
        val lease = SequenceRenderSession.acquire(resourceTrace)
        return lease.withOwner {
        try {
            pinStore.pinSourceUris(pinId, review.candidate.sources.map { it.uri }.toSet())
            pin = Closeable { pinStore.unpinSources(pinId) }
            SequenceRenderSession.pin(workspace.jobId)
            reconcileOrphans(context)
            val preparedSources = files.prepareForPreview(review.plan, cancelled)
            sources = preparedSources
            val audio = SequenceAudioPreparation.prepare(review.plan, preparedSources, files, cancelled)
            require(audio.analysis == review.analysis && audio.file != null && !audio.analysis.hasClipping)
            checkExportCancellation(cancelled)
            requireCurrentReview(context, review)
            val channelMask = if (audio.analysis.outputChannels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minimum = AudioTrack.getMinBufferSize(48_000, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            require(minimum > 0) { "Audio route does not support qualified PCM16/48000 playback." }
            val bufferBytes = maxOf(minimum, SequenceAudioClock.BLOCK_FRAMES * audio.analysis.outputChannels * 4)
            require(bufferBytes <= 256 * 1024) { "Audio route buffer exceeds the bounded audition profile." }
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val preparedTrack = AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48_000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(channelMask).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(bufferBytes).build()
            track = preparedTrack
            resourceTrace?.acquired("auditionTrack")
            require(preparedTrack.state == AudioTrack.STATE_INITIALIZED)
            checkExportCancellation(cancelled)
            resourceTrace?.checkpoint(SequenceRenderPhase.AUDITION)
            checkExportCancellation(cancelled)
            return@withOwner NativeAudioAudition(context, review, audio, preparedTrack, attributes, preparedSources, files,
                workspace, lease, requireNotNull(pin), isForeground, requested, resourceTrace)
        } catch (error: Throwable) {
            try {
                track?.release()
                if (track != null) resourceTrace?.released("auditionTrack")
            } catch (close: Throwable) {
                SequenceRenderSession.poison()
                error.addSuppressed(close)
                throw IOException("Audition preparation could not release its native audio owner; pins/workspace retained at ${files.directory}.", error)
            }
            try { sources?.close() } catch (close: Throwable) {
                SequenceRenderSession.poison()
                error.addSuppressed(close)
                throw IOException("Audition preparation could not close original descriptors; pins retained at ${files.directory}.", error)
            }
            if (SequenceRenderSession.isPoisoned()) {
                throw IOException("Unacknowledged audio owner; pins/workspace retained at ${files.directory}.", error)
            }
            SequenceRenderSession.unpin(workspace.jobId)
            var cleanupFailure: Throwable? = null
            try { cleanupOwned(files) } catch (close: Throwable) {
                cleanupFailure = close
                error.addSuppressed(close)
            }
            try { pin?.close() } catch (close: Throwable) {
                cleanupFailure = close
                error.addSuppressed(close)
            } finally { lease.close() }
            if (cleanupFailure != null) {
                throw IOException("Audition preparation cleanup failed; owned workspace/source pin $pinId at ${files.directory}.", error)
            }
            throw error
        }
        }
    }

    companion object {
        internal const val ROOT = "sequence-audio-audition-v1"
        @Synchronized
        internal fun cleanupOwned(files: RenderWorkspaceFiles) = files.cleanup()
        @Synchronized
        fun reconcileOrphans(context: Context) {
            val root = File(context.cacheDir.canonicalFile, ROOT)
            if (!root.exists()) return
            require(root.canonicalFile == root.absoluteFile && root.isDirectory) { "Audition root is not an owned plain directory: $root" }
            val entries = requireNotNull(root.listFiles()) { "Cannot inspect interrupted audition workspaces: $root" }
            require(entries.size <= 16) { "Audition reconciliation exceeds its bounded directory budget: $root" }
            entries.forEach { directory ->
                require(directory.isDirectory && directory.canonicalFile == directory.absoluteFile) { "Unrecognized audition path kept: $directory" }
                requireStableId(directory.name)
                if (!SequenceRenderSession.isPinned(directory.name)) {
                    val marker = File(directory, "owner.json")
                    require(marker.isFile && marker.canonicalFile == marker.absoluteFile && marker.length() in 1..1024) {
                        "Unrecognized interrupted audition ownership kept: $directory"
                    }
                    val workspace = RenderWorkspaceJson.decode(marker.readText(Charsets.UTF_8))
                    require(workspace.jobId == directory.name) { "Interrupted audition identity differs: $directory" }
                    cleanupOwned(RenderWorkspaceFiles(context, workspace, ROOT, trace = null))
                }
            }
        }
    }
}

private fun requireCurrentReview(context: Context, review: AudioReview) {
    val current = ProjectStore(context).readEditState(review.projectId)
    require(current != null && (current.revision == review.expectedRevision ||
        current.project == review.candidate && current.revision == review.plan?.projectRevision)) {
        "Audio audition review is stale; prepare the current retained proposal again."
    }
}

private class NativeAudioAudition(
    private val context: Context,
    private val review: AudioReview,
    audio: PreparedSequenceAudio,
    private val track: AudioTrack,
    attributes: AudioAttributes,
    private val sources: PreparedRenderSources,
    private val files: RenderWorkspaceFiles,
    private val workspace: RenderWorkspace,
    private val lease: Closeable,
    private val sourcePin: Closeable,
    private val isForeground: () -> Boolean,
    private val isCancelled: () -> Boolean,
    private val trace: SequenceRenderTrace?,
) : PreparedAudioAudition {
    override val durationUs: Long = requireNotNull(review.candidate).outputDurationUs
    override val analysis: AudioMixAnalysis = audio.analysis
    private val mutableState = MutableStateFlow(AudioAuditionState(AudioAuditionPhase.READY, 0))
    override val state = mutableState.asStateFlow()
    private val input: RandomAccessFile
    private val thread = HandlerThread("CortoAudioAudition")
    private val handler: Handler
    private val manager = context.getSystemService(AudioManager::class.java)
    private val closing = AtomicBoolean()
    private val bytesPerFrame = analysis.outputChannels * 2
    private val block = ByteArray(SequenceAudioClock.BLOCK_FRAMES * bytesPerFrame)
    private var cursor = 0L
    private var end = analysis.frameCount
    private var start = 0L
    private var playing = false
    private var focusHeld = false
    private var receiverRegistered = false
    private val focus: AudioFocusRequest
    init {
        input = RandomAccessFile(requireNotNull(audio.file), "r")
        trace?.acquired("auditionInput")
        var threadStarted = false
        try {
            thread.start()
            threadStarted = true
            trace?.acquired("engineOwner")
            handler = Handler(thread.looper)
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener({ change ->
                    if (change != AudioManager.AUDIOFOCUS_GAIN) command {
                        pauseInternal("Audio focus lost. Press Listen to restart explicitly.")
                    }
                }, handler).build()
            trace?.pcmAcquired(block.size.toLong())
        } catch (error: Throwable) {
            try {
                input.close()
                trace?.released("auditionInput")
            } catch (close: Throwable) { SequenceRenderSession.poison(); error.addSuppressed(close) }
            if (threadStarted) {
                thread.quitSafely()
                try {
                    thread.join(5_000)
                    if (thread.isAlive) SequenceRenderSession.poison() else trace?.released("engineOwner")
                } catch (close: InterruptedException) {
                    SequenceRenderSession.poison()
                    Thread.currentThread().interrupt()
                    error.addSuppressed(close)
                }
            }
            throw error
        }
    }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            command { pauseInternal("Audio route changed. Press Listen to restart explicitly.") }
        }
    }
    private val pump = object : Runnable {
        override fun run() {
            if (!playing || closing.get()) return
            try {
                if (!isForeground()) { pauseInternal("Audition paused outside the foreground."); return }
                checkExportCancellation(isCancelled)
                if (cursor < end) {
                    val frames = minOf(SequenceAudioClock.BLOCK_FRAMES.toLong(), end - cursor).toInt()
                    input.seek(44 + cursor * bytesPerFrame)
                    input.readFully(block, 0, frames * bytesPerFrame)
                    val written = track.write(block, 0, frames * bytesPerFrame, AudioTrack.WRITE_NON_BLOCKING)
                    require(written >= 0 && written % bytesPerFrame == 0) { "AudioTrack refused complete PCM frames: $written" }
                    cursor += written / bytesPerFrame
                    trace?.processedBlock(frames)
                    trace?.checkpoint(SequenceRenderPhase.AUDITION)
                }
                val consumed = minOf(end - start, track.playbackHeadPosition.toLong() and 0xffff_ffffL)
                val position = minOf(durationUs, SequenceAudioClock.timeUs(start + consumed))
                mutableState.value = AudioAuditionState(AudioAuditionPhase.PLAYING, position)
                if (cursor == end && consumed >= end - start) {
                    playing = false; track.stop(); abandonFocus()
                    mutableState.value = AudioAuditionState(AudioAuditionPhase.ENDED, minOf(durationUs, SequenceAudioClock.timeUs(end)))
                } else handler.postDelayed(this, 10)
            } catch (error: Throwable) { fail(error) }
        }
    }
    override fun play(startUs: Long, endUs: Long) = command {
        checkExportCancellation(isCancelled)
        require(isForeground()) { "Audio Listen is available only in the foreground." }
        requireCurrentReview(context, review)
        require(startUs >= 0 && endUs > startUs && endUs <= durationUs)
        stopInternal()
        start = SequenceAudioClock.frameAtOrAfter(startUs)
        end = SequenceAudioClock.frameAtOrAfter(endUs)
        require(end > start && end <= analysis.frameCount)
        cursor = start
        if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw IOException("Audio focus was not granted; nothing was played.")
        }
        focusHeld = true
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        track.play(); playing = true
        mutableState.value = AudioAuditionState(AudioAuditionPhase.PLAYING, startUs)
        handler.post(pump)
    }
    override fun pause() = command { pauseInternal(null) }
    override fun stop() = command {
        stopInternal()
        mutableState.value = AudioAuditionState(AudioAuditionPhase.READY, 0)
    }
    private fun pauseInternal(message: String?) {
        playing = false
        handler.removeCallbacks(pump)
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
        abandonFocus()
        mutableState.value = AudioAuditionState(AudioAuditionPhase.PAUSED, mutableState.value.projectPositionUs, message)
    }
    private fun stopInternal() {
        playing = false; handler.removeCallbacks(pump)
        if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
        track.flush(); abandonFocus()
    }
    private fun abandonFocus() {
        if (focusHeld) { manager.abandonAudioFocusRequest(focus); focusHeld = false }
    }
    private fun fail(error: Throwable) {
        try { stopInternal() } catch (close: Throwable) { error.addSuppressed(close) }
        mutableState.value = AudioAuditionState(AudioAuditionPhase.FAILED, mutableState.value.projectPositionUs,
            error.message ?: error.javaClass.simpleName)
    }
    private fun command(action: () -> Unit) {
        if (closing.get()) return
        handler.post { if (!closing.get()) try { action() } catch (error: Throwable) { fail(error) } }
    }
    override fun close() {
        check(Looper.myLooper() != Looper.getMainLooper() && Looper.myLooper() != thread.looper) {
            "Audio cleanup must run off the UI/audio owner thread."
        }
        if (!closing.compareAndSet(false, true)) return
        mutableState.value = mutableState.value.copy(phase = AudioAuditionPhase.STOPPING)
        var failure: Throwable? = null
        fun cleanup(action: () -> Unit) {
            try { action() } catch (error: Throwable) {
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        val shutdown = FutureTask<Unit> {
            handler.removeCallbacksAndMessages(null)
            cleanup { stopInternal() }
            cleanup { if (receiverRegistered) { context.unregisterReceiver(noisy); receiverRegistered = false } }
            cleanup {
                try {
                    track.release()
                    trace?.released("auditionTrack")
                } catch (error: Throwable) { SequenceRenderSession.poison(); throw error }
            }
            cleanup {
                try {
                    input.close()
                    trace?.released("auditionInput")
                } catch (error: Throwable) { SequenceRenderSession.poison(); throw error }
            }
        }
        try {
            if (!handler.post(shutdown)) {
                SequenceRenderSession.poison()
                throw IOException("Audio owner refused shutdown; pins/workspace retained at ${files.directory}.")
            }
            shutdown.get(10, TimeUnit.SECONDS)
            thread.quitSafely(); thread.join(5_000)
            if (thread.isAlive) {
                SequenceRenderSession.poison()
                throw IOException("Audio owner did not terminate; pins retained at ${files.directory}.")
            }
            trace?.released("engineOwner")
            trace?.pcmReleased(block.size.toLong())
            cleanup { sources.close() }
            if (SequenceRenderSession.isPoisoned()) {
                throw IOException("Audio release was not acknowledged; pins/workspace retained at ${files.directory}.", failure)
            }
            SequenceRenderSession.unpin(workspace.jobId)
            cleanup { SequenceAudioAudition.cleanupOwned(files) }
            cleanup { sourcePin.close() }
            cleanup { lease.close() }
            failure?.let { throw IOException("Audition cleanup failed at ${files.directory}: ${it.message}", it) }
            mutableState.value = mutableState.value.copy(phase = AudioAuditionPhase.CLOSED)
        } catch (error: java.util.concurrent.TimeoutException) {
            SequenceRenderSession.poison()
            throw IOException("Audio owner did not acknowledge cleanup; workspace/pins retained at ${files.directory}.", error)
        } catch (error: InterruptedException) {
            SequenceRenderSession.poison()
            Thread.currentThread().interrupt()
            throw IOException("Audio cleanup was interrupted; workspace/pins retained at ${files.directory}.", error)
        } catch (error: java.util.concurrent.ExecutionException) {
            SequenceRenderSession.poison()
            throw IOException("Audio owner failed to acknowledge cleanup; workspace/pins retained at ${files.directory}.",
                error.cause ?: error)
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(phase = AudioAuditionPhase.FAILED, message = error.message)
            throw error
        } finally { thread.quitSafely() }
    }
}
