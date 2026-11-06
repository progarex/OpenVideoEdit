package org.libreframe.app.studio.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Platform bindings for [MediaRecorderVoiceRecorder]. The microphone path needs a granted RECORD_AUDIO permission and a
 * real input device, so it is exercised on a device rather than in unit tests.
 */
internal class AndroidRecordingEnvironment(context: Context) : RecordingEnvironment {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var focusRequest: AudioFocusRequest? = null

    override fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun usableSpaceBytes(directory: File): Long = directory.usableSpace

    override fun requestFocus(onLost: () -> Unit): Boolean {
        val manager = audioManager ?: return false
        abandonFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(
                { change ->
                    // Ducking alone does not stop a recording; losing the session does.
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
                },
                mainHandler,
            )
            .build()
        val granted = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) synchronized(this) { focusRequest = request }
        return granted
    }

    override fun abandonFocus() {
        val request = synchronized(this) { focusRequest.also { focusRequest = null } } ?: return
        audioManager?.abandonAudioFocusRequest(request)
    }

    override fun durationUsOf(file: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (ms != null && ms > 0L) ms * 1_000L else null
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Nothing left to free.
            }
        }
    }

    override fun createCapture(): AudioCapture = MediaRecorderCapture(appContext)
}

/** AAC in MPEG-4 (.m4a), 44.1 kHz mono 128 kbps, straight from the microphone. */
internal class MediaRecorderCapture(private val context: Context) : AudioCapture {
    private var recorder: MediaRecorder? = null

    override fun start(output: File, maxDurationMs: Int, maxFileBytes: Long, onInterrupted: (VoiceInterruption) -> Unit) {
        val created = newRecorder()
        recorder = created
        created.setAudioSource(MediaRecorder.AudioSource.MIC)
        created.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        created.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        created.setAudioChannels(CHANNELS)
        created.setAudioSamplingRate(SAMPLE_RATE_HZ)
        created.setAudioEncodingBitRate(BIT_RATE)
        created.setMaxDuration(maxDurationMs)
        created.setMaxFileSize(maxFileBytes)
        created.setOutputFile(output.absolutePath)
        // Callbacks arrive on the main looper because the serial recording thread has none; the recorder re-posts them.
        created.setOnErrorListener { _, _, _ -> onInterrupted(VoiceInterruption.RECORDER_ERROR) }
        created.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED -> onInterrupted(VoiceInterruption.MAX_DURATION)
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> onInterrupted(VoiceInterruption.STORAGE_FULL)
                else -> Unit
            }
        }
        created.prepare()
        created.start()
    }

    override fun stop() {
        recorder?.stop()
    }

    override fun release() {
        recorder?.release()
        recorder = null
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()

    private companion object {
        const val CHANNELS = 1
        const val SAMPLE_RATE_HZ = 44_100
        const val BIT_RATE = 128_000
    }
}
