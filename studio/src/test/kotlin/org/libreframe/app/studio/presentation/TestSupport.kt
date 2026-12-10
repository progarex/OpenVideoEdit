package org.libreframe.app.studio.presentation

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Player
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.libreframe.app.studio.container.StudioDependencies
import org.libreframe.app.studio.data.InterruptibleVoiceRecorder
import org.libreframe.app.studio.data.OutputPublisher
import org.libreframe.app.studio.data.PublishResult
import org.libreframe.app.studio.data.RecordedVoice
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.data.VoiceInterruption
import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.port.ExportEngine
import org.libreframe.app.studio.domain.port.ExportProgress
import org.libreframe.app.studio.domain.port.GraphicProbe
import org.libreframe.app.studio.domain.port.GraphicProbeResult
import org.libreframe.app.studio.domain.port.IdGenerator
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProbeResult
import org.libreframe.app.studio.domain.port.ProjectLoadResult
import org.libreframe.app.studio.domain.port.ProjectStore
import org.libreframe.app.studio.domain.port.Waveform
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.media.PreviewEngine
import org.libreframe.app.studio.media.PreviewStatus
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.coroutines.cancellation.CancellationException

// ---- fixtures -------------------------------------------------------------------------------------------------

const val SEC = 1_000_000L
const val CLOCK_BASE = 1_700_000_000_000L

fun mediaInfo(
    uri: String,
    durationUs: Long,
    hasVideo: Boolean = true,
    hasAudio: Boolean = true,
    width: Int = 1920,
    height: Int = 1080,
    rotation: Int = 0,
): MediaInfo = MediaInfo(
    uri = uri,
    displayName = uri.substringAfterLast('/'),
    durationUs = durationUs,
    width = if (hasVideo) width else 0,
    height = if (hasVideo) height else 0,
    rotationDegrees = rotation,
    frameRate = if (hasVideo) 30f else 0f,
    hasVideo = hasVideo,
    hasAudio = hasAudio,
    mimeType = if (hasVideo) "video/mp4" else "audio/mp4",
)

/** A video clip of [lenUs] timeline time whose source is `file:///<id>.mp4`; [mediaDurationUs] bounds trimming. */
fun vclip(
    id: String,
    startUs: Long,
    lenUs: Long,
    srcInUs: Long = 0L,
    mediaDurationUs: Long = srcInUs + lenUs,
    hasAudio: Boolean = true,
    width: Int = 1920,
    height: Int = 1080,
): Clip = Clip(
    id = id,
    media = mediaInfo("file:///$id.mp4", mediaDurationUs, hasVideo = true, hasAudio = hasAudio, width = width, height = height),
    startInTimelineUs = startUs,
    sourceInUs = srcInUs,
    sourceOutUs = srcInUs + lenUs,
    label = id,
)

fun aclip(id: String, startUs: Long, lenUs: Long): Clip = Clip(
    id = id,
    media = mediaInfo("file:///$id.m4a", lenUs, hasVideo = false),
    startInTimelineUs = startUs,
    sourceInUs = 0L,
    sourceOutUs = lenUs,
    label = id,
)

fun tclip(id: String, startUs: Long, lenUs: Long): Clip = Clip(
    id = id,
    media = null,
    startInTimelineUs = startUs,
    sourceInUs = 0L,
    sourceOutUs = lenUs,
    text = TextContent(),
    label = id,
)

fun overlayTrack(id: String, z: Int, vararg clips: Clip, locked: Boolean = false): Track =
    Track(id, TrackType.OVERLAY_VIDEO, z, "Overlay $z", locked = locked, clips = clips.toList())

/** A built-in Corto sticker clip (no source file). */
fun gclip(id: String, startUs: Long, lenUs: Long, stickerId: String = "hello"): Clip = Clip(
    id = id,
    media = null,
    startInTimelineUs = startUs,
    sourceInUs = 0L,
    sourceOutUs = lenUs,
    transform = Transform(scale = StudioLimits.DEFAULT_STICKER_SCALE),
    graphic = CortoStickers.content(stickerId),
    label = id,
)

fun graphicTrack(id: String, n: Int, vararg clips: Clip, hidden: Boolean = false): Track =
    Track(id, TrackType.GRAPHIC, StudioLimits.GRAPHIC_Z_BASE + n - 1, "Stickers $n", hidden = hidden, clips = clips.toList())

fun audioTrack(id: String, z: Int, vararg clips: Clip, locked: Boolean = false): Track =
    Track(id, TrackType.AUDIO, z, "Audio ${z + 1}", locked = locked, clips = clips.toList())

fun textTrack(id: String, n: Int, vararg clips: Clip): Track =
    Track(id, TrackType.TEXT, StudioLimits.TEXT_Z_BASE + n - 1, "Text $n", clips = clips.toList())

fun projectOf(main: List<Clip> = emptyList(), vararg extra: Track, name: String = "Untitled"): Project = Project(
    id = "p",
    name = name,
    tracks = listOf(Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = main)) + extra,
)

val Project.mainClips: List<Clip> get() = mainTrack.clips

fun Project.tracksOf(type: TrackType): List<Track> = tracks.filter { it.type == type }

class SequentialIds(private val prefix: String = "id") : IdGenerator {
    private var next = 0
    override fun newId(): String = "$prefix${++next}"
}

/** A command that always throws, to prove the ViewModel contains it. */
class ExplodingCommand : EditCommand {
    override val label: String get() = "Explode"
    override fun apply(project: Project): EditOutcome = throw IllegalStateException("boom")
}

class RejectingCommand(private val rejection: Rejection) : EditCommand {
    override val label: String get() = "Reject"
    override fun apply(project: Project): EditOutcome = EditOutcome.Rejected(rejection)
}

// ---- fakes (one per port) -------------------------------------------------------------------------------------

class FakeProjectStore : ProjectStore {
    var loadResult: ProjectLoadResult = ProjectLoadResult.Empty
    var loadGate: CompletableDeferred<Unit>? = null
    var loadThrows: Throwable? = null
    var failSaves = false
    val saved = mutableListOf<Project>()
    var clearCount = 0

    override suspend fun load(): ProjectLoadResult {
        loadGate?.await()
        loadThrows?.let { throw it }
        return loadResult
    }

    override suspend fun save(project: Project) {
        if (failSaves) throw IOException("disk full")
        saved += project
    }

    override suspend fun clear() {
        clearCount++
    }
}

class FakeMediaProbe : MediaProbe {
    val results = mutableMapOf<String, ProbeResult>()
    val unreadable = mutableSetOf<String>()
    val probed = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun probe(uri: String): ProbeResult {
        probed += uri
        gate?.await()
        return results[uri] ?: ProbeResult.Failed("Couldn't read this file.")
    }

    override suspend fun isReadable(uri: String): Boolean = uri !in unreadable

    fun video(
        uri: String,
        durationUs: Long = 10 * SEC,
        width: Int = 1920,
        height: Int = 1080,
        rotation: Int = 0,
        hasAudio: Boolean = true,
    ): MediaInfo = mediaInfo(uri, durationUs, true, hasAudio, width, height, rotation).also { results[uri] = ProbeResult.Ok(it) }

    fun audio(uri: String, durationUs: Long): MediaInfo =
        mediaInfo(uri, durationUs, hasVideo = false).also { results[uri] = ProbeResult.Ok(it) }
}

class FakeGraphicProbe : GraphicProbe {
    val results = mutableMapOf<String, GraphicProbeResult>()
    val probed = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun probe(uri: String): GraphicProbeResult {
        probed += uri
        gate?.await()
        return results[uri] ?: GraphicProbeResult.Failed("")
    }

    fun image(uri: String, width: Int, height: Int, name: String = uri.substringAfterLast('/')) {
        results[uri] = GraphicProbeResult.Ok(width, height, sizeBytes = 1_000L, displayName = name)
    }
}

class FakeThumbnails : ThumbnailProvider {
    override fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap? = null
    override suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? = null
}

class FakeWaveforms : WaveformProvider {
    override fun cached(uri: String): Waveform? = null
    override suspend fun load(uri: String, durationUs: Long): Waveform? = null
}

class FakeOutputPublisher : OutputPublisher {
    var result: (filePath: String, displayName: String) -> PublishResult =
        { _, name -> PublishResult.Saved("content://media/external/video/42", name) }
    var gate: CompletableDeferred<Unit>? = null
    val published = mutableListOf<Pair<String, String>>()

    override suspend fun publish(filePath: String, displayName: String): PublishResult {
        published += filePath to displayName
        gate?.await()
        return result(filePath, displayName)
    }
}

class FakeVoiceRecorder : InterruptibleVoiceRecorder {
    private val recording = MutableStateFlow(false)
    private val interrupted = MutableStateFlow<VoiceInterruption?>(null)
    override val isRecording: StateFlow<Boolean> get() = recording
    override val interruption: StateFlow<VoiceInterruption?> get() = interrupted

    var startResult = true
    var startThrows: Throwable? = null
    var startGate: CompletableDeferred<Unit>? = null
    var take: RecordedVoice? = RecordedVoice("file:///voice.m4a", 4 * SEC)
    var startCount = 0
    var stopCount = 0
    var cancelCount = 0

    override suspend fun start(): Boolean {
        startCount++
        startThrows?.let { throw it }
        startGate?.await()
        if (startResult) recording.value = true
        return startResult
    }

    override suspend fun stop(): RecordedVoice? {
        stopCount++
        recording.value = false
        interrupted.value = null
        return take
    }

    override fun cancel() {
        cancelCount++
        recording.value = false
        interrupted.value = null
    }

    /** Like the real recorder: the reason (when there is one) is published before recording turns off. */
    fun interrupt(reason: VoiceInterruption? = null) {
        interrupted.value = reason
        recording.value = false
    }
}

/** A cold flow per `export()` call that the test feeds by hand; a terminal item closes it. */
class FakeExportEngine : ExportEngine {
    var starts = 0
        private set
    var cancellations = 0
        private set
    var lastProject: Project? = null
        private set
    var lastSettings: ExportSettings? = null
        private set
    var failWith: Throwable? = null
    private var channel = Channel<ExportProgress>(Channel.UNLIMITED)

    override fun export(project: Project, settings: ExportSettings): Flow<ExportProgress> = flow {
        starts++
        lastProject = project
        lastSettings = settings
        failWith?.let { throw it }
        val mine = Channel<ExportProgress>(Channel.UNLIMITED)
        channel = mine
        try {
            emitAll(mine)
        } catch (e: CancellationException) {
            cancellations++
            throw e
        }
    }

    fun send(item: ExportProgress) {
        channel.trySend(item)
        if (item is ExportProgress.Completed || item is ExportProgress.Failed || item == ExportProgress.Cancelled) finish()
    }

    fun finish() {
        channel.close()
    }
}

/** Logs every call as a short string so tests can assert order ("setProject", "setLive:<id>:null", "seek:<us>"...). */
class FakePreviewEngine : PreviewEngine {
    val calls = mutableListOf<String>()
    val projects = mutableListOf<Project>()
    var position = 0L
    var released = false
        private set
    private val mutableStatus = MutableStateFlow(PreviewStatus())

    override val player: Player by lazy { fakePlayer() }
    override val status: StateFlow<PreviewStatus> get() = mutableStatus

    override fun setProject(project: Project) {
        calls += "setProject"
        projects += project
    }

    override fun setLive(clipId: String, params: LiveClipParams?) {
        calls += "setLive:$clipId:${if (params == null) "null" else "set"}"
    }

    override fun play() {
        calls += "play"
    }

    override fun pause() {
        calls += "pause"
    }

    override fun seekTo(positionUs: Long) {
        calls += "seek:$positionUs"
        position = positionUs
    }

    override fun currentPositionUs(): Long = position

    override fun release() {
        calls += "release"
        released = true
    }

    fun emit(status: PreviewStatus) {
        mutableStatus.value = status
    }

    private fun fakePlayer(): Player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "FakePlayer"
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                Double::class.javaPrimitiveType -> 0.0
                else -> null
            }
        }
    } as Player
}

// ---- rig, session, rule ---------------------------------------------------------------------------------------

/** Replaces Main with an unconfined test dispatcher so everything the ViewModel launches runs eagerly and on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : TestWatcher() {
    val scheduler = TestCoroutineScheduler()
    val dispatcher = UnconfinedTestDispatcher(scheduler)

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

/** All fakes plus the dependency bundle and ViewModel factory. Configure the fakes before the ViewModel is created. */
class Rig(private val scheduler: TestCoroutineScheduler, private val dispatcher: CoroutineDispatcher) {
    val ids = SequentialIds()
    val store = FakeProjectStore()
    val probe = FakeMediaProbe()
    val graphics = FakeGraphicProbe()
    val thumbnails = FakeThumbnails()
    val waveforms = FakeWaveforms()
    val publisher = FakeOutputPublisher()
    val recorder = FakeVoiceRecorder()
    val exporter = FakeExportEngine()
    val preview = FakePreviewEngine()

    /** Engines the ViewModel asked for after the first one (which is [preview]); each call gets a new fake. */
    val replacementPreviews = mutableListOf<FakePreviewEngine>()

    /** Makes the next engine the ViewModel asks for (after the first) fail to be created. */
    var failNextPreviewCreation = false
    val frames = Channel<Unit>(Channel.UNLIMITED)
    val grants = mutableListOf<String>()
    val prunes = mutableListOf<Set<String>>()
    val modelStore = ViewModelStore()
    var previewsCreated = 0
        private set
    var debounceMs = 3_000L
    var transitionPreviewUnavailableReason: String? = null

    /** Library project the editor opens (as from the projects home); null is the plain draft restore. */
    var projectId: String? = null
    private val scratch = mutableListOf<File>()

    fun clock(): Long = CLOCK_BASE + scheduler.currentTime

    private val deps: StudioDependencies by lazy {
        StudioDependencies(
            projectStore = store,
            mediaProbe = probe,
            graphicProbe = graphics,
            thumbnails = thumbnails,
            waveforms = waveforms,
            outputPublisher = publisher,
            voiceRecorder = recorder,
            exportEngine = exporter,
            previewEngineFactory = {
                previewsCreated++
                when {
                    previewsCreated == 1 -> preview
                    failNextPreviewCreation -> {
                        failNextPreviewCreation = false
                        throw IllegalStateException("no decoder available")
                    }
                    else -> FakePreviewEngine().also { replacementPreviews += it }
                }
            },
            ids = ids,
            clock = this::clock,
            persistReadGrant = { grants.add(it) },
            pruneRecordings = { prunes.add(it) },
            ioDispatcher = dispatcher,
            awaitFrame = { frames.receive() },
            autosaveDebounceMs = debounceMs,
            transitionPreviewUnavailableReason = transitionPreviewUnavailableReason,
        )
    }

    fun dependencies(): StudioDependencies = deps

    fun create(actionBar: ((EditorUiState, Long) -> List<ToolState>)? = null): EditorViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                EditorViewModel(deps, actionBar ?: ::buildActionBar, projectId) as T
        }
        return ViewModelProvider(modelStore, factory)[EditorViewModel::class.java]
    }

    /** A real (tiny) file in the module's build directory, standing in for a rendered export. */
    fun exportFile(): File {
        val dir = File("build/test-scratch").apply { mkdirs() }
        return File(dir, "export-${System.nanoTime()}.mp4").apply { writeText("x") }.also { scratch += it }
    }

    /** Clears the ViewModel (cancels its scope, so no ticker outlives the test) and removes scratch files. */
    fun close() {
        modelStore.clear()
        frames.close()
        scratch.forEach { it.delete() }
    }
}

/** What a test drives: intents in, state and effects out. */
@OptIn(ExperimentalCoroutinesApi::class)
class Session(val rig: Rig, private val scope: TestScope) {
    val effects = mutableListOf<EditorEffect>()
    lateinit var vm: EditorViewModel
        private set

    val state: EditorUiState get() = vm.state.value
    val project: Project get() = state.project
    val playheadUs: Long get() = vm.playhead.positionUs
    val preview: FakePreviewEngine get() = rig.preview

    fun open(actionBar: ((EditorUiState, Long) -> List<ToolState>)?) {
        vm = rig.create(actionBar)
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
            vm.effects.collect { effects += it }
        }
        scope.runCurrent()
    }

    fun send(vararg intents: EditorIntent) {
        intents.forEach(vm::onIntent)
        scope.runCurrent()
    }

    fun chip(action: SubAction) = send(EditorIntent.RunSubAction(action))

    fun select(clipId: String) {
        send(EditorIntent.SelectClip(project.trackOf(clipId)!!.id, clipId))
    }

    fun seek(us: Long) = send(EditorIntent.Seek(us))

    /** Moves virtual time forward and runs everything that became due (including work at exactly the new time). */
    fun advance(ms: Long) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    fun settle() = scope.runCurrent()

    /** Delivers display frames to the playhead loop; only call while playing. */
    fun frame(count: Int = 1) {
        repeat(count) { rig.frames.trySend(Unit) }
        scope.runCurrent()
    }

    fun snackbars(): List<EditorEffect.Snackbar> = effects.filterIsInstance<EditorEffect.Snackbar>()
    fun messages(): List<String> = snackbars().map { it.message }
    fun lastMessage(): String? = messages().lastOrNull()
    fun haptics(): List<HapticKind> = effects.filterIsInstance<EditorEffect.Haptic>().map { it.kind }
    fun clearEffects() = effects.clear()
}

/**
 * Base class for ViewModel tests. Every body runs on virtual time; the ViewModel is cleared afterwards, which cancels the
 * frame loop and the recording/export tickers (a still-running ticker would otherwise make `runTest` spin forever).
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class ViewModelTestBase {
    @get:Rule
    val mainRule = MainDispatcherRule()

    protected fun vmTest(
        actionBar: ((EditorUiState, Long) -> List<ToolState>)? = null,
        setup: Rig.() -> Unit = {},
        body: suspend Session.() -> Unit,
    ) = runTest(mainRule.dispatcher) {
        val rig = Rig(mainRule.scheduler, mainRule.dispatcher).apply(setup)
        val session = Session(rig, this)
        try {
            session.open(actionBar)
            session.body()
        } finally {
            rig.close()
        }
    }

    /** Opens the ViewModel on a restored draft (the common starting point). */
    protected fun draftTest(
        draft: Project,
        actionBar: ((EditorUiState, Long) -> List<ToolState>)? = null,
        setup: Rig.() -> Unit = {},
        body: suspend Session.() -> Unit,
    ) = vmTest(actionBar, { store.loadResult = ProjectLoadResult.Loaded(draft); setup() }, body)
}
