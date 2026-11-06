package org.libreframe.app

import androidx.annotation.OptIn
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlShaderProgram
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.Executor

@OptIn(markerClass = [UnstableApi::class])
class SequenceSpeedFrameTest {
    @Test fun flushInvalidatesAlreadyPostedGlOutputNotificationsWithoutDiscardingCurrentOutputs() {
        val posted = mutableListOf<Runnable>()
        val delivered = mutableListOf<Long>()
        val epochs = SequencePreviewCallbackEpoch()
        val executor = epochs.executor(Executor { posted += it })
        executor.execute { if (epochs.isCurrentOutput()) delivered += 33_333L }
        epochs.acknowledgedFlush()
        executor.execute { if (epochs.isCurrentOutput()) delivered += 300_000L }
        executor.execute { if (epochs.isCurrentOutput()) delivered += 333_333L }
        posted.forEach(Runnable::run)
        assertEquals(listOf(300_000L, 333_333L), delivered)
    }

    @Test fun halfHoldsOneTextureUntilBothSequentialOutputLeasesReturnAndDefersEos() {
        val shader = SequenceSpeedShaderProgram(listOf(SequenceSpeedInputFrame(0, listOf(0, 33_333))))
        val texture = GlTextureInfo(7, -1, -1, 1, 1)
        var ready = 0
        var processed = 0
        var ended = 0
        val times = mutableListOf<Long>()
        shader.setInputListener(object : GlShaderProgram.InputListener {
            override fun onReadyToAcceptInputFrame() { ready++ }
            override fun onInputFrameProcessed(inputTexture: GlTextureInfo) { processed++ }
        })
        shader.setOutputListener(object : GlShaderProgram.OutputListener {
            override fun onOutputFrameAvailable(outputTexture: GlTextureInfo, presentationTimeUs: Long) {
                assertSame(texture, outputTexture)
                times += presentationTimeUs
            }
            override fun onCurrentOutputStreamEnded() { ended++ }
        })
        shader.queueInputFrame(provider(), texture, 0)
        assertEquals(listOf(0L), times)
        assertEquals(1, ready); assertEquals(0, processed)
        shader.signalEndOfCurrentInputStream()
        assertEquals(0, ended)
        shader.releaseOutputFrame(texture)
        assertEquals(listOf(0L, 33_333L), times)
        assertEquals(1, ready); assertEquals(0, processed); assertEquals(0, ended)
        shader.releaseOutputFrame(texture)
        assertEquals(2, ready); assertEquals(1, processed); assertEquals(1, ended)
        shader.release()
    }

    @Test fun doubleDropsOddInputsAndFlushRestoresCapacityForAnIndependentSeek() {
        val shader = SequenceSpeedShaderProgram(listOf(
            SequenceSpeedInputFrame(0, listOf(0)), SequenceSpeedInputFrame(16_666, emptyList()),
            SequenceSpeedInputFrame(33_333, listOf(33_333))))
        val texture = GlTextureInfo(9, -1, -1, 1, 1)
        val output = mutableListOf<Long>()
        var processed = 0
        var flushed = 0
        shader.setInputListener(object : GlShaderProgram.InputListener {
            override fun onInputFrameProcessed(inputTexture: GlTextureInfo) { processed++ }
            override fun onFlush() { flushed++ }
        })
        shader.setOutputListener(object : GlShaderProgram.OutputListener {
            override fun onOutputFrameAvailable(outputTexture: GlTextureInfo, presentationTimeUs: Long) {
                output += presentationTimeUs
            }
        })
        shader.queueInputFrame(provider(), texture, 16_666)
        assertTrue(output.isEmpty()); assertEquals(1, processed)
        shader.queueInputFrame(provider(), texture, 33_333)
        assertEquals(listOf(33_333L), output)
        shader.flush()
        assertEquals(1, flushed)
        shader.queueInputFrame(provider(), texture, 0)
        assertEquals(listOf(33_333L, 0L), output)
        shader.releaseOutputFrame(texture)
        assertEquals(2, processed)
        shader.release()
    }

    @Test fun rationalSchedulerSamplesEverySourceIdentityAndRejectsAnOddDoubleFrameCount() {
        val source = ProjectSource(id(), "content://fixture/a", "a.mp4", 1_000_000)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 1280, 720, 0, (0 until 30).map { it * 1_000_000L / 30 }, 0, 0)
        for (speed in ClipSpeed.entries) {
            val clip = SequenceClip(id(), source.id, 100_000, 700_000, 0, speed = speed)
            val project = EditProject(id(), "Schedule", EditSequence(id(), listOf(source), listOf(clip)))
            val schedule = SequenceFrameSchedule(project, listOf(proof))
            val count = 18 * speed.denominator / speed.numerator
            assertEquals(count, schedule.frameCount)
            for (index in 0 until count) {
                val sourceIndex = 3 + index * speed.numerator / speed.denominator
                assertEquals(sourceIndex * 1_000_000L / 30, schedule.frame(index).sourceTimeUs)
                assertTrue(kotlin.math.abs(schedule.frame(index).projectTimeUs - index * 1_000_000L / 30) <= 1)
                assertEquals(if (speed == ClipSpeed.HALF) index - index % 2 else index,
                    schedule.pausedDecodeAnchorIndex(index))
            }
        }
        val odd = SequenceClip(id(), source.id, 0, 100_000, 0, speed = ClipSpeed.DOUBLE)
        val project = EditProject(id(), "Odd", EditSequence(id(), listOf(source), listOf(odd)))
        assertThrows(IllegalArgumentException::class.java) { SequenceFrameSchedule(project, listOf(proof)) }
    }

    private fun provider(): GlObjectsProvider = Proxy.newProxyInstance(GlObjectsProvider::class.java.classLoader,
        arrayOf(GlObjectsProvider::class.java)) { _, _, _ -> error("The cadence sampler must not allocate GL objects.") } as GlObjectsProvider
    private fun id(): String = UUID.randomUUID().toString()
}
