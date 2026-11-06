package org.libreframe.app.studio.container

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.media.PreviewEngine
import org.libreframe.app.studio.presentation.FakeExportEngine
import org.libreframe.app.studio.presentation.FakeMediaProbe
import org.libreframe.app.studio.presentation.FakeOutputPublisher
import org.libreframe.app.studio.presentation.FakePreviewEngine
import org.libreframe.app.studio.presentation.FakeProjectStore
import org.libreframe.app.studio.presentation.FakeThumbnails
import org.libreframe.app.studio.presentation.FakeVoiceRecorder
import org.libreframe.app.studio.presentation.FakeWaveforms

/** The dependency bundle must stay constructible from fakes alone, with safe defaults for everything optional. */
@OptIn(ExperimentalCoroutinesApi::class)
class StudioDependenciesTest {

    private fun minimal(factory: () -> PreviewEngine = { FakePreviewEngine() }) = StudioDependencies(
        projectStore = FakeProjectStore(),
        mediaProbe = FakeMediaProbe(),
        thumbnails = FakeThumbnails(),
        waveforms = FakeWaveforms(),
        outputPublisher = FakeOutputPublisher(),
        voiceRecorder = FakeVoiceRecorder(),
        exportEngine = FakeExportEngine(),
        previewEngineFactory = factory,
    )

    @Test
    fun `the autosave debounce defaults to three seconds`() {
        assertEquals(3_000L, StudioDependencies.DEFAULT_AUTOSAVE_DEBOUNCE_MS)
        assertEquals(StudioDependencies.DEFAULT_AUTOSAVE_DEBOUNCE_MS, minimal().autosaveDebounceMs)
    }

    @Test
    fun `the default id generator hands out distinct non blank ids`() {
        val ids = minimal().ids
        val seen = List(100) { ids.newId() }
        assertEquals(100, seen.toSet().size)
        assertTrue(seen.none { it.isBlank() })
    }

    @Test
    fun `the default clock is the wall clock`() {
        val before = System.currentTimeMillis()
        val now = minimal().clock()
        val after = System.currentTimeMillis()
        assertTrue(now in before..after)
    }

    @Test
    fun `read grants and recording pruning default to doing nothing`() = runBlocking {
        val deps = minimal()
        deps.persistReadGrant("content://media/external/video/1")
        deps.pruneRecordings(setOf("file:///a.m4a"))
    }

    @Test
    fun `the default io dispatcher is the shared IO pool`() {
        assertSame(Dispatchers.IO, minimal().ioDispatcher)
    }

    @Test
    fun `the default frame wait is one short delay`() = runTest {
        minimal().awaitFrame()
        assertEquals(16L, currentTime)
    }

    @Test
    fun `the preview engine is only created when the factory is called`() {
        var created = 0
        val deps = minimal {
            created++
            FakePreviewEngine()
        }
        assertEquals(0, created)
        deps.previewEngineFactory()
        deps.previewEngineFactory()
        assertEquals(2, created)
    }
}
