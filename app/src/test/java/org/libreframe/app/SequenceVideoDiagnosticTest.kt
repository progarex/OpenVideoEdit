package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class SequenceVideoDiagnosticTest {
    @Test fun offDoesNotReadTheClockOrRetainEvents() {
        var calls = 0
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.OFF, nanoTime = { calls++; 0 })
        repeat(100) { trace.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.INPUT_ADMISSION)) }
        assertEquals(1, calls)
        assertTrue(trace.snapshot().rows.isEmpty())
        assertTrue(trace.snapshot().counts.values.all { it == 0L })
    }

    @Test fun pollingCannotEvictPixelOrReleaseEvidenceAndTruncationIsExplicit() {
        var clock = 0L
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.PIXELS, rowsPerStage = 2,
            nanoTime = { clock++ })
        repeat(10) { trace.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.INPUT_ADMISSION)) }
        val release = SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.DECODER_RELEASE,
            timeUs = 666_666, requestedTimeUs = 566_666, sourceId = "a", render = true)
        trace.record(release)
        trace.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.SURFACE_SAMPLED_PIXELS,
            timeUs = 566_666, source = 1, sourceFrame = 20, flash = false))
        val snapshot = trace.snapshot()
        assertEquals(4, snapshot.rows.size)
        assertEquals(8L, snapshot.dropped.getValue(SequenceVideoDiagnosticStage.INPUT_ADMISSION))
        assertEquals(release, snapshot.rows[2].event)
        assertEquals(10L, snapshot.rows[2].sequence)
        assertEquals(3L, snapshot.rows[2].elapsedNs)
        assertEquals(20, snapshot.rows[3].event.sourceFrame)
        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot.rows as MutableList<SequenceVideoDiagnosticRow>).clear()
        }
        trace.record(release)
        assertEquals(4, snapshot.rows.size)
    }

    @Test fun stringsAndEveryStageHaveHardBounds() {
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.TIMESTAMPS, rowsPerStage = 1)
        for (stage in SequenceVideoDiagnosticStage.values()) repeat(3) {
            trace.record(SequenceVideoDiagnosticEvent(stage, sourceId = "a".repeat(100), note = "b".repeat(1000)))
        }
        val snapshot = trace.snapshot()
        assertEquals(SequenceVideoDiagnosticStage.values().size, snapshot.rows.size)
        assertTrue(snapshot.dropped.values.all { it == 2L })
        assertTrue(snapshot.rows.all { it.event.sourceId!!.length == 64 && it.event.note!!.length == 512 })
        assertThrows(IllegalArgumentException::class.java) { SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.PIXELS, 513) }
    }

    @Test fun concurrentNativeCallbackThreadsHaveOneBoundedOrderedLedger() {
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.TIMESTAMPS, rowsPerStage = 64)
        val threads = (0 until 4).map {
            Thread { repeat(1000) {
                trace.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.DECODER_RELEASE, timeUs = it.toLong()))
            } }.apply { start() }
        }
        threads.forEach { it.join() }
        val snapshot = trace.snapshot()
        assertEquals(4000L, snapshot.counts.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASE))
        assertEquals(3936L, snapshot.dropped.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASE))
        assertEquals((0L until 64L).toList(), snapshot.rows.map { it.sequence })
    }

    @Test fun scheduleIsFrozenBoundedAndCounterbalancesReadbackOrder() {
        val cases = SequenceVideoDiagnosticProtocol.cases()
        assertEquals(26, cases.size)
        assertEquals(listOf(0, 270), cases.take(2).map { it.rotation })
        assertTrue(cases.take(2).all { it.mode == SequenceVideoDiagnosticMode.OFF && it.phase == "warmup" })
        val groups = cases.drop(2).groupBy { it.round to it.rotation }
        assertEquals(8, groups.size)
        for ((key, group) in groups) {
            assertEquals(SequenceVideoDiagnosticMode.values().toSet(), group.map { it.mode }.toSet())
            assertEquals(if (key.first == 0) SequenceVideoDiagnosticMode.OFF else SequenceVideoDiagnosticMode.PIXELS,
                group.first().mode)
        }
        assertEquals(1L, SequenceVideoDiagnosticProtocol.FRAME_TOLERANCE_US)
        assertEquals(50_000L, SequenceVideoDiagnosticProtocol.AV_TOLERANCE_US)
    }

    @Test fun duplicateFrameSeventeenIsNotHiddenByValidPtsOrOneMicrosecondTolerance() {
        val frames = primaryFrames()
        assertTrue(SequenceVideoDiagnosticProtocol.primaryFrameErrors(frames).isEmpty())
        val duplicated = frames.toMutableList()
        duplicated[17] = duplicated[17].copy(sourceFrame = 19)
        assertTrue(SequenceVideoDiagnosticProtocol.primaryFrameErrors(duplicated).single().startsWith("Output 17 "))
        val shifted = frames.map { it.copy(timeUs = it.timeUs!! + 1) }
        assertTrue(SequenceVideoDiagnosticProtocol.primaryFrameErrors(shifted).isEmpty())
        assertTrue(SequenceVideoDiagnosticProtocol.primaryFrameErrors(
            shifted.map { it.copy(timeUs = it.timeUs!! + 1) }).isNotEmpty())
        assertTrue(SequenceVideoDiagnosticProtocol.primaryFrameErrors(frames.dropLast(1)).isNotEmpty())
        assertTrue(SequenceVideoDiagnosticProtocol.primaryFrameErrors(
            frames.toMutableList().apply { this[0] = this[0].copy(flash = true) }).isNotEmpty())
    }

    private fun primaryFrames(): List<SequenceVideoDiagnosticEvent> = (0 until 51).map { index ->
        val source = if (index in 18..38) 2 else 1
        val frame = when (index) {
            in 0..17 -> 3 + index
            in 18..38 -> 6 + index - 18
            else -> 33 + index - 39
        }
        SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.PRE_ENCODER_PIXELS,
            timeUs = index * 1_000_000L / 30, source = source, sourceFrame = frame,
            flash = if (source == 1) frame in 9..11 || frame in 39..41 else frame in 12..14)
    }
}
