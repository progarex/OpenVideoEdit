package org.libreframe.app

import android.content.Context
import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.appcompat.app.AppCompatCallback
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.view.ActionMode
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil

internal object SelectedSegmentAcceptanceOracle {
    class CaptureEnvironment(context: Context) {
        private val instrumentation = InstrumentationRegistry.getInstrumentation()
        private val application = context.applicationContext as Application
        private val arguments = InstrumentationRegistry.getArguments()
        val night = arguments.getString("captureNight") ?: "light"
        val orientation = arguments.getString("captureOrientation") ?: "portrait"
        val fontScale = (arguments.getString("captureFontScale") ?: "1.0").toFloat()
        val label: String get() = "$night-${(fontScale * 100).toInt()}-$orientation"
        private var restoring = false
        private var originalOrientation: Int? = null
        private var originalDefaultNightMode = AppCompatDelegate.MODE_NIGHT_UNSPECIFIED
        private var restoredDefaultNightMode: Int? = null
        private val requestedDefaultNightMode get() = if (night == "dark") AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        private val delegates = mutableMapOf<Activity, AppCompatDelegate>()
        private val configurationEvents = ArrayDeque<String>()
        private fun record(event: String, activity: Activity) {
            if (activity !is MainActivity) return
            val config = activity.resources.configuration
            if (configurationEvents.size == 16) configurationEvents.removeFirst()
            configurationEvents.addLast("$event activity=${System.identityHashCode(activity)} " +
                "night=${config.uiMode and Configuration.UI_MODE_NIGHT_MASK} orientation=${config.orientation} font=${config.fontScale}")
        }
        private val callback = object : AppCompatCallback {
            override fun onSupportActionModeStarted(mode: ActionMode) = Unit
            override fun onSupportActionModeFinished(mode: ActionMode) = Unit
            override fun onWindowStartingSupportActionMode(callback: ActionMode.Callback): ActionMode? = null
        }
        private val lifecycle = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity !is MainActivity || restoring) return
                val delegate = AppCompatDelegate.create(activity, callback)
                delegates[activity] = delegate
                delegate.setTheme(R.style.Theme_Corto_Starting)
                delegate.onCreate(savedInstanceState)
                record("preCreated.afterNightRequest", activity)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity !is MainActivity || restoring) return
                delegates[activity]?.setTheme(R.style.Theme_Corto)
                if (originalOrientation == null) originalOrientation = activity.requestedOrientation
                val requested = if (orientation == "landscape") ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                if (activity.requestedOrientation != requested) activity.requestedOrientation = requested
                record("created.afterOrientationRequest", activity)
            }
            override fun onActivityStarted(activity: Activity) {
                delegates[activity]?.onStart()
                record("started", activity)
            }
            override fun onActivityPreResumed(activity: Activity) {
                if (activity !is MainActivity || restoring) return
                record("preResumed.beforeAppCompatSync", activity)
                // ComponentActivity does not forward configuration changes to our test-owned
                // delegate. A result-only pause/resume can refresh its real Resources without
                // onStart; forwarding the actual configuration refreshes AppCompat's cache and
                // reapplies its requested default/theme before MainActivity resumes its Views.
                val actual = activity.resources.configuration
                val wanted = if (night == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                if ((actual.uiMode and Configuration.UI_MODE_NIGHT_MASK) != wanted) {
                    delegates[activity]?.onConfigurationChanged(actual)
                }
                record("preResumed.afterAppCompatSync", activity)
            }
            override fun onActivityResumed(activity: Activity) { record("resumed", activity) }
            override fun onActivityPaused(activity: Activity) { record("paused", activity) }
            override fun onActivityStopped(activity: Activity) {
                delegates[activity]?.onStop()
                record("stopped", activity)
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
                delegates[activity]?.onSaveInstanceState(outState)
            }
            override fun onActivityDestroyed(activity: Activity) {
                record("destroyed", activity)
                delegates.remove(activity)?.onDestroy()
            }
        }

        init {
            require(night in setOf("light", "dark"))
            require(orientation in setOf("portrait", "landscape"))
            require(fontScale in setOf(1f, 2f)) { "captureFontScale must be 1.0 or 2.0; set the actual system font scale before launching." }
            instrumentation.runOnMainSync {
                originalDefaultNightMode = AppCompatDelegate.getDefaultNightMode()
                AppCompatDelegate.setDefaultNightMode(requestedDefaultNightMode)
                application.registerActivityLifecycleCallbacks(lifecycle)
            }
        }

        fun matches(activity: MainActivity): Boolean {
            val config = activity.resources.configuration
            val wantedNight = if (night == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            val wantedOrientation = if (orientation == "landscape") Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            val decor = activity.window.decorView
            val windowMatches = if (orientation == "landscape") decor.width > decor.height && decor.height > 0
                else decor.height > decor.width && decor.width > 0
            return (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == wantedNight &&
                config.orientation == wantedOrientation && abs(config.fontScale - fontScale) < .001f && windowMatches
        }

        fun describe(activity: MainActivity): JSONObject {
            val config = activity.resources.configuration
            val appConfig = application.resources.configuration
            return JSONObject().put("nightRequested", night).put("orientationRequested", orientation)
                .put("fontScaleRequested", fontScale).put("actualUiMode", config.uiMode)
                .put("actualNightMask", config.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                .put("actualOrientation", config.orientation).put("actualFontScale", config.fontScale)
                .put("windowWidth", activity.window.decorView.width).put("windowHeight", activity.window.decorView.height)
                .put("activityIdentity", System.identityHashCode(activity)).put("lifecycleState", activity.lifecycle.currentState.name)
                .put("requestedOrientation", activity.requestedOrientation)
                .put("delegateNightMode", delegates[activity]?.localNightMode ?: JSONObject.NULL)
                .put("defaultNightMode", AppCompatDelegate.getDefaultNightMode())
                .put("originalDefaultNightMode", originalDefaultNightMode)
                .put("applicationNightMask", appConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                .put("applicationOrientation", appConfig.orientation).put("applicationFontScale", appConfig.fontScale)
                .put("configurationEvents", JSONArray(configurationEvents.toList())).put("matchesRequest", matches(activity))
        }

        fun close(owner: ActivityScenario<MainActivity>?) {
            restoring = true
            try { originalOrientation?.let { original -> owner?.onActivity { it.requestedOrientation = original } } }
            finally {
                try { owner?.close() } finally {
                    instrumentation.runOnMainSync {
                        application.unregisterActivityLifecycleCallbacks(lifecycle)
                        delegates.values.toList().forEach { it.onDestroy() }
                        delegates.clear()
                        // The public setter does not accept MODE_NIGHT_UNSPECIFIED. Its
                        // effective behaviour is FOLLOW_SYSTEM, which is publicly restorable.
                        val restore = if (originalDefaultNightMode == AppCompatDelegate.MODE_NIGHT_UNSPECIFIED)
                            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM else originalDefaultNightMode
                        AppCompatDelegate.setDefaultNightMode(restore)
                        restoredDefaultNightMode = AppCompatDelegate.getDefaultNightMode()
                        check(restoredDefaultNightMode == restore) { "Capture default night mode was not restored." }
                    }
                }
            }
        }

        fun restoration(): JSONObject = JSONObject().put("originalDefaultNightMode", originalDefaultNightMode)
            .put("restoredDefaultNightMode", restoredDefaultNightMode ?: JSONObject.NULL)
            .put("unspecifiedRestoredAsFollowSystem", originalDefaultNightMode == AppCompatDelegate.MODE_NIGHT_UNSPECIFIED)
            .put("orientationRestored", originalOrientation ?: JSONObject.NULL)
    }

    fun captureResponsivePanel(activity: MainActivity, environment: CaptureEnvironment, ledger: JSONObject) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val controls = mutableListOf<View>()
        val fullBounds = mutableListOf<Rect>()
        val controlRows = JSONArray()
        val scrollRows = JSONArray().also { ledger.put("scrollVisibilityChecks", it) }
        val configurationChecks = JSONArray().also { ledger.put("captureConfigurationChecks", it) }
        var stage: View? = null
        instrumentation.runOnMainSync {
            val actual = environment.describe(activity)
            ledger.put("captureConfigurationAtPanel", actual)
            assertTrue("Actual configuration/window does not match the capture request: $actual", environment.matches(activity))
            val config = activity.resources.configuration
            val widget = activity.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)
            val receipt = widget.image.getTag(R.id.segment_presentation) as? SelectedSegmentPresentation
            assertNotNull("A native frame receipt is required.", receipt)
            assertEquals(0, receipt!!.frameIndex)
            assertEquals(0L, receipt.projectTimeUs)
            val density = activity.resources.displayMetrics.density
            ledger.put("actualCaptureConfiguration", JSONObject().put("nightRequested", environment.night)
                .put("orientationRequested", environment.orientation).put("fontScaleRequested", environment.fontScale)
                .put("nightMask", config.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                .put("orientation", config.orientation).put("fontScale", config.fontScale).put("density", density)
                .put("windowWidth", activity.window.decorView.width).put("windowHeight", activity.window.decorView.height)
                .put("requestedConfigurationVerified", true))
            val numericToggle = widget.findViewById<com.google.android.material.button.MaterialButton>(R.id.segment_numeric)
            if (!widget.numericExpanded) numericToggle.performClick()
            val rows = widget.findViewById<ViewGroup>(R.id.segment_clip_list)
            for (index in 0 until rows.childCount) controls += rows.getChildAt(index)
            listOf(R.id.segment_previous, R.id.segment_next, R.id.segment_split_shown, R.id.segment_speed, R.id.segment_numeric,
                R.id.segment_time_input, R.id.segment_review_numeric, R.id.segment_undo, R.id.segment_redo,
                R.id.segment_export, R.id.segment_retry_media, R.id.segment_return_editor, R.id.segment_back)
                .mapTo(controls) { widget.findViewById<View>(it) }
            stage = widget.preview.previewStage
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            val widget = activity.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)
            val currentStage = widget.preview.previewStage
            val content = widget.preview.contentBounds
            assertTrue(content.width() > 0 && content.height() > 0)
            assertEquals(currentStage.width / 2.0, content.exactCenterX().toDouble(), 1.0)
            assertEquals(currentStage.height / 2.0, content.exactCenterY().toDouble(), 1.0)
            assertEquals(1280.0 / 720, content.width().toDouble() / content.height(), .02)
            val imageLocation = IntArray(2).also(widget.image::getLocationOnScreen)
            val stageLocation = IntArray(2).also(currentStage::getLocationOnScreen)
            val expectedImage = Rect(content).apply { offset(stageLocation[0], stageLocation[1]) }
            val actualImage = Rect(imageLocation[0], imageLocation[1],
                imageLocation[0] + widget.image.width, imageLocation[1] + widget.image.height)
            assertTrue("The actual ImageView differs from the centered video bounds: $actualImage / $expectedImage",
                abs(actualImage.left - expectedImage.left) <= 1 && abs(actualImage.top - expectedImage.top) <= 1 &&
                    abs(actualImage.right - expectedImage.right) <= 1 && abs(actualImage.bottom - expectedImage.bottom) <= 1)
            ledger.put("videoCenterErrorPx", JSONArray(listOf(
                content.exactCenterX() - currentStage.width / 2f, content.exactCenterY() - currentStage.height / 2f)))
                .put("actualImageBounds", rect(actualImage)).put("controlBounds", controlRows)
                .put("controlVisibilityPolicy", "Each actual control is scrolled fully into view; simultaneous visibility is not assumed.")
            val minimum = ceil(48.0 * activity.resources.displayMetrics.density).toInt()
            controls.forEach { control ->
                assertTrue("Control is smaller than 48dp: ${name(control)} ${control.width}x${control.height}",
                    control.width >= minimum && control.height >= minimum)
                val bounds = bounds(control)
                assertFalse("A control overlaps the actual video: ${name(control)}", Rect.intersects(bounds, actualImage))
                fullBounds += bounds
                if (control is TextView) {
                    val layout = requireNotNull(control.layout)
                    assertTrue("Control text is vertically clipped: ${name(control)}",
                        layout.height <= control.height - control.compoundPaddingTop - control.compoundPaddingBottom + 1)
                    assertTrue("Control text is ellipsized: ${name(control)}",
                        (0 until layout.lineCount).none { layout.getEllipsisCount(it) > 0 })
                }
                controlRows.put(JSONObject().put("name", name(control)).put("boundsBeforeScrolling", rect(bounds))
                    .put("widthDp", control.width / activity.resources.displayMetrics.density)
                    .put("heightDp", control.height / activity.resources.displayMetrics.density).put("enabled", control.isEnabled))
            }
            for (a in controls.indices) for (b in a + 1 until controls.size) {
                assertFalse("Control overlap: ${name(controls[a])} / ${name(controls[b])}",
                    Rect.intersects(fullBounds[a], fullBounds[b]))
            }
        }
        fun scrollTo(control: View) {
            lateinit var scroll: ScrollView
            val row = JSONObject().put("name", name(control))
            instrumentation.runOnMainSync {
                var ancestor = control.parent
                while (ancestor != null && ancestor !is ScrollView) ancestor = ancestor.parent
                scroll = ancestor as? ScrollView ?: throw AssertionError("No actual scroll container for ${name(control)}.")
                row.put("scrollYBeforeRequest", scroll.scrollY)
                    .put("platformRequestScrolled", control.requestRectangleOnScreen(Rect(0, 0, control.width, control.height), true))
                scrollRows.put(row)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val viewport = bounds(scroll)
                if (scroll.clipToPadding) {
                    viewport.left += scroll.paddingLeft
                    viewport.top += scroll.paddingTop
                    viewport.right -= scroll.paddingRight
                    viewport.bottom -= scroll.paddingBottom
                }
                val scrollVisible = visibleScreenBounds(scroll)
                    ?: throw AssertionError("The actual scroll container is not visible.")
                assertTrue("The padded scroll viewport is not visible.", viewport.intersect(scrollVisible))
                val full = bounds(control)
                val visible = visibleScreenBounds(control)
                val insets = ViewCompat.getRootWindowInsets(scroll)
                row.put("fullBoundsAfterRequest", rect(full))
                    .put("visibleBoundsAfterRequest", visible?.let(::rect) ?: JSONObject.NULL)
                    .put("paddedViewportBounds", rect(viewport))
                    .put("scrollPadding", JSONArray(listOf(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, scroll.paddingBottom)))
                    .put("scrollYAfterRequest", scroll.scrollY).put("focused", control.hasFocus())
                    .put("imeVisible", insets?.isVisible(WindowInsetsCompat.Type.ime()) ?: false)
                    .put("imeInsetBottom", insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0)
                assertTrue("The full control cannot fit in the actual padded viewport: ${name(control)} $full / $viewport",
                    full.width() <= viewport.width() && full.height() <= viewport.height())
                // Platform child-rectangle requests can align to the ScrollView's outer bottom,
                // although system/IME padding still clips its children. Correct the actual scroll,
                // not the visibility assertion, without focusing the input or changing the IME.
                val correction = when {
                    full.bottom > viewport.bottom -> full.bottom - viewport.bottom
                    full.top < viewport.top -> full.top - viewport.top
                    else -> 0
                }
                row.put("paddedViewportCorrectionY", correction)
                if (correction != 0) scroll.scrollBy(0, correction)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val visible = visibleScreenBounds(control)
                    ?: throw AssertionError("Control is not actually visible after scrolling: ${name(control)}")
                val full = bounds(control)
                row.put("fullBoundsAfterCorrection", rect(full)).put("visibleBoundsAfterCorrection", rect(visible))
                    .put("scrollYAfterCorrection", scroll.scrollY)
                assertTrue("Control remains clipped after scrolling: ${name(control)} $full / $visible",
                    visible.left <= full.left + 1 && visible.top <= full.top + 1 &&
                        visible.right >= full.right - 1 && visible.bottom >= full.bottom - 1)
            }
        }
        fun checkedCapture(label: String) {
            instrumentation.runOnMainSync {
                val actual = environment.describe(activity).put("captureLabel", label)
                configurationChecks.put(actual)
                assertTrue("Actual configuration changed before native capture: $actual", environment.matches(activity))
            }
            capturePanel(label, activity, ledger)
        }
        scrollTo(requireNotNull(stage))
        SystemClock.sleep(200)
        checkedCapture("${environment.label}-preview")
        val captures = ledger.getJSONArray("selectedSegmentPanelCaptures")
        val previewCapture = captures.getJSONObject(captures.length() - 1)
        val corners = previewCapture.getJSONArray("contentBoundsScreen")
        val videoRect = Rect(corners.getInt(0), corners.getInt(1), corners.getInt(2), corners.getInt(3))
        val png = requireNotNull(BitmapFactory.decodeFile(previewCapture.getString("png")))
        try {
            assertTrue("The actual preview is outside the native PNG.",
                videoRect.left >= 0 && videoRect.top >= 0 && videoRect.right <= png.width && videoRect.bottom <= png.height)
            videoRect.inset(videoRect.width() / 10, videoRect.height() / 10)
            var lit = 0
            for (row in 0 until 6) for (column in 0 until 6) {
                val pixel = png.getPixel(videoRect.left + (column + 1) * videoRect.width() / 7,
                    videoRect.top + (row + 1) * videoRect.height() / 7)
                if (Color.red(pixel) > 30 || Color.green(pixel) > 30 || Color.blue(pixel) > 30) lit++
            }
            previewCapture.put("nonBlackNativeVideoSamples", lit).put("nativeVideoSampleCount", 36)
            assertTrue("The actual native source preview is black/empty ($lit/36).", lit >= 9)
        } finally { png.recycle() }
        controls.forEachIndexed { index, control ->
            scrollTo(control)
            instrumentation.runOnMainSync { controlRows.getJSONObject(index).put("fullyVisibleAfterScroll", true)
                .put("visibleBoundsAfterScroll", rect(bounds(control))) }
            if (control.id in setOf(R.id.segment_split_shown, R.id.segment_speed, R.id.segment_time_input, R.id.segment_back)) {
                SystemClock.sleep(200)
                checkedCapture("${environment.label}-${name(control)}")
            }
        }
        ledger.put("allControlsAtLeast48Dp", true).put("allControlsReachable", true)
            .put("videoAndControlBoundsDisjoint", true).put("controlBoundsNonoverlapping", true)
    }

    private fun bounds(view: View): Rect {
        val position = IntArray(2).also(view::getLocationOnScreen)
        return Rect(position[0], position[1], position[0] + view.width, position[1] + view.height)
    }
    private fun visibleScreenBounds(view: View): Rect? {
        val visible = Rect()
        if (!view.getGlobalVisibleRect(visible)) return null
        val screen = IntArray(2).also(view::getLocationOnScreen)
        val window = IntArray(2).also(view::getLocationInWindow)
        visible.offset(screen[0] - window[0], screen[1] - window[1])
        return visible
    }
    private fun rect(value: Rect) = JSONArray(listOf(value.left, value.top, value.right, value.bottom))
    private fun name(view: View): String = if (view.id == View.NO_ID) view.javaClass.simpleName
        else view.resources.getResourceEntryName(view.id)

    fun verifyCompleted(
        context: Context, before: EditProject, split: ProjectEditState, current: ProjectEditState,
        pending: PendingSegmentSplit, completed: ExportJobRecord, reference: M3OfflineWorkflowReference,
        ledger: JSONObject,
    ) {
        val original = before.sequence.clips.single()
        val left = split.project.sequence.clips[0]
        val right = split.project.sequence.clips[1]
        assertEquals(2, split.project.sequence.clips.size)
        assertEquals(original.id, left.id)
        assertEquals(pending.rightClipId, right.id)
        assertEquals(original.sourceStartUs, left.sourceStartUs)
        assertEquals(left.sourceEndUs, right.sourceStartUs)
        assertEquals(original.sourceEndUs, right.sourceEndUs)
        assertEquals(33_333L, right.projectStartUs)
        assertEquals(133_333L, right.sourceStartUs)
        assertEquals(before.outputDurationUs, split.project.outputDurationUs)
        assertEquals(before.sources, split.project.sources)
        assertEquals(before.sequence.canvas, split.project.sequence.canvas)
        assertEquals(before.sequence.staticTitle, split.project.sequence.staticTitle)
        assertEquals(before.sequence.musicTrack, split.project.sequence.musicTrack)
        split.project.sequence.clips.forEach {
            assertEquals(original.visual, it.visual)
            assertEquals(original.audio, it.audio)
        }
        assertEquals(split.project, current.project)
        assertEquals(current.project, completed.approval.project)
        // Rebind only graph identity/revision after proving a duration-preserving contiguous split.
        // The source-decoded pixel, glyph, PCM, marker and gain expectations are not regenerated.
        val expected = reference.copy(
            projectSha256 = hash(AudioProjectJson.encode(current.project).toByteArray(Charsets.UTF_8)),
            revision = current.revision,
        )
        ledger.put("qualificationScope", "Actual UI import/M3 authoring, selected split, navigation/undo/reopen, " +
            "whole-graph service output; inherited independent pixel/glyph/PCM/gain oracle, not real-time preview.")
            .put("postSplitGraph", AudioProjectJson.encodeObject(current.project))
            .put("postSplitRevision", current.revision)
        M3OfflineWorkflowOracle.verifyCompleted(context, completed, expected, ledger)
        val frames = ledger.getJSONArray("video")
        val seam = JSONObject().put("projectUs", 33_333).put("sourceUs", 133_333)
            .put("leftClipId", left.id).put("rightClipId", right.id)
            .put("frameBefore", frames.getJSONObject(0)).put("frameAfter", frames.getJSONObject(1))
        assertEquals(3, frames.getJSONObject(0).getInt("sourceFrame"))
        assertEquals(4, frames.getJSONObject(1).getInt("sourceFrame"))
        assertTrue(abs(frames.getJSONObject(1).getLong("ptsUs") - 33_333L) <= 1)
        val mapping = JSONArray()
        for (index in 0 until frames.length()) {
            val observed = frames.getJSONObject(index)
            val expectedProjectUs = index * 1_000_000L / 30
            val expectedSourceFrame = index + 3
            val expectedSourceUs = expectedSourceFrame * 1_000_000L / 30
            assertEquals(expectedSourceFrame, observed.getInt("sourceFrame"))
            assertTrue(abs(observed.getLong("ptsUs") - expectedProjectUs) <= 1)
            mapping.put(JSONObject().put("outputFrame", index).put("projectUs", observed.getLong("ptsUs"))
                .put("sourceFrame", observed.getInt("sourceFrame")).put("sourceUs", expectedSourceUs)
                .put("clipId", if (index == 0) left.id else right.id))
        }
        ledger.put("splitSeam", seam).put("independentSegmentFrameMapping", mapping)
            .put("splitOrderTimingVerified", true).put("inheritedM3PixelsAndAudioVerified", true)
    }

    fun capturePanel(label: String, activity: MainActivity, ledger: JSONObject) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val row = JSONObject().put("label", label)
        instrumentation.runOnMainSync {
            val widget = activity.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)
            val frame = widget.image.getTag(R.id.segment_presentation) as? SelectedSegmentPresentation
                ?: throw AssertionError("Cannot capture a panel without its actual presented-frame receipt.")
            val stageLocation = IntArray(2)
            widget.preview.previewStage.getLocationOnScreen(stageLocation)
            val content = Rect(widget.preview.contentBounds).apply { offset(stageLocation[0], stageLocation[1]) }
            row.put("contentBoundsScreen", JSONArray(listOf(content.left, content.top, content.right, content.bottom)))
                .put("stageBoundsScreen", JSONArray(listOf(stageLocation[0], stageLocation[1],
                    stageLocation[0] + widget.preview.previewStage.width, stageLocation[1] + widget.preview.previewStage.height)))
                .put("projectRevision", frame.projectRevision).put("frameIndex", frame.frameIndex)
                .put("projectUs", frame.projectTimeUs).put("sourceUs", frame.sourceTimeUs).put("clipId", frame.clipId)
                .put("uiDiagnostics", activity.editorUiDiagnostics())
            val summary = widget.findViewById<TextView>(R.id.segment_selected).text.toString()
            val position = widget.findViewById<TextView>(R.id.editor_preview_position).text.toString()
            val status = widget.findViewById<TextView>(R.id.segment_status).text.toString()
            assertFalse("Primary segment times must use rounded seconds, not raw microseconds.", summary.contains("µs"))
            assertEquals(activity.getString(R.string.segment_frame_position, frame.frameIndex + 1,
                EditorTimeDisplay.tenths(frame.projectTimeUs).toPlainString(),
                EditorTimeDisplay.tenths(frame.sourceTimeUs).toPlainString()), position)
            assertFalse("A settled actual-frame capture must not keep the transient saving label.",
                status.contains(activity.getString(R.string.segment_working)))
            row.put("primarySegmentSummary", summary).put("primaryFrameSummary", position).put("primaryStatus", status)
            assertTrue(content.width() > 0 && content.height() > 0)
        }
        instrumentation.waitForIdleSync()
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
            ?: throw AssertionError("Android could not capture the actual selected-segment panel.")
        val root = File(File(activity.filesDir, "music-qualification-ledgers"), "selected-segment-captures")
        check(root.isDirectory || root.mkdirs())
        val file = File(root, "api-${Build.VERSION.SDK_INT}-$label-${UUID.randomUUID()}.png")
        try {
            file.outputStream().use { check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            row.put("png", file.absolutePath).put("pngSha256", MusicAcceptanceLedger.hash(file))
                .put("screenWidth", screenshot.width).put("screenHeight", screenshot.height)
        } finally { screenshot.recycle() }
        val captures = ledger.optJSONArray("selectedSegmentPanelCaptures")
            ?: JSONArray().also { ledger.put("selectedSegmentPanelCaptures", it) }
        captures.put(row)
    }

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
}
