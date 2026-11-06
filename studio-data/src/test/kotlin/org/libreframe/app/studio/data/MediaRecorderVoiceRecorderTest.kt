package org.libreframe.app.studio.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

private class FakeCapture : AudioCapture {
    var output: File? = null
    var maxDurationMs = 0
    var maxFileBytes = 0L
    var interrupt: (VoiceInterruption) -> Unit = {}
    var failOnStart = false
    var failOnStop = false
    var fileBytes = 2_048
    var stops = 0
    var releases = 0

    override fun start(output: File, maxDurationMs: Int, maxFileBytes: Long, onInterrupted: (VoiceInterruption) -> Unit) {
        if (failOnStart) throw IllegalStateException("microphone busy")
        this.output = output
        this.maxDurationMs = maxDurationMs
        this.maxFileBytes = maxFileBytes
        interrupt = onInterrupted
        output.writeBytes(ByteArray(fileBytes))
    }

    override fun stop() {
        stops++
        if (failOnStop) throw IllegalStateException("stop failed")
    }

    override fun release() {
        releases++
    }
}

private class FakeEnvironment : RecordingEnvironment {
    var permission = true
    var usableBytes = 500L * 1024 * 1024
    var focusGranted = true
    var focusRequests = 0
    var focusAbandons = 0
    var loseFocus: () -> Unit = {}
    var durationUs: Long? = 3_000_000L
    var configure: (FakeCapture) -> Unit = {}
    val captures = mutableListOf<FakeCapture>()

    override fun hasPermission() = permission

    override fun usableSpaceBytes(directory: File) = usableBytes

    override fun requestFocus(onLost: () -> Unit): Boolean {
        focusRequests++
        loseFocus = onLost
        return focusGranted
    }

    override fun abandonFocus() {
        focusAbandons++
    }

    override fun durationUsOf(file: File) = durationUs

    override fun createCapture(): AudioCapture = FakeCapture().also {
        configure(it)
        captures += it
    }
}

private class InterruptionCase(val reason: VoiceInterruption, val trigger: (FakeCapture) -> Unit)

@OptIn(ExperimentalCoroutinesApi::class)
class MediaRecorderVoiceRecorderTest {
    @get:Rule
    val scratch = ScratchDir()

    private val environment = FakeEnvironment()
    private var elapsed = 10_000L

    private fun dir() = File(scratch.root, "recordings")

    private fun recorder(serial: CoroutineDispatcher = Dispatchers.Unconfined) =
        MediaRecorderVoiceRecorder(
            directory = dir(),
            environment = environment,
            serial = serial,
            wallClockMs = { 1_700_000_000_000L },
            elapsedMs = { elapsed },
        )

    private fun files() = dir().listFiles()?.toList().orEmpty()

    private fun pruneNow(referenced: List<String> = emptyList()) = RecordingFiles.prune(
        dir(),
        referenced,
        nowMs = System.currentTimeMillis() + 3_600_000L,
        graceMs = 0L,
    )

    @Test
    fun startNeedsTheMicrophonePermission() = runBlocking<Unit> {
        environment.permission = false
        val recorder = recorder()

        assertFalse(recorder.start())

        assertFalse(recorder.isRecording.value)
        assertTrue(environment.captures.isEmpty())
        assertEquals(0, environment.focusRequests)
    }

    @Test
    fun startNeedsEnoughFreeStorage() = runBlocking<Unit> {
        environment.usableBytes = 10L * 1024 * 1024
        val recorder = recorder()

        assertFalse(recorder.start())

        assertTrue(files().isEmpty())
        assertTrue(environment.captures.isEmpty())
    }

    @Test
    fun aDeniedAudioFocusLeavesNothingBehind() = runBlocking<Unit> {
        environment.focusGranted = false
        val recorder = recorder()

        assertFalse(recorder.start())

        assertFalse(recorder.isRecording.value)
        assertTrue(files().isEmpty())
        assertTrue(environment.captures.isEmpty())
    }

    @Test
    fun aCaptureThatFailsToStartReleasesEverything() = runBlocking<Unit> {
        environment.configure = { it.failOnStart = true }
        val recorder = recorder()

        assertFalse(recorder.start())

        val capture = environment.captures.single()
        assertEquals(1, capture.releases)
        assertEquals(1, environment.focusAbandons)
        assertFalse(recorder.isRecording.value)
        assertTrue(files().isEmpty())
    }

    @Test
    fun theCaptureIsBoundedByDurationAndByTheSpaceLeft() = runBlocking<Unit> {
        environment.usableBytes = 20L * 1024 * 1024
        val recorder = recorder()
        assertTrue(recorder.start())
        val capture = environment.captures.single()
        assertEquals(12L * 1024 * 1024, capture.maxFileBytes)
        assertEquals(60 * 60_000, capture.maxDurationMs)
        recorder.cancel()

        environment.usableBytes = 4L * 1024 * 1024 * 1024
        assertTrue(recorder.start())
        assertEquals(96L * 1024 * 1024, environment.captures.last().maxFileBytes)
        recorder.cancel()
    }

    @Test
    fun stopHandsOverTheFinishedTake() = runBlocking<Unit> {
        val recorder = recorder()
        assertTrue(recorder.start())
        assertTrue(recorder.isRecording.value)
        assertNull(recorder.interruption.value)
        assertEquals("a take being recorded is protected from pruning", 0, pruneNow())
        elapsed += 3_000

        val voice = recorder.stop()

        assertNotNull(voice)
        val file = environment.captures.single().output!!
        assertEquals(RecordingFiles.uriOf(file), voice!!.uri)
        assertEquals(3_000_000L, voice.durationUs)
        assertTrue(file.isFile)
        assertFalse(recorder.isRecording.value)
        assertEquals(1, environment.captures.single().stops)
        assertEquals(1, environment.captures.single().releases)
        assertEquals(1, environment.focusAbandons)
        assertEquals("a referenced take survives pruning", 0, pruneNow(listOf(voice.uri)))
        assertEquals("an unreferenced old take is pruned once handed over", 1, pruneNow())
    }

    @Test
    fun aTakeShorterThanHalfASecondIsDiscarded() = runBlocking<Unit> {
        environment.durationUs = 400_000L
        val recorder = recorder()
        assertTrue(recorder.start())

        assertNull(recorder.stop())

        assertTrue(files().isEmpty())
        assertFalse(recorder.isRecording.value)
    }

    @Test
    fun theWallClockDurationIsUsedOnlyAfterACleanStop() = runBlocking<Unit> {
        environment.durationUs = null
        val recorder = recorder()
        assertTrue(recorder.start())
        elapsed += 2_000
        assertEquals(2_000_000L, recorder.stop()!!.durationUs)

        environment.configure = { it.failOnStop = true }
        assertTrue(recorder.start())
        elapsed += 2_000
        assertNull(recorder.stop())
        assertEquals("only the first take remains", 1, files().size)
    }

    @Test
    fun cancelDeletesTheTakeAndReleasesTheMicrophone() = runBlocking<Unit> {
        val recorder = recorder()
        assertTrue(recorder.start())

        recorder.cancel()

        val capture = environment.captures.single()
        assertEquals(1, capture.releases)
        assertEquals(1, environment.focusAbandons)
        assertFalse(recorder.isRecording.value)
        assertTrue(files().isEmpty())
        assertNull(recorder.stop())
    }

    @Test
    fun stoppingWhenNothingIsRecordingReturnsNull() = runBlocking<Unit> {
        val recorder = recorder()
        assertNull(recorder.stop())
        recorder.cancel()
        assertFalse(recorder.isRecording.value)
    }

    @Test
    fun aSecondStartWhileRecordingIsRefused() = runBlocking<Unit> {
        val recorder = recorder()
        assertTrue(recorder.start())

        assertFalse(recorder.start())

        assertTrue(recorder.isRecording.value)
        assertEquals(1, environment.captures.size)
        recorder.cancel()
    }

    @Test
    fun everyInterruptionSalvagesTheTakeUntilTheUserDecides() = runBlocking<Unit> {
        val cases = listOf(
            InterruptionCase(VoiceInterruption.MAX_DURATION) { it.interrupt(VoiceInterruption.MAX_DURATION) },
            InterruptionCase(VoiceInterruption.STORAGE_FULL) { it.interrupt(VoiceInterruption.STORAGE_FULL) },
            InterruptionCase(VoiceInterruption.RECORDER_ERROR) { it.interrupt(VoiceInterruption.RECORDER_ERROR) },
            InterruptionCase(VoiceInterruption.AUDIO_FOCUS_LOST) { environment.loseFocus() },
        )
        for (case in cases) {
            val reason = case.reason
            val recorder = recorder()
            assertTrue("$reason", recorder.start())
            val capture = environment.captures.last()
            val file = capture.output!!
            elapsed += 4_000

            case.trigger(capture)

            assertFalse("$reason", recorder.isRecording.value)
            assertEquals(reason, recorder.interruption.value)
            assertTrue("$reason: the file is kept", file.isFile)
            assertEquals("$reason: the take is still protected", 0, pruneNow())

            val kept = recorder.stop()
            assertNotNull("$reason: Keep returns the take", kept)
            assertEquals(RecordingFiles.uriOf(file), kept!!.uri)
            assertNull("$reason", recorder.interruption.value)
            assertNull("$reason: nothing is left to keep", recorder.stop())
            pruneNow()
        }
    }

    @Test
    fun discardingAnInterruptedTakeDeletesIt() = runBlocking<Unit> {
        val recorder = recorder()
        assertTrue(recorder.start())
        environment.captures.single().interrupt(VoiceInterruption.AUDIO_FOCUS_LOST)
        assertEquals(1, files().size)

        recorder.cancel()

        assertTrue(files().isEmpty())
        assertNull(recorder.interruption.value)
        assertNull(recorder.stop())
    }

    @Test
    fun anInterruptedTakeWithNoAudioLeavesNothing() = runBlocking<Unit> {
        environment.configure = { it.fileBytes = 0 }
        val recorder = recorder()
        assertTrue(recorder.start())

        environment.captures.single().interrupt(VoiceInterruption.RECORDER_ERROR)

        assertEquals(VoiceInterruption.RECORDER_ERROR, recorder.interruption.value)
        assertFalse(recorder.isRecording.value)
        assertTrue(files().isEmpty())
        assertNull(recorder.stop())
    }

    @Test
    fun aNewStartAbandonsAnUnresolvedInterruptedTake() = runBlocking<Unit> {
        val recorder = recorder()
        assertTrue(recorder.start())
        val abandoned = environment.captures.single().output!!
        environment.captures.single().interrupt(VoiceInterruption.MAX_DURATION)

        assertTrue(recorder.start())

        assertNull(recorder.interruption.value)
        assertTrue(recorder.isRecording.value)
        val current = environment.captures.last().output!!
        assertTrue(abandoned.isFile)
        assertEquals("only the abandoned take is prunable", 1, pruneNow())
        assertFalse(abandoned.exists())
        assertTrue(current.isFile)

        elapsed += 2_000
        assertEquals(RecordingFiles.uriOf(current), recorder.stop()!!.uri)
    }

    @Test
    fun aLateInterruptionOfAnAlreadyStoppedTakeIsIgnored() = runBlocking<Unit> {
        val recorder = recorder()
        assertTrue(recorder.start())
        val capture = environment.captures.single()
        elapsed += 2_000
        assertNotNull(recorder.stop())

        capture.interrupt(VoiceInterruption.RECORDER_ERROR)

        assertNull(recorder.interruption.value)
        assertFalse(recorder.isRecording.value)
    }

    @Test
    fun aCallerCancelledWhileStartingDoesNotLeaveTheMicrophoneOpen() = runTest {
        val recorder = recorder(StandardTestDispatcher(testScheduler))

        val caller = launch(start = CoroutineStart.UNDISPATCHED) { recorder.start() }
        caller.cancel()
        advanceUntilIdle()

        assertFalse(recorder.isRecording.value)
        assertTrue(files().isEmpty())
        environment.captures.forEach { assertEquals(1, it.releases) }
    }
}
