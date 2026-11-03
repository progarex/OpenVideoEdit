package org.libreframe.app

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.media.MediaPlayer
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.ViewModelProvider
import androidx.appcompat.app.AppCompatCallback
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.view.ActionMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONArray
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.google.android.material.slider.RangeSlider
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import android.widget.ListView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Screenshot evidence, not a frame-accuracy or preview/export parity qualification. */
@RunWith(AndroidJUnit4::class)
class EditorVisualControlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false
    private var project: EditProject? = null
    private var fixtureUri: Uri? = null
    private var previouslyGranted = false
    private var expectedRevision = 0L
    private var originalSourceHash: String? = null
    private var captureSourceTimeUs = 0L
    private var sourceMetadata = JSONObject()
    private var musicFixtureUri: Uri? = null
    private var musicPreviouslyGranted = false
    private var captureNight: String? = null
    private var captureOrientation: String? = null
    private var originalRequestedOrientation: Int? = null
    private var restoringCaptureConfiguration = false
    private var captureConfigurationCallbacks: Application.ActivityLifecycleCallbacks? = null
    private val captureDelegates = mutableMapOf<Activity, AppCompatDelegate>()

    @Before
    fun openGrantedOneClipEditor() {
        assertFalse("Do not disturb an active export.", ExportJobs.get(context).isBusy)
        configureCaptureEnvironment()
        val name = InstrumentationRegistry.getArguments().getString("visualFixture") ?: "corpus-landscape.mp4"
        require(name in setOf("corpus-landscape.mp4", "corpus-portrait.mp4", "render-a.mp4", "render-a-r90.mp4"))
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        val uri = Uri.parse("content://org.libreframe.app.test.media/$name")
        fixtureUri = uri
        previouslyGranted = MediaAccess(context).hasReadGrant(uri)
        val media = ProjectMedia(ProjectStore(context), MediaAccess(context))
        val selectedUri = if (name.startsWith("render-")) {
            Uri.parse(SequenceRenderFixtures.source(context, sourceId = 1,
                rotation = if (name == "render-a-r90.mp4") 90 else 0, labelledColor = true).uri)
        } else MediaFixtures.grant(name)
        val imported = media.import(media.select(selectedUri, MediaFixtures.flags))
        project = imported
        originalSourceHash = hash(uri)
        expectedRevision = requireNotNull(ProjectStore(context).readEditState(imported.id)).revision
        EditorJournal(context).save(EditorSession(projectId = imported.id))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        if (captureNight != null || captureOrientation != null) {
            await("The requested capture night/orientation did not become the Activity's actual configuration.") {
                var ready = false
                requireNotNull(scenario).onActivity { ready = captureConfigurationMatches(it) }
                ready
            }
        }
    }

    @After
    fun restoreOnlyOwnedState() {
        try {
            closeCaptureScenario()
            project?.let { assertEquals("Capture failure changed the saved draft.", it, ProjectStore(context).get(it.id)) }
            originalSourceHash?.let { assertEquals("Capture failure changed the source.", it, hash(requireNotNull(fixtureUri))) }
        } finally {
            try {
                project?.let { ProjectStore(context).delete(it.id) }
            } finally {
                try {
                    if (journalCaptured) {
                        val journal = File(context.filesDir, "editor-session.json")
                        originalJournal?.let { AtomicTextFile(journal).writeBytes(it) } ?: journal.delete()
                    }
                } finally {
                    fixtureUri?.takeIf { !previouslyGranted }?.let { MediaAccess(context).releaseRead(it) }
                    musicFixtureUri?.takeIf { !musicPreviouslyGranted }?.let { MediaAccess(context).releaseRead(it) }
                }
            }
        }
    }

    private fun configureCaptureEnvironment() {
        val arguments = InstrumentationRegistry.getArguments()
        captureNight = arguments.getString("captureNight").also {
            require(it == null || it in setOf("dark", "light")) { "captureNight must be dark or light." }
        }
        captureOrientation = arguments.getString("captureOrientation").also {
            require(it == null || it in setOf("landscape", "portrait")) {
                "captureOrientation must be landscape or portrait."
            }
        }
        if (captureNight == null && captureOrientation == null) return
        val callback = object : AppCompatCallback {
            override fun onSupportActionModeStarted(mode: ActionMode) = Unit
            override fun onSupportActionModeFinished(mode: ActionMode) = Unit
            override fun onWindowStartingSupportActionMode(callback: ActionMode.Callback): ActionMode? = null
        }
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity !is MainActivity || restoringCaptureConfiguration || captureNight == null) return
                // ComponentActivity has no production AppCompat delegate; apply test-local resources before its real Views.
                val delegate = AppCompatDelegate.create(activity, callback)
                captureDelegates[activity] = delegate
                delegate.localNightMode = if (captureNight == "dark") AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
                delegate.setTheme(R.style.Theme_Corto_Starting)
                delegate.onCreate(savedInstanceState)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity !is MainActivity || restoringCaptureConfiguration) return
                captureDelegates[activity]?.setTheme(R.style.Theme_Corto)
                if (captureOrientation == null) return
                if (originalRequestedOrientation == null) originalRequestedOrientation = activity.requestedOrientation
                val requested = if (captureOrientation == "landscape") ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                if (activity.requestedOrientation != requested) activity.requestedOrientation = requested
            }

            override fun onActivityStarted(activity: Activity) { captureDelegates[activity]?.onStart() }
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) { captureDelegates[activity]?.onStop() }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
                captureDelegates[activity]?.onSaveInstanceState(outState)
            }
            override fun onActivityDestroyed(activity: Activity) { captureDelegates.remove(activity)?.onDestroy() }
        }
        captureConfigurationCallbacks = callbacks
        instrumentation.runOnMainSync {
            (context.applicationContext as Application).registerActivityLifecycleCallbacks(callbacks)
        }
    }

    private fun captureConfigurationMatches(activity: MainActivity): Boolean {
        val config = activity.resources.configuration
        val night = when (captureNight) {
            "dark" -> Configuration.UI_MODE_NIGHT_YES
            "light" -> Configuration.UI_MODE_NIGHT_NO
            else -> null
        }
        val orientation = when (captureOrientation) {
            "landscape" -> Configuration.ORIENTATION_LANDSCAPE
            "portrait" -> Configuration.ORIENTATION_PORTRAIT
            else -> null
        }
        val decor = activity.window.decorView
        val windowMatches = when (captureOrientation) {
            "landscape" -> decor.width > decor.height && decor.height > 0
            "portrait" -> decor.height > decor.width && decor.width > 0
            else -> true
        }
        return (night == null || (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == night) &&
            (orientation == null || config.orientation == orientation) && windowMatches
    }

    private fun closeCaptureScenario() {
        restoringCaptureConfiguration = true
        try {
            originalRequestedOrientation?.let { original ->
                scenario?.onActivity { it.requestedOrientation = original }
            }
        } finally {
            try {
                scenario?.close()
            } finally {
                instrumentation.runOnMainSync {
                    captureConfigurationCallbacks?.let {
                        (context.applicationContext as Application).unregisterActivityLifecycleCallbacks(it)
                    }
                    captureConfigurationCallbacks = null
                    captureDelegates.values.toList().forEach { it.onDestroy() }
                    captureDelegates.clear()
                }
            }
        }
    }

    @Test
    fun captureGrantedOneClipEditor() {
        val owner = requireNotNull(scenario)
        applyVisualCapturePreset()
        applyTitleCapturePreset()
        applyAudioCapturePreset()
        restoreSavedTitleCaptureFrame()
        val saved = requireNotNull(project)
        captureSourceTimeUs = InstrumentationRegistry.getArguments().getString("sourceTimeUs")?.toLong()
            ?: saved.sequence.staticTitle?.let { saved.trimStartUs + it.startUs + 33_333 } ?: saved.trimStartUs
        require(captureSourceTimeUs in saved.trimStartUs until saved.trimEndUs)
        val sourceHash = hash(requireNotNull(fixtureUri))
        val label = InstrumentationRegistry.getArguments().getString("visualLabel") ?: "baseline"
        require(label.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        val directory = File(context.filesDir,
            "editor-visual-captures/$label-${saved.sourceDisplayName.removeSuffix(".mp4")}-${System.currentTimeMillis()}")
        check(directory.mkdirs())
        recordSourceOracle(directory)

        await("The editor did not attach and lay out its real source preview.") {
            var attached = false
            owner.onActivity {
                requireEditorScreen(it)
                val view = it.findViewById<View>(viewId("source_preview"))
                attached = view != null && view.isAttachedToWindow && view.width > 0 && view.height > 0
            }
            attached
        }
        // Bring the actual child into the viewport while its native/player preparation completes.
        showSection(viewId("source_preview"), requireVisible = false)
        await("The granted source did not prepare visible preview content.") {
            var ready = false
            owner.onActivity {
                requireEditorScreen(it)
                val preview = it.findViewById<View>(viewId("source_preview"))
                ready = preview != null && preview.isShown && preview.width > 0 && preview.height > 0 && when (preview) {
                    is VideoView -> preview.duration > 0
                    is ImageView -> presentedImageReady(preview)
                    else -> error("Unsupported preview surface; supply an explicit presented-frame readiness adapter.")
                }
            }
            ready
        }
        prepareVisibleNativeFrame()
        owner.onActivity {
            findScroll(it.window.decorView)?.scrollTo(0, 0)
        }
        capture(directory, "overview")
        showSection(viewId("source_preview"))
        prepareVisibleNativeFrame()
        capture(directory, "preview", requireSourcePixels = true)
        val railId = context.resources.getIdentifier("trim_range", "id", context.packageName)
        var visibleRail = false
        if (railId != 0) owner.onActivity { visibleRail = it.findViewById<View>(railId)?.isShown == true }
        if (visibleRail) {
            val rail = listOf("trim_range", "trim_start_value", "trim_end_value", "trim_duration_value").map(::viewId)
            if (showControlRegion(rail)) {
                capture(directory, "trim-range", requiredControls = controls(rail))
            } else {
                for (name in listOf("trim_range", "trim_start_value", "trim_end_value", "trim_duration_value")) {
                    val ids = listOf(viewId(name))
                    check(showControlRegion(ids)) { "A trim control cannot fit the usable viewport: $name" }
                    capture(directory, name.replace('_', '-'), requiredControls = controls(ids))
                }
            }
        } else {
            showSection(viewId("trim_start"))
            capture(directory, "trim-start")
            showSection(viewId("trim_end"))
            capture(directory, "trim-end")
        }
        if (InstrumentationRegistry.getArguments().getString("captureInspector") == "true") captureInspector(directory)
        if (saved.sequence.staticTitle != null) captureTitleControls(directory)
        if (InstrumentationRegistry.getArguments().getString("captureAudio") == "true") captureAudioControls(directory)
        assertEquals("Capturing UI changed the saved draft.", saved, ProjectStore(context).get(saved.id))
        assertEquals("Capturing UI changed the source.", sourceHash, hash(requireNotNull(fixtureUri)))
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "\nEDITOR_VISUAL_CAPTURES ${directory.absolutePath}\n")
        })
    }

    private fun applyVisualCapturePreset() {
        val preset = InstrumentationRegistry.getArguments().getString("visualPreset") ?: return
        require(preset in setOf("square", "portrait", "landscape"))
        await("The selected source/profile did not qualify visual controls.") {
            var enabled = false
            requireNotNull(scenario).onActivity {
                requireEditorScreen(it)
                enabled = it.findViewById<MaterialRadioButton>(
                    viewId("editor_visual_fit"))?.isEnabled == true
            }
            enabled
        }
        val id = requireNotNull(project).id
        requireNotNull(scenario).onActivity {
            it.findViewById<VisualInspectorView>(viewId("editor_visual_inspector")).selectSection(VisualInspectorSection.CANVAS)
            it.findViewById<MaterialRadioButton>(viewId("editor_visual_ratio_$preset")).performClick()
            it.findViewById<com.google.android.material.button.MaterialButton>(viewId("editor_visual_apply")).performClick()
        }
        await("The explicit visual canvas was not saved.") {
            ProjectStore(context).get(id)?.hasVisualEdits == true
        }
        project = requireNotNull(ProjectStore(context).get(id))
        expectedRevision = requireNotNull(ProjectStore(context).readEditState(id)).revision
        await("The actual composed bitmap was not presented after Apply.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = (it.findViewById<View>(viewId("source_preview")) as? ImageView)?.let(::presentedImageReady) == true
            }
            ready
        }
    }

    private fun applyAudioCapturePreset() {
                val name = InstrumentationRegistry.getArguments().getString("audioMusicName") ?: return
                require(name.matches(Regex("[A-Za-z0-9_-]+\\.m4a")))
                val uri = Uri.parse("content://org.libreframe.app.test.media/$name")
                musicFixtureUri = uri
                musicPreviouslyGranted = MediaAccess(context).hasReadGrant(uri)
                if (name == "render-music-mono.m4a" || name == "render-music-stereo.m4a")
                    MusicAudioFixtures.source(context, if (name.contains("stereo")) 2 else 1)
                val selected = MediaFixtures.grant(name)
                lateinit var owner: EditorViewModel
                requireNotNull(scenario).onActivity { owner = ViewModelProvider(it)[EditorViewModel::class.java] }
                val request = owner.beginMusicSelection(requireNotNull(project).id, MusicPickerPurpose.ADD)
                val pending = requireNotNull(owner.completeMusicSelection(request.requestId, selected, MediaFixtures.flags))
                require(requireNotNull(pending.source).durationUs > 1_300_000) {
                    "The native music capture fixture must contain more than 1.3 seconds of supported AAC-LC."
                }
                requireNotNull(scenario).recreate()
                await("Music metadata did not reach the actual audio controls.") {
                    var ready = false
                    requireNotNull(scenario).onActivity {
                        ready = it.findViewById<View>(R.id.editor_audio_range)?.isShown == true
                    }
                    ready
                }
                requireNotNull(scenario).onActivity {
                    val values = mapOf(
                        R.id.editor_audio_source_gain_input to "-6.123",
                        R.id.editor_audio_start_input to "100001",
                        R.id.editor_audio_end_input to "1200001",
                        R.id.editor_audio_placement_input to "100001",
                        R.id.editor_audio_music_gain_input to "-9.123",
                        R.id.editor_audio_fade_in_input to "50001",
                        R.id.editor_audio_fade_out_input to "100001",
                    )
                    values.forEach { (id, value) -> it.findViewById<TitleTextInput>(id).setText(value) }
                    if (InstrumentationRegistry.getArguments().getString("audioSourceMuted") == "true")
                        it.findViewById<MaterialRadioButton>(R.id.editor_audio_source_muted).performClick()
                    it.findViewById<MaterialButton>(R.id.editor_audio_review).performClick()
                }
                await("The actual music review did not enable Apply.") {
                    var ready = false
                    requireNotNull(scenario).onActivity { ready = it.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled }
                    ready
                }
                requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_apply).performClick() }
                await("The actual music controls did not save their track.") {
                    ProjectStore(context).get(requireNotNull(project).id)?.sequence?.musicTrack != null
                }
                project = requireNotNull(ProjectStore(context).get(requireNotNull(project).id))
                expectedRevision = requireNotNull(ProjectStore(context).readEditState(requireNotNull(project).id)).revision
                val track = requireNotNull(requireNotNull(project).sequence.musicTrack)
                assertEquals(100_001L, track.sourceStartUs)
                assertEquals(1_200_001L, track.sourceEndUs)
                assertEquals(100_001L, track.projectStartUs)
                assertEquals(50_001L, track.fadeInUs)
                assertEquals(100_001L, track.fadeOutUs)
                assertEquals(-9123, track.gainMilliDb)
                await("The saved music editor did not present its actual still frame.") {
                    var ready = false
                    requireNotNull(scenario).onActivity {
                        ready = (it.findViewById<View>(viewId("source_preview")) as? ImageView)?.let(::presentedImageReady) == true
                    }
                    ready
                }
            }

    private fun captureAudioControls(directory: File) {
                val names = mutableListOf("source_on", "source_muted", "source_gain", "music_asset", "add",
                    "replace", "relink", "remove", "times", "range", "placement", "music_gain", "fade_in", "fade_out",
                    "status", "summary", "details", "review", "apply", "cancel", "listen", "stop")
                val state = InstrumentationRegistry.getArguments().getString("audioCaptureState") ?: "saved"
                require(state in setOf("saved", "draft", "clipping", "unavailable"))
                if (state == "unavailable") {
                    check(!musicPreviouslyGranted) { "Unavailable captures must not revoke preexisting read access." }
                    MediaAccess(context).releaseRead(requireNotNull(musicFixtureUri))
                    requireNotNull(scenario).moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                    requireNotNull(scenario).moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    await("The actual unavailable-music state did not become visible.") {
                        var unavailable = false
                        requireNotNull(scenario).onActivity {
                            val status = it.findViewById<TextView>(R.id.editor_audio_status).text.toString()
                            unavailable = status.contains("grant", true) || status.contains("read", true) || status.contains("unavailable", true)
                        }
                        unavailable
                    }
                } else if (state != "saved") {
                    requireNotNull(scenario).onActivity {
                        it.findViewById<TitleTextInput>(R.id.editor_audio_music_gain_input).setText(if (state == "clipping") "12" else "-7.123")
                        if (state == "clipping") it.findViewById<MaterialButton>(R.id.editor_audio_review).performClick()
                    }
                    if (state == "clipping") await("The clipping fixture did not produce an honest blocking receipt.") {
                        var clipping = false
                        requireNotNull(scenario).onActivity {
                            clipping = it.findViewById<TextView>(R.id.editor_audio_summary).text.startsWith("Clipping detected.") &&
                                it.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled &&
                                !it.findViewById<MaterialButton>(R.id.editor_audio_listen).isEnabled
                        }
                        clipping
                    }
                }
                for (name in names) {
                    val id = viewId("editor_audio_$name")
                    var shown = false
                    requireNotNull(scenario).onActivity { shown = it.findViewById<View>(id)?.isShown == true }
                    if (!shown) continue
                    check(showControlRegion(listOf(id))) { "Audio control cannot fit the viewport: $name" }
                    capture(directory, "audio-$state-$name", requiredControls = controls(listOf(id)))
                }
                val exactId = viewId("editor_audio_exact")
                check(showControlRegion(listOf(exactId)))
                requireNotNull(scenario).onActivity {
                    val raw = requireNotNull(it.findViewById<AudioEditorView>(R.id.editor_audio).captureRawDraft())
                    check(!raw.exactExpanded) { "Precise sound inputs must be secondary and initially collapsed." }
                    it.findViewById<MaterialButton>(exactId).performClick()
                }
                for (field in listOf("source_gain", "start", "end", "placement", "music_gain", "fade_in", "fade_out")) {
                    val id = viewId("editor_audio_${field}_input")
                    check(showControlRegion(listOf(id), parentRows = true)) { "Precise sound field cannot fit: $field" }
                    capture(directory, "audio-$state-exact-$field", requiredControls = controls(listOf(id), parentRows = true))
                }
                requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(exactId).performClick() }
                var hasReceipt = false
                requireNotNull(scenario).onActivity { hasReceipt = it.findViewById<View>(R.id.editor_audio_details).isShown }
                if (hasReceipt) {
                    check(showControlRegion(listOf(R.id.editor_audio_details)))
                    requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_details).performClick() }
                    var top = 0
                    var height = 0
                    var pageHeight = 1
                    requireNotNull(scenario).onActivity {
                        val receipt = it.findViewById<TextView>(R.id.editor_audio_receipt)
                        val scroll = requireNotNull(findScroll(it.window.decorView))
                        val location = IntArray(2).also(receipt::getLocationOnScreen)
                        val viewport = IntArray(2).also(scroll::getLocationOnScreen)
                        top = location[1] - viewport[1] + scroll.scrollY - scroll.paddingTop
                        height = receipt.height
                        pageHeight = (scroll.height - scroll.paddingTop - scroll.paddingBottom - context.editorDp(16)).coerceAtLeast(1)
                        File(directory, "audio-receipt-text.json").writeText(JSONObject().put("text", receipt.text.toString())
                            .put("secondaryDetailsExpanded", true).toString(2))
                    }
                    for ((index, offset) in (0 until height step pageHeight).withIndex()) {
                        requireNotNull(scenario).onActivity { requireNotNull(findScroll(it.window.decorView)).scrollTo(0, top + offset) }
                        capture(directory, "audio-$state-receipt-${index + 1}")
                    }
                    requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_details).performClick() }
                }
            }

    private fun applyTitleCapturePreset() {
        val textCase = InstrumentationRegistry.getArguments().getString("titleTextCase") ?: return
        val text = when (textCase) {
            "static" -> "Title 123"
            "rtl" -> "שלום 123 / العربية"
            "combining" -> "A\u0301 123 / 中文"
            else -> error("Unknown authored title fixture: $textCase")
        }
        val before = requireNotNull(project)
        require(before.sourceDisplayName.startsWith("render-")) { "Title captures require a tagged render fixture." }
        requireNotNull(scenario).onActivity {
            it.findViewById<MaterialButton>(viewId("editor_title_add")).performClick()
            it.findViewById<TitleTextInput>(viewId("editor_title_text")).setText(text)
            it.findViewById<com.google.android.material.textfield.TextInputEditText>(viewId("editor_title_start_input")).setText("100001")
            it.findViewById<MaterialButton>(viewId("editor_title_review")).performClick()
        }
        if (before.sequence.canvas == null) {
            await("The explicit legacy title canvas consent was not shown.") {
                var accepted = false
                requireNotNull(scenario).onActivity {
                    WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { root ->
                        findNamedButton(root, context.getString(R.string.editor_title_adopt_canvas))
                    }?.let { accepted = it.performClick() }
                }
                accepted
            }
        }
        await("The actual candidate title frame was not reviewed.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = it.findViewById<MaterialButton>(viewId("editor_title_apply"))?.isEnabled == true &&
                    it.findViewById<View>(viewId("source_preview"))?.getTag(viewId("editor_title_presentation")) is TitleFramePresentation
            }
            ready
        }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(viewId("editor_title_apply")).performClick() }
        await("The authored title was not saved.") {
            ProjectStore(context).get(before.id)?.sequence?.staticTitle?.text == text
        }
        project = requireNotNull(ProjectStore(context).get(before.id))
        expectedRevision = requireNotNull(ProjectStore(context).readEditState(before.id)).revision
        await("The saved title's initial actual frame was not presented.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = (it.findViewById<View>(viewId("source_preview")) as? ImageView)?.let(::presentedImageReady) == true
            }
            ready
        }
        // Select an actual scheduled frame inside the off-grid title interval, not merely a prepared clock.
        requireNotNull(scenario).onActivity {
            repeat(4) { _ -> it.findViewById<MaterialButton>(viewId("editor_later_frame")).performClick() }
        }
        await("No saved actual frame inside the title's project interval was presented.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                val image = it.findViewById<View>(viewId("source_preview")) as? ImageView
                val receipt = image?.getTag(viewId("editor_preview_presentation")) as? EditorPresentedFrame
                val title = requireNotNull(project).sequence.staticTitle
                val time = receipt?.sourceTimeUs?.minus(requireNotNull(project).trimStartUs)
                ready = image != null && presentedImageReady(image) && title != null && time != null &&
                    time >= title.startUs && time < title.endUs &&
                    image.getTag(viewId("editor_title_presentation")) == null
            }
            ready
        }
    }

    private fun restoreSavedTitleCaptureFrame() {
        val saved = requireNotNull(project)
        val title = saved.sequence.staticTitle ?: return
        await("No current-revision saved bitmap was presented after all capture presets.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                val image = it.findViewById<View>(viewId("source_preview")) as? ImageView
                ready = image != null && presentedImageReady(image) &&
                    image.getTag(viewId("editor_title_presentation")) == null
            }
            ready
        }
        // Audio Apply legitimately resets the still to frame zero; seek again after the final revision.
        repeat(300) {
            var sourceTimeUs = 0L
            requireNotNull(scenario).onActivity { activity ->
                val image = activity.findViewById<ImageView>(viewId("source_preview"))
                check(presentedImageReady(image))
                val receipt = image.getTag(viewId("editor_preview_presentation")) as EditorPresentedFrame
                check(receipt.token.projectId == saved.id && receipt.token.revision == expectedRevision)
                sourceTimeUs = receipt.sourceTimeUs
            }
            val projectTimeUs = sourceTimeUs - saved.trimStartUs
            if (projectTimeUs >= title.startUs && projectTimeUs < title.endUs) return
            val action = if (projectTimeUs < title.startUs) "editor_later_frame" else "editor_earlier_frame"
            requireNotNull(scenario).onActivity { activity ->
                val button = activity.findViewById<MaterialButton>(viewId(action))
                check(button.isEnabled && button.performClick()) { "Cannot seek a saved frame inside the unchanged title interval." }
            }
            await("Frame stepping did not present a new actual bitmap at the final saved revision.") {
                var ready = false
                requireNotNull(scenario).onActivity { activity ->
                    val image = activity.findViewById<View>(viewId("source_preview")) as? ImageView
                    val receipt = image?.getTag(viewId("editor_preview_presentation")) as? EditorPresentedFrame
                    ready = image != null && presentedImageReady(image) && receipt != null &&
                        receipt.token.revision == expectedRevision && receipt.sourceTimeUs != sourceTimeUs &&
                        image.getTag(viewId("editor_title_presentation")) == null
                }
                ready
            }
        }
        error("No actual saved frame inside the unchanged title interval was reachable within the bounded render profile.")
    }

    private fun findNamedButton(view: View, label: String): android.widget.Button? {
        if (view is android.widget.Button && view.text.toString().equals(label, true)) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findNamedButton(view.getChildAt(index), label)?.let { return it }
        return null
    }

    private fun captureTitleControls(directory: File) {
        for (name in listOf("text", "times", "range", "align_start", "align_center", "align_end",
            "size", "left", "top", "width", "height", "summary", "details", "receipt", "review", "apply", "cancel", "delete")) {
            val id = viewId("editor_title_$name")
            if (name == "receipt") {
                val detailsId = viewId("editor_title_details")
                check(showControlRegion(listOf(detailsId))) { "The secondary title details control cannot fit the viewport." }
                requireNotNull(scenario).onActivity {
                    val details = it.findViewById<MaterialButton>(detailsId)
                    check(!details.isChecked) { "Title details must be collapsed by default." }
                    details.performClick()
                }
                instrumentation.waitForIdleSync()
                try {
                    captureExpandedTitleReceipt(directory, id)
                } finally {
                    requireNotNull(scenario).onActivity {
                        val details = it.findViewById<MaterialButton>(detailsId)
                        if (details.isChecked) details.performClick()
                    }
                    instrumentation.waitForIdleSync()
                }
            } else {
                check(showControlRegion(listOf(id))) { "Title control cannot fit the viewport: $name" }
                capture(directory, "title-$name", requiredControls = controls(listOf(id)))
            }
        }
        captureDropdown(directory, "title-style", viewId("editor_title_style"))
        captureDropdown(directory, "title-color", viewId("editor_title_color"))
    }

    private fun captureExpandedTitleReceipt(directory: File, id: Int) {
        var height = 0
        var pageHeight = 1
        var top = 0
        var receiptText = ""
        requireNotNull(scenario).onActivity {
            val view = it.findViewById<TextView>(id)
            check(view.isShown && view.height > 0) { "Expand the actual full receipt before capturing it." }
            val scroll = requireNotNull(findScroll(it.window.decorView))
            val location = IntArray(2).also(view::getLocationOnScreen)
            val viewport = IntArray(2).also(scroll::getLocationOnScreen)
            top = location[1] - viewport[1] + scroll.scrollY - scroll.paddingTop
            height = view.height
            pageHeight = (scroll.height - scroll.paddingTop - scroll.paddingBottom - context.editorDp(16)).coerceAtLeast(1)
            receiptText = view.text.toString()
        }
        File(directory, "title-receipt-text.json").writeText(JSONObject()
            .put("text", receiptText).put("secondaryDetailsExpanded", true)
            .put("heightPx", height).put("pageHeightPx", pageHeight).toString(2))
        for ((index, offset) in (0 until height step pageHeight).withIndex()) {
            requireNotNull(scenario).onActivity {
                requireNotNull(findScroll(it.window.decorView)).scrollTo(0, (top + offset).coerceAtLeast(0))
            }
            capture(directory, "title-receipt-${index + 1}")
        }
    }

    private fun showSection(id: Int, requireVisible: Boolean = true) {
        requireNotNull(scenario).onActivity {
            requireEditorScreen(it)
            val name = runCatching { context.resources.getResourceEntryName(id) }.getOrDefault(id.toString())
            val view = requireNotNull(it.findViewById<View>(id)) {
                "Missing editor control: $name. ${uiDiagnostics(it)}"
            }
            check(!requireVisible || view.isShown) { "Editor control is hidden: $name. ${uiDiagnostics(it)}" }
            centerRegionInScroll(it, listOf(view))
        }
        instrumentation.waitForIdleSync()
    }

    private fun controls(ids: List<Int>, parentRows: Boolean = false): List<View> {
        var views = emptyList<View>()
        requireNotNull(scenario).onActivity { activity ->
            views = ids.map { id ->
                val view = requireNotNull(activity.findViewById<View>(id))
                if (parentRows) view.parent as View else view
            }
        }
        return views
    }

    private fun showControlRegion(ids: List<Int>, parentRows: Boolean = false): Boolean {
        instrumentation.waitForIdleSync()
        var fits = false
        requireNotNull(scenario).onActivity { activity ->
            val targets = ids.map { id ->
                val view = requireNotNull(activity.findViewById<View>(id))
                check(view.isShown) { "Requested control is hidden: ${context.resources.getResourceEntryName(id)}" }
                if (parentRows) view.parent as View else view
            }
            fits = centerRegionInScroll(activity, targets)
        }
        instrumentation.waitForIdleSync()
        return fits
    }

    private fun centerRegionInScroll(activity: MainActivity, targets: List<View>): Boolean {
        val scroll = requireNotNull(findScroll(activity.window.decorView)) { "The editor has no scrollable viewport." }
        val region = Rect()
        targets.forEachIndexed { index, view ->
            val location = IntArray(2).also(view::getLocationOnScreen)
            val bounds = Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
            if (index == 0) region.set(bounds) else region.union(bounds)
        }
        val location = IntArray(2).also(scroll::getLocationOnScreen)
        val top = location[1] + scroll.paddingTop
        val bottom = location[1] + scroll.height - scroll.paddingBottom
        val margin = (8 * context.resources.displayMetrics.density).toInt()
        if (region.height() + margin * 2 > bottom - top) return false
        val delta = region.centerY() - (top + bottom) / 2
        scroll.scrollTo(scroll.scrollX, (scroll.scrollY + delta).coerceAtLeast(0))
        return true
    }

    private fun captureInspector(directory: File) {
        val owner = requireNotNull(scenario)
        fun page(section: VisualInspectorSection) {
            owner.onActivity {
                val inspector = requireNotNull(it.findViewById<VisualInspectorView>(viewId("editor_visual_inspector")))
                inspector.selectSection(section)
            }
            instrumentation.waitForIdleSync()
        }
        fun shot(name: String, names: List<String>, rows: Boolean = false) {
            val ids = names.map(::viewId)
            if (showControlRegion(ids, rows)) {
                capture(directory, name, requiredControls = controls(ids, rows))
            } else {
                for ((index, id) in ids.withIndex()) {
                    if (showControlRegion(listOf(id), rows)) {
                        capture(directory, "$name-${index + 1}", requiredControls = controls(listOf(id), rows))
                    } else {
                        check(rows) { "Inspector control cannot fit the viewport: ${names[index]}" }
                        val row = controls(listOf(id), parentRows = true).single() as ViewGroup
                        var children = emptyList<View>()
                        owner.onActivity {
                            children = (0 until row.childCount).map { row.getChildAt(it) }.filter { it.isShown }
                        }
                        for ((childIndex, child) in children.withIndex()) {
                            owner.onActivity {
                                check(centerRegionInScroll(it, listOf(child))) { "Inspector row child cannot fit: ${names[index]}" }
                            }
                            instrumentation.waitForIdleSync()
                            capture(directory, "$name-${index + 1}-part-${childIndex + 1}", requiredControls = listOf(child))
                        }
                    }
                }
            }
        }
        fun viewsShot(name: String, targets: List<View>) {
            var fits = false
            owner.onActivity { fits = centerRegionInScroll(it, targets) }
            instrumentation.waitForIdleSync()
            if (fits) {
                capture(directory, name, requiredControls = targets)
            } else for ((index, target) in targets.withIndex()) {
                owner.onActivity {
                    check(centerRegionInScroll(it, listOf(target))) { "Control cannot fit the viewport: $name" }
                }
                instrumentation.waitForIdleSync()
                capture(directory, "$name-${index + 1}", requiredControls = listOf(target))
            }
        }
        page(VisualInspectorSection.PICTURE)
        shot("picture-fit-fill", listOf("editor_visual_fit", "editor_visual_fill"))
        shot("picture-rotation", listOf("editor_visual_rotate_left", "editor_visual_rotate_right"))
        captureDropdown(directory, "picture-rotation", viewId("editor_visual_rotation_choice"))
        shot("picture-mirrors", listOf("editor_visual_mirror_x", "editor_visual_mirror_y"))
        for (name in listOf("scale", "position_x", "position_y")) {
            shot("picture-$name", listOf("editor_visual_$name"), rows = true)
        }
        for (axis in listOf("horizontal", "vertical")) {
            var targets = emptyList<View>()
            owner.onActivity {
                val slider = requireNotNull(it.findViewById<View>(viewId("editor_visual_crop_$axis")))
                val panel = slider.parent as ViewGroup
                val index = panel.indexOfChild(slider)
                targets = listOf(panel.getChildAt(index - 2), panel.getChildAt(index - 1), slider)
            }
            viewsShot("picture-crop-$axis", targets)
        }
        page(VisualInspectorSection.CANVAS)
        shot("canvas-ratios", listOf("editor_visual_ratio_landscape", "editor_visual_ratio_square", "editor_visual_ratio_portrait"))
        captureDropdown(directory, "canvas-background", viewId("editor_visual_background_choice"))
        page(VisualInspectorSection.ADJUST)
        for (name in listOf("exposure", "contrast", "saturation")) {
            shot("adjust-$name", listOf("editor_visual_$name"), rows = true)
        }
        shot("adjust-compare", listOf("editor_visual_compare"))
    }

    private fun captureDropdown(directory: File, name: String, id: Int) {
        check(showControlRegion(listOf(id), parentRows = true)) { "Dropdown field cannot fit the viewport: $name" }
        capture(directory, "$name-choice", requiredControls = controls(listOf(id), parentRows = true))
        requireNotNull(scenario).onActivity { it.findViewById<MaterialAutoCompleteTextView>(id).showDropDown() }
        fun popupList(): ListView? = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::findList)
        try {
            await("The actual $name dropdown did not open.") {
                var open = false
                requireNotNull(scenario).onActivity { open = popupList()?.isShown == true }
                open
            }
            var count = 0
            requireNotNull(scenario).onActivity { count = requireNotNull(popupList()).count }
            check(count > 0) { "The $name dropdown has no real options." }
            for (index in 0 until count) {
                requireNotNull(scenario).onActivity { requireNotNull(popupList()).setSelectionFromTop(index, 0) }
                instrumentation.waitForIdleSync()
                var row: View? = null
                try {
                    await("Dropdown option $index is not fully reachable: $name") {
                        var visible = false
                        requireNotNull(scenario).onActivity {
                            val list = requireNotNull(popupList())
                            row = list.getChildAt(index - list.firstVisiblePosition)
                            row?.let { target ->
                                val location = IntArray(2).also(target::getLocationOnScreen)
                                val full = Rect(location[0], location[1], location[0] + target.width, location[1] + target.height)
                                val clipped = Rect()
                                visible = visibleScreenRect(target, clipped) && clipped.contains(full)
                            }
                        }
                        visible
                    }
                } catch (error: Exception) {
                    val geometry = JSONObject()
                    requireNotNull(scenario).onActivity {
                        fun bounds(view: View): JSONObject {
                            val screen = IntArray(2).also(view::getLocationOnScreen)
                            val window = IntArray(2).also(view::getLocationInWindow)
                            val clipped = Rect()
                            val shown = view.getGlobalVisibleRect(clipped)
                            val screenVisible = Rect()
                            visibleScreenRect(view, screenVisible)
                            return JSONObject().put("class", view.javaClass.name)
                                .put("screenX", screen[0]).put("screenY", screen[1])
                                .put("windowX", window[0]).put("windowY", window[1])
                                .put("width", view.width).put("height", view.height)
                                .put("globalVisibleRect", clipped.flattenToString())
                                .put("visibleScreenRect", screenVisible.flattenToString()).put("shown", shown)
                        }
                        val list = popupList()
                        geometry.put("option", index).put("rootCount", WindowInspector.getGlobalWindowViews().size)
                        if (list != null) {
                            geometry.put("list", bounds(list)).put("root", bounds(list.rootView))
                                .put("firstVisiblePosition", list.firstVisiblePosition)
                                .put("lastVisiblePosition", list.lastVisiblePosition)
                            list.getChildAt(index - list.firstVisiblePosition)?.let { geometry.put("optionView", bounds(it)) }
                        }
                    }
                    val prefix = "$name-option-${index + 1}-failure"
                    File(directory, "$prefix.json").writeText(geometry.toString(2))
                    instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                        try {
                            File(directory, "$prefix.png").outputStream().use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    throw IllegalStateException("${error.message}\nPOPUP_GEOMETRY ${geometry}\nEvidence: ${directory.absolutePath}", error)
                }
                capture(directory, "$name-option-${index + 1}", requiredControls = listOf(requireNotNull(row)))
            }
        } finally {
            requireNotNull(scenario).onActivity { it.findViewById<MaterialAutoCompleteTextView>(id).dismissDropDown() }
            instrumentation.waitForIdleSync()
        }
    }

    private fun findList(view: View): ListView? {
        if (view is ListView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findList(view.getChildAt(index))?.let { return it }
        return null
    }

    private fun prepareVisibleNativeFrame() {
        val rendered = AtomicBoolean(false)
        var composed = false
        requireNotNull(scenario).onActivity {
            val view = it.findViewById<View>(viewId("source_preview"))
            if (view is ImageView) {
                check(presentedImageReady(view)) { "Assign the actual composed bitmap and frame receipt before capturing." }
                composed = true
                return@onActivity
            }
            val video = view as VideoView
            video.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendered.set(true)
                false
            }
            // Reopen after installing the listener: a previous preparation may have emitted the event.
            video.setVideoURI(Uri.parse(requireNotNull(project).sourceUri))
            video.start()
        }
        if (composed) {
            instrumentation.waitForIdleSync()
            return
        }
        await("The reopened raw player did not prepare.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = it.findViewById<VideoView>(viewId("source_preview")).duration > 0
            }
            ready
        }
        requireNotNull(scenario).onActivity {
            val video = it.findViewById<VideoView>(viewId("source_preview"))
            video.seekTo((captureSourceTimeUs / 1_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            video.start()
        }
        await("Native first-frame rendering was not reported; a prepared clock is insufficient.") {
            var advanced = false
            requireNotNull(scenario).onActivity {
                val video = it.findViewById<VideoView>(viewId("source_preview"))
                advanced = video.isPlaying && video.currentPosition.toLong() >= captureSourceTimeUs / 1_000 + 150
            }
            rendered.get() && advanced
        }
        requireNotNull(scenario).onActivity {
            it.findViewById<VideoView>(viewId("source_preview")).pause()
            WindowInspector.getGlobalWindowViews().forEach(::hideMediaControllers)
        }
        instrumentation.waitForIdleSync()
    }

    private fun capture(
        directory: File,
        section: String,
        requireSourcePixels: Boolean = false,
        requiredControls: List<View> = emptyList(),
    ) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
        val report = JSONObject()
        val visiblePreview = Rect()
        val controlFailures = mutableListOf<String>()
        requireNotNull(scenario).onActivity {
            check(captureConfigurationMatches(it)) {
                "Actual capture configuration differs from the requested night/orientation: " +
                    "captureNight=$captureNight captureOrientation=$captureOrientation " +
                    "uiMode=${it.resources.configuration.uiMode} orientation=${it.resources.configuration.orientation} " +
                    "window=${it.window.decorView.width}×${it.window.decorView.height}"
            }
            val view = requireNotNull(it.findViewById<View>(viewId("source_preview")))
            val parent = view.parent as View
            val location = IntArray(2).also(view::getLocationOnScreen)
            val parentLocation = IntArray(2).also(parent::getLocationOnScreen)
            val contentCenter = parentLocation[0] + parent.paddingLeft +
                (parent.width - parent.paddingLeft - parent.paddingRight) / 2.0
            val config = it.resources.configuration
            visibleScreenRect(view, visiblePreview)
            report.put("section", section).put("api", Build.VERSION.SDK_INT)
                .put("captureNightRequested", captureNight ?: JSONObject.NULL)
                .put("captureOrientationRequested", captureOrientation ?: JSONObject.NULL)
                .put("requestedConfigurationVerified", captureConfigurationMatches(it))
                .put("density", it.resources.displayMetrics.density)
                .put("fontScale", config.fontScale).put("orientation", config.orientation)
                .put("nightMask", config.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                .put("windowWidthPx", it.window.decorView.width).put("windowHeightPx", it.window.decorView.height)
                .put("uiMode", config.uiMode).put("source", requireNotNull(project).sourceDisplayName)
                .put("sourceMetadata", sourceMetadata)
                .put("requestedCaptureSourceTimeUs", captureSourceTimeUs)
                .put("previewLeftPx", location[0]).put("previewTopPx", location[1])
                .put("previewWidthPx", view.width).put("previewHeightPx", view.height)
                .put("previewParentContentCenterXPx", contentCenter)
                .put("previewCenterDeltaXPx", location[0] + view.width / 2.0 - contentCenter)
                .put("trimStartUs", requireNotNull(project).trimStartUs)
                .put("trimEndUs", requireNotNull(project).trimEndUs)
                .put("precision", "This is UI evidence, not frame-accuracy or preview/export parity qualification.")
                .put("frameReadiness", if (view is VideoView) "MEDIA_INFO_VIDEO_RENDERING_START plus advancing playback"
                    else "Actual composed bitmap plus current-token EditorPresentedFrame receipt")
            if (view is ImageView) {
                val receipt = view.getTag(viewId("editor_preview_presentation")) as? EditorPresentedFrame
                report.put("presentedSourceTimeUs", receipt?.sourceTimeUs)
                requireNotNull(project).sequence.staticTitle?.let { title ->
                    val projectTime = receipt?.sourceTimeUs?.minus(requireNotNull(project).trimStartUs)
                    check(projectTime != null && projectTime >= title.startUs && projectTime < title.endUs &&
                        view.getTag(viewId("editor_title_presentation")) == null) {
                        "A title capture requires a saved, current-revision actual frame inside its title interval."
                    }
                    report.put("titleId", title.id).put("titleText", title.text)
                        .put("titleStartProjectUs", title.startUs).put("titleEndProjectUs", title.endUs)
                        .put("presentedProjectTimeUs", projectTime)
                        .put("titleActiveAtPresentedFrame", true)
                        .put("titleReviewCandidate", view.getTag(viewId("editor_title_presentation")) != null)
                        .put("titlePrimaryReceipt", it.findViewById<TextView>(viewId("editor_title_summary")).text.toString())
                        .put("titleFontLayoutDetailsExpanded", it.findViewById<MaterialButton>(viewId("editor_title_details")).isChecked)
                }
            } else if (view is VideoView) {
                report.put("approximatePlaybackPositionUs", view.currentPosition.toLong() * 1_000)
            }
            val controlBounds = JSONArray()
            fun inspect(control: View) {
                val location = IntArray(2).also(control::getLocationOnScreen)
                val full = Rect(location[0], location[1], location[0] + control.width, location[1] + control.height)
                val visible = Rect()
                val shown = visibleScreenRect(control, visible)
                val name = if (control.id == View.NO_ID) control.javaClass.simpleName
                    else runCatching { context.resources.getResourceEntryName(control.id) }.getOrDefault(control.id.toString())
                val controlState = JSONObject().put("name", name).put("class", control.javaClass.name)
                    .put("left", full.left).put("top", full.top).put("right", full.right).put("bottom", full.bottom)
                    .put("visibleLeft", visible.left).put("visibleTop", visible.top)
                    .put("visibleRight", visible.right).put("visibleBottom", visible.bottom)
                    .put("widthDp", control.width / context.resources.displayMetrics.density)
                    .put("heightDp", control.height / context.resources.displayMetrics.density)
                    .put("enabled", control.isEnabled).put("focused", control.hasFocus())
                    .put("contentDescription", control.contentDescription?.toString())
                if (control is TextView) controlState.put("text", control.text.toString())
                if (control is android.widget.CompoundButton) controlState.put("checked", control.isChecked)
                if (control is MaterialButton && control.isCheckable) controlState.put("checked", control.isChecked)
                if (control is Slider) controlState.put("value", control.value)
                if (control is RangeSlider) controlState.put("values", JSONArray(control.values))
                if (control is android.widget.EditText) {
                    controlState.put("selectionStart", control.selectionStart).put("selectionEnd", control.selectionEnd)
                    control.text?.let {
                        controlState.put("composingStart", android.view.inputmethod.BaseInputConnection.getComposingSpanStart(it))
                            .put("composingEnd", android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(it))
                    }
                }
                controlBounds.put(controlState)
                if (!shown || visible.left > full.left + 1 || visible.top > full.top + 1 ||
                    visible.right < full.right - 1 || visible.bottom < full.bottom - 1) controlFailures += "$name is clipped"
                if (control is MaterialButton || control is MaterialRadioButton || control is MaterialAutoCompleteTextView ||
                    control is Slider || control is RangeSlider || control is android.widget.EditText ||
                    control.parent is android.widget.AbsListView) {
                    val minimum = kotlin.math.ceil(48.0 * context.resources.displayMetrics.density).toInt()
                    if (control.width < minimum || control.height < minimum) controlFailures += "$name has a target smaller than 48dp"
                }
                if (control is RangeSlider) {
                    val provider = control.accessibilityNodeProvider
                    for (thumb in control.values.indices) {
                        val node = provider?.createAccessibilityNodeInfo(thumb)
                        val bounds = Rect()
                        node?.getBoundsInParent(bounds)
                        val minimum = kotlin.math.ceil(48.0 * context.resources.displayMetrics.density).toInt()
                        if (node == null || bounds.width() < minimum || bounds.height() < minimum)
                            controlFailures += "$name thumb $thumb lacks a 48dp accessibility target"
                    }
                }
                if (control is TextView) {
                    val available = control.height - control.compoundPaddingTop - control.compoundPaddingBottom
                    if ((control.layout?.height ?: 0) > available + 1) controlFailures += "$name text is vertically clipped"
                    if (control.layout?.let { layout ->
                        (0 until layout.lineCount).any { layout.getEllipsisCount(it) > 0 }
                    } == true) controlFailures += "$name text is ellipsized"
                }
                if (control is ViewGroup) for (index in 0 until control.childCount) {
                    val child = control.getChildAt(index)
                    if (child.isShown) inspect(child)
                }
            }
            requiredControls.forEach(::inspect)
            report.put("controlBounds", controlBounds).put("controlReachabilityFailures", JSONArray(controlFailures))
        }
        // UiAutomation includes SurfaceView pixels; drawing the View hierarchy does not.
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            var nonBlackSamples: Int? = null
            if (requireSourcePixels) {
                check(visiblePreview.intersect(0, 0, bitmap.width, bitmap.height)) { "Preview is outside the screenshot." }
                val insetX = visiblePreview.width() / 10
                val insetY = visiblePreview.height() / 10
                visiblePreview.inset(insetX, insetY)
                check(visiblePreview.width() > 0 && visiblePreview.height() > 0)
                var lit = 0
                for (row in 0 until 6) for (column in 0 until 6) {
                    val x = visiblePreview.left + (column + 1) * visiblePreview.width() / 7
                    val y = visiblePreview.top + (row + 1) * visiblePreview.height() / 7
                    val pixel = bitmap.getPixel(x, y)
                    if (android.graphics.Color.red(pixel) > 30 || android.graphics.Color.green(pixel) > 30 ||
                        android.graphics.Color.blue(pixel) > 30) lit++
                }
                report.put("nonBlackSourceSamples", lit).put("sourcePixelSamples", 36)
                nonBlackSamples = lit
            }
            File(directory, "$section.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            report.put("screenshotWidthPx", bitmap.width).put("screenshotHeightPx", bitmap.height)
            File(directory, "$section.json").writeText(report.toString(2))
            if (requireSourcePixels) {
                val orientedWidth = sourceMetadata.getInt("orientedWidth")
                val orientedHeight = sourceMetadata.getInt("orientedHeight")
                var rawGeometryError: String? = null
                requireNotNull(scenario).onActivity {
                    val video = it.findViewById<View>(viewId("source_preview")) as? VideoView
                    if (video != null && kotlin.math.abs(video.width - video.height * orientedWidth.toDouble() / orientedHeight) > 2) {
                        rawGeometryError = "Raw preview aspect differs from probed oriented source $orientedWidth × $orientedHeight."
                    }
                }
                check(rawGeometryError == null) { "$rawGeometryError Evidence: ${directory.absolutePath}" }
            }
            check(controlFailures.isEmpty()) {
                "Reachability failed: ${controlFailures.joinToString()}. Evidence: ${directory.absolutePath}"
            }
            check(nonBlackSamples == null || nonBlackSamples >= 9) {
                "Native preview is black/empty despite a running clock ($nonBlackSamples/36 non-black samples). Evidence: ${directory.absolutePath}"
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun recordSourceOracle(directory: File) {
        val extractor = MediaExtractor()
        val retriever = MediaMetadataRetriever()
        try {
            val uri = requireNotNull(fixtureUri)
            extractor.setDataSource(context, uri, null)
            val format = (0 until extractor.trackCount).map(extractor::getTrackFormat).first {
                it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            retriever.setDataSource(context, uri)
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            val extractorRotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            val retrieverRotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            check(extractorRotation == retrieverRotation) { "Source rotation probes disagree: $extractorRotation / $retrieverRotation" }
            val quarter = extractorRotation == 90 || extractorRotation == 270
            sourceMetadata = JSONObject().put("codedWidth", width).put("codedHeight", height)
                .put("rotationDegrees", extractorRotation)
                .put("orientedWidth", if (quarter) height else width)
                .put("orientedHeight", if (quarter) width else height)
                .put("sourceTimeUs", captureSourceTimeUs)
            val orientedWidth = if (quarter) height else width
            val orientedHeight = if (quarter) width else height
            val scale = kotlin.math.min(320.0 / orientedWidth, 320.0 / orientedHeight)
            val oracle = requireNotNull(retriever.getScaledFrameAtTime(captureSourceTimeUs,
                MediaMetadataRetriever.OPTION_CLOSEST, (orientedWidth * scale).toInt().coerceAtLeast(1),
                (orientedHeight * scale).toInt().coerceAtLeast(1))) { "Independent original-source decoder returned no frame." }
            try {
                var lit = 0
                for (row in 0 until 6) for (column in 0 until 6) {
                    val pixel = oracle.getPixel((column + 1) * oracle.width / 7, (row + 1) * oracle.height / 7)
                    if (android.graphics.Color.red(pixel) > 30 || android.graphics.Color.green(pixel) > 30 ||
                        android.graphics.Color.blue(pixel) > 30) lit++
                }
                sourceMetadata.put("oracleWidth", oracle.width).put("oracleHeight", oracle.height)
                    .put("oracleNonBlackSamples", lit).put("oracleSampleCount", 36)
                File(directory, "source-oracle.png").outputStream().use { check(oracle.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                File(directory, "source-metadata.json").writeText(sourceMetadata.toString(2))
                check(lit >= 9) {
                    "The original source frame itself is black/near-black at $captureSourceTimeUs us ($lit/36). " +
                        "Choose a distinguishable source time; native black assertions are unchanged. Evidence: ${directory.absolutePath}"
                }
            } finally {
                oracle.recycle()
            }
        } finally {
            extractor.release()
            retriever.release()
        }
    }

    private fun findScroll(view: View): ScrollView? {
        if (view is ScrollView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findScroll(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun visibleScreenRect(view: View, result: Rect): Boolean {
        if (!view.getGlobalVisibleRect(result)) return false
        val screen = IntArray(2).also(view::getLocationOnScreen)
        val window = IntArray(2).also(view::getLocationInWindow)
        // Popup windows have their own root origin, unlike the activity's edge-to-edge root.
        result.offset(screen[0] - window[0], screen[1] - window[1])
        return true
    }

    private fun presentedImageReady(image: ImageView): Boolean {
        val tagId = context.resources.getIdentifier("editor_preview_presentation", "id", context.packageName)
        if (tagId == 0) return false
        val receipt = image.getTag(tagId) as? EditorPresentedFrame ?: return false
        val bitmap = (image.drawable as? BitmapDrawable)?.bitmap ?: return false
        val saved = requireNotNull(project)
        return !bitmap.isRecycled && bitmap.width == receipt.bitmapWidth && bitmap.height == receipt.bitmapHeight &&
            receipt.token.projectId == saved.id && receipt.token.revision == expectedRevision &&
            receipt.sourceTimeUs in 0 until saved.sourceDurationUs
    }

    private fun viewId(name: String): Int = context.resources.getIdentifier(name, "id", context.packageName).also {
        check(it != 0) { "Installed app is missing editor ID: $name" }
    }

    private fun hideMediaControllers(view: View) {
        if (view is MediaController) view.hide()
        else if (view is ViewGroup) for (index in 0 until view.childCount) hideMediaControllers(view.getChildAt(index))
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                var diagnostics = ""
                scenario?.onActivity { diagnostics = uiDiagnostics(it) }
                error("$message UI: $diagnostics")
            }
            SystemClock.sleep(50)
        }
    }

    private fun requireEditorScreen(activity: MainActivity) {
        val projectListId = context.resources.getIdentifier("create_project", "id", context.packageName)
        check(projectListId == 0 || activity.findViewById<View>(projectListId)?.isShown != true) {
            "The fixture editor failed to open; the Projects screen is visible. ${uiDiagnostics(activity)}"
        }
    }

    private fun uiDiagnostics(activity: MainActivity): String {
        // Older baseline APKs predate this method; inspect their actual Views, not newer R integers.
        val native = runCatching {
            activity.javaClass.methods.firstOrNull { it.name.startsWith("editorUiDiagnostics") && it.parameterCount == 0 }
                ?.invoke(activity)?.toString()
        }.getOrNull()
        val states = listOf("source_status", "editor_visual_status", "editor_title_status", "editor_preview_message", "draft_status").mapNotNull { name ->
            val id = context.resources.getIdentifier(name, "id", context.packageName)
            if (id == 0) null else activity.findViewById<android.widget.TextView>(id)?.text?.toString()
                ?.takeIf { it.isNotBlank() }?.let { "$name=$it" }
        }
        return (listOfNotNull(native) + states).joinToString(" | ").ifBlank { "No editor status Views are attached." }
    }

    private fun hash(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use {
            val bytes = ByteArray(8192)
            while (true) {
                val count = it.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
