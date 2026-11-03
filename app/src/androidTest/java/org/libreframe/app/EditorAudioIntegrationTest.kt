package org.libreframe.app

import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import android.accessibilityservice.AccessibilityService
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class EditorAudioIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val store get() = ProjectStore(context)
    private var scenario: ActivityScenario<MainActivity>? = null
    private var project: EditProject? = null
    private var journal: ByteArray? = null
    private var captured = false
    private var oldGrants = emptySet<String>()
    private var originalUri: String? = null
    private var originalHash: String? = null

    @Before
    fun openGrantedVideo() {
        assertFalse(ExportJobs.get(context).isBusy)
        journal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        captured = true
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet()
        val source = SequenceRenderFixtures.source(context, sourceId = 1, labelledColor = true)
        originalUri = source.uri
        val media = ProjectMedia(store, MediaAccess(context))
        project = media.import(media.select(android.net.Uri.parse(source.uri), MediaFixtures.flags))
        originalHash = hash()
        EditorJournal(context).save(EditorSession(projectId = requireNotNull(project).id))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        await("Sound card did not attach.") { buttonEnabled(R.id.editor_audio_review) }
    }

    @After
    fun restoreOnlyOwnedState() {
        try {
            scenario?.close()
            originalHash?.let { assertEquals("Sound editing changed original media.", it, hash()) }
        } finally {
            try { project?.let { store.delete(it.id) } } finally {
                try {
                    if (captured) {
                        val file = File(context.filesDir, "editor-session.json")
                        journal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
                    }
                } finally {
                    context.contentResolver.persistedUriPermissions.filter {
                        it.uri.toString() !in oldGrants && it.uri.authority == "org.libreframe.app.test.media"
                    }.forEach { MediaAccess(context).releaseRead(it.uri) }
                }
            }
        }
    }

    @Test
    fun invalidSoundInputSurvivesActualRecreationWithoutChangingAcceptedGraph() {
        val before = saved()
        requireNotNull(scenario).onActivity {
            it.findViewById<MaterialButton>(R.id.editor_audio_exact).performClick()
            it.findViewById<TitleTextInput>(R.id.editor_audio_source_gain_input).setText("-")
        }
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            assertEquals("-", it.findViewById<TitleTextInput>(R.id.editor_audio_source_gain_input).text.toString())
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_audio_review).isEnabled)
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
        }
        assertEquals(before, saved())
    }

    @Test
    fun actualMusicPickerCancellationAfterRecreationKeepsOriginalRequestAndRawGain() {
        val before = saved()
        enterGain("-")
        lateinit var originalScreen: MainActivity
        requireNotNull(scenario).onActivity {
            originalScreen = it
            it.findViewById<MaterialButton>(R.id.editor_audio_add).performClick()
        }
        await("Music picker context was not durable.") {
            EditorJournal(context).load().picker == Picker.MUSIC
        }
        val request = requireNotNull(EditorJournal(context).load().musicPicker)
        assertEquals(before.project.id, request.projectId)
        assertEquals(before.revision, request.expectedRevision)
        var pickerPackage = ""
        await("The actual music document picker did not become visible.") {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            val name = root?.packageName?.toString()
            if (name != null && name.contains("documentsui")) {
                pickerPackage = name
                true
            } else false
        }
        instrumentation.runOnMainSync { originalScreen.recreate() }
        instrumentation.waitForIdleSync()
        assertEquals(request, EditorJournal(context).load().musicPicker)
        await("Recreation displaced the actual picker.") {
            instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == pickerPackage
        }
        val deadline = SystemClock.elapsedRealtime() + 15_000
        var lastBack = 0L
        while (EditorJournal(context).load().musicPicker != null && SystemClock.elapsedRealtime() < deadline) {
            if (instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == pickerPackage &&
                SystemClock.elapsedRealtime() - lastBack >= 750) {
                assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                lastBack = SystemClock.elapsedRealtime()
            }
            Thread.sleep(100)
        }
        await("Request-bound cancellation was not persisted.") {
            EditorJournal(context).load().musicPicker == null
        }
        assertNull(EditorJournal(context).load().pendingMusic)
        assertNull(EditorJournal(context).load().picker)
        assertEquals(before, saved())
        requireNotNull(scenario).onActivity {
            assertNotSame(originalScreen, it)
            assertEquals("-", it.findViewById<TitleTextInput>(R.id.editor_audio_source_gain_input).text.toString())
        }
    }

    @Test
    fun reviewDoesNotSaveAndApplyIsDurableBeforeAcknowledgementWithUndoRedo() {
        val before = saved()
        enterGain("-6.123")
        review()
        assertEquals(before, saved())
        apply()
        await("Sound was not durably applied.") { saved().revision == before.revision + 1 }
        assertEquals(-6123, saved().project.sequence.clips.single().audio.gainMilliDb)
        requireNotNull(scenario).onActivity {
            assertTrue(it.findViewById<TextView>(R.id.editor_audio_status).text.startsWith(it.getString(R.string.editor_audio_saved)))
        }
        await("Undo did not become available.") { buttonEnabled(R.id.editor_undo) }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_undo).performClick() }
        await("Undo did not restore original sound.") {
            saved().revision == before.revision + 2 && saved().project.sequence.clips.single().audio == ClipAudio()
        }
        await("Redo did not become available.") { buttonEnabled(R.id.editor_redo) }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_redo).performClick() }
        await("Redo did not restore exact gain.") {
            saved().revision == before.revision + 3 && saved().project.sequence.clips.single().audio.gainMilliDb == -6123
        }
    }

    @Test
    fun deniedSaveKeepsExactOperationAndRetryAcrossRecreationAddsOneHistoryEntry() {
        val before = saved()
        enterGain("-3.321")
        review()
        var operation: String? = null
        val file = File(File(context.filesDir, "projects"), "${before.project.id}.json")
        withDeniedWrite(file) {
            apply()
            await("Denied sound save was not shown as failed.") {
                var failed = false
                requireNotNull(scenario).onActivity {
                    failed = it.findViewById<TextView>(R.id.editor_audio_status).text.startsWith("Not saved:")
                    if (failed) operation = captureBundle(it).getString("audioOperation")
                }
                failed
            }
            assertNotNull(operation)
            assertEquals(before, saved())
        }
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            assertEquals(operation, captureBundle(it).getString("audioOperation"))
            assertEquals("-3.321", it.findViewById<TitleTextInput>(R.id.editor_audio_source_gain_input).text.toString())
        }
        review()
        apply()
        await("Retry did not save exactly once.") { saved().revision == before.revision + 1 }
        assertEquals(operation, saved().lastOperation?.operationId)
        assertEquals(before.history.size + 1, saved().history.size)
    }

    @Test
    fun staleReviewedSoundCannotOverwriteANewerRevisionOrLoseRawGain() {
        val before = saved()
        enterGain("-2.123")
        review()
        val newer = store.commit(before.project.id, before.revision, UUID.randomUUID().toString(),
            EditAction.ReplaceProject(before.project.withTrim(100_000, 1_600_000), EditKind.TRIM))
        apply()
        await("Stale sound was not refused.") {
            var stale = false
            requireNotNull(scenario).onActivity {
                stale = it.findViewById<TextView>(R.id.editor_audio_status).text.contains("revision", true)
            }
            stale
        }
        assertEquals(newer, saved())
        requireNotNull(scenario).onActivity {
            assertEquals("-2.123", it.findViewById<TitleTextInput>(R.id.editor_audio_source_gain_input).text.toString())
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
        }
    }

    @Test
    fun removeIsReviewedMetadataOnlyEvenWhenBothMediaSourcesAreUnavailable() {
        val before = saved()
        val missing = before.project.withSource("content://org.libreframe.app.test.media/missing-video.mp4",
            "Unavailable video", before.project.sourceDurationUs)
        val source = ProjectSource(UUID.randomUUID().toString(),
            "content://org.libreframe.app.test.media/missing-music.m4a", "Unavailable music.m4a", 1_000_000)
        val music = MusicTrack(UUID.randomUUID().toString(), source.id, 100_001, 900_001, 0)
        val relinked = store.commit(before.project.id, before.revision, UUID.randomUUID().toString(),
            EditAction.ReplaceProject(missing, EditKind.RELINK))
        val staged = store.commit(before.project.id, relinked.revision, UUID.randomUUID().toString(),
            EditAction.SetAudio(AudioChange(music = MusicEdit.Put(source, music))))
        scenario?.close()
        EditorJournal(context).save(EditorSession(projectId = staged.project.id))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        await("Metadata removal is unavailable.") { buttonEnabled(R.id.editor_audio_remove) }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_remove).performClick() }
        assertEquals(staged, saved())
        review()
        apply()
        await("Unavailable music metadata was not removed.") {
            saved().revision == staged.revision + 1 && saved().project.sequence.musicTrack == null
        }
        assertEquals(staged.project.sourceUri, saved().project.sourceUri)
    }

    @Test
    fun nativeMusicSelectionRemainsPendingUntilApplyAndExactTimingsSurviveReopen() {
        val before = saved()
        stageMusic()
        assertEquals(before, saved())
        assertNotNull(EditorJournal(context).load().pendingMusic)
        review()
        assertEquals(before, saved())
        apply()
        await("Music was not saved.") { saved().revision == before.revision + 1 }
        val accepted = saved()
        assertNull(EditorJournal(context).load().pendingMusic)
        assertEquals(100_001L, accepted.project.sequence.musicTrack?.sourceStartUs)
        assertEquals(1_200_001L, accepted.project.sequence.musicTrack?.sourceEndUs)
        assertEquals(100_001L, accepted.project.sequence.musicTrack?.projectStartUs)
        assertEquals(50_001L, accepted.project.sequence.musicTrack?.fadeInUs)
        assertEquals(100_001L, accepted.project.sequence.musicTrack?.fadeOutUs)
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            val raw = requireNotNull(it.findViewById<AudioEditorView>(R.id.editor_audio).captureRawDraft())
            assertEquals(accepted.project.sequence, accepted.project.withAudio(raw.change()).sequence)
        }
        assertEquals(accepted, saved())
    }

    @Test
    fun clippingSettingsCanBeSavedButListenAndExportStayBlockedAfterReopen() {
        stageMusic()
        requireNotNull(scenario).onActivity {
            it.findViewById<TitleTextInput>(R.id.editor_audio_music_gain_input).setText("12")
        }
        review()
        requireNotNull(scenario).onActivity {
            assertTrue(it.findViewById<TextView>(R.id.editor_audio_summary).text.startsWith("Clipping detected."))
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_audio_listen).isEnabled)
        }
        apply()
        await("Clipping-warning settings were not saved.") { saved().project.sequence.musicTrack?.gainMilliDb == 12000 }
        requireNotNull(scenario).recreate()
        await("Saved clipping feedback did not return.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = it.findViewById<TextView>(R.id.editor_audio_summary).text.startsWith("Clipping detected.")
            }
            ready
        }
        requireNotNull(scenario).onActivity {
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_audio_listen).isEnabled)
            assertFalse(findButton(it.window.decorView, it.getString(R.string.editor_audio_export))!!.isEnabled)
            assertEquals("12", it.findViewById<TitleTextInput>(R.id.editor_audio_music_gain_input).text.toString())
        }
    }

    @Test
    fun unchangedAcceptedMixCanListenOverStillAndRawEditAndRecreationStopWithoutResume() {
        stageMusic()
        review()
        apply()
        await("Music was not saved.") { saved().project.sequence.musicTrack != null }
        val accepted = saved()
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_review).performClick() }
        await("Unchanged accepted mix did not allow Listen.") { buttonEnabled(R.id.editor_audio_listen) }
        assertFalse(buttonEnabled(R.id.editor_audio_apply))
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_listen).performClick() }
        await("Native reviewed mix did not begin playing.") { auditionPhase() == AudioAuditionPhase.PLAYING }
        requireNotNull(scenario).onActivity {
            assertTrue("Audition must not use raw moving VideoView sound.", it.findViewById<View>(R.id.source_preview) is android.widget.ImageView)
            it.findViewById<TitleTextInput>(R.id.editor_audio_music_gain_input).setText("-8.123")
        }
        await("Raw editing did not stop the old prepared mix.") {
            auditionPhase() == AudioAuditionPhase.CLOSED || auditionPhase() == AudioAuditionPhase.ENDED
        }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_review).performClick() }
        await("New candidate did not allow explicit Listen.") { buttonEnabled(R.id.editor_audio_listen) }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_listen).performClick() }
        await("New reviewed mix did not start.") { auditionPhase() == AudioAuditionPhase.PLAYING }
        requireNotNull(scenario).recreate()
        await("Recreation did not stop audition.") { auditionPhase() == AudioAuditionPhase.CLOSED }
        instrumentation.waitForIdleSync()
        assertEquals(AudioAuditionPhase.CLOSED, auditionPhase())
        assertEquals(accepted, saved())
        requireNotNull(scenario).onActivity {
            assertEquals("-8.123", it.findViewById<TitleTextInput>(R.id.editor_audio_music_gain_input).text.toString())
        }
    }

    @Test
    fun combinedMaximumRawRecoveryParcelRetainsPendingMusicAndExactAudioAction() {
        val before = saved()
        val supplied = MusicAudioFixtures.source(context)
        lateinit var owner: EditorViewModel
        requireNotNull(scenario).onActivity { owner = ViewModelProvider(it)[EditorViewModel::class.java] }
        val request = owner.beginMusicSelection(before.project.id, MusicPickerPurpose.ADD)
        val selected = requireNotNull(owner.completeMusicSelection(request.requestId,
            android.net.Uri.parse(supplied.uri), MediaFixtures.flags))
        val metadata = requireNotNull(selected.source)
        val musicSource = ProjectSource(selected.sourceId, metadata.uri, metadata.displayName, metadata.durationUs)
        val token = EditorWidgetToken(before.project.id, before.revision, before.project.sequence.clips.single().id)
        val operationId = UUID.randomUUID().toString()
        val action = AudioChange(mapOf(requireNotNull(token.selectedClipId) to ClipAudio(false, -6123)),
            MusicEdit.Put(musicSource, MusicTrack(selected.trackId, musicSource.id,
                100_001, 1_200_001, 100_001, -9123, 50_001, 100_001)))
        val maxNumber = "9".repeat(EditorAudioDraft.NUMBER_UNITS)
        val maxTitle = "🙂".repeat(TitleRawLimit.UTF16_UNITS / 2)
        val title = EditorTitleDraft.from(token, null, before.project.sequence.durationUs).copy(
            text = TitleTextState(maxTitle, 100, 104, 0, 10),
            numbers = TitleNumber.values().associateWith { maxNumber },
            numberSelections = TitleNumber.values().associateWith { TitleSelectionState(1, 3) },
            exactExpanded = true, focusedField = "text",
        )
        val audio = EditorAudioDraft.from(token, before.project).withMusic(musicSource, selected.trackId,
            before.project.sequence.durationUs).copy(
            numbers = AudioNumber.values().associateWith { maxNumber },
            selections = AudioNumber.values().associateWith { TitleSelectionState(1, 3) },
            exactExpanded = true, focusedField = AudioNumber.SOURCE_GAIN.name,
        )
        val visual = VisualChange(canvas = CanvasVisual(),
            clips = mapOf(requireNotNull(token.selectedClipId) to ClipVisual()))
        // A recovery payload may retain independent failed/stale inspectors, although live editing is exclusive.
        val recovery = Bundle().apply {
            putString("editorProjectId", before.project.id)
            putLong("editorRevision", before.revision)
            putString("editorFocusedSection", "title")
            putString("trimStartText", maxNumber)
            putString("trimEndText", maxNumber)
            putBoolean("trimExactExpanded", true)
            putLong("pendingTrimRevision", before.revision)
            putString("pendingTrimOperation", UUID.randomUUID().toString())
            putString("pendingTrimProject", AudioProjectJson.encode(before.project.withTrim(100_001, 1_600_001)))
            putString("pendingTrimEndpoint", TrimEndpoint.END.name)
            putBundle("visualRaw", Bundle().apply {
                VisualNumericField.values().forEach { putString(it.name, "-".repeat(64)) }
            })
            putString("visualDraft", VisualProjectJson.change(visual).toString())
            putBoolean("visualDraftExplicitCanvas", true)
            putLong("pendingVisualRevision", before.revision)
            putString("pendingVisualOperation", UUID.randomUUID().toString())
            putString("pendingVisualChange", VisualProjectJson.change(visual).toString())
            putBundle("titleRaw", title.toBundle())
            putBundle("audioRaw", audio.toBundle())
            putString("audioSelectionRequest", request.requestId)
            putLong("audioExpectedRevision", before.revision)
            putString("audioOperation", operationId)
            putString("audioChange", AudioProjectJson.change(action).toString())
        }
        var firstBytes = 0
        var secondBytes = 0
        var firstCapture: Bundle? = null
        fun verifyAndMeasure(activity: MainActivity): Pair<Bundle, Int> {
            val payload = captureBundle(activity)
            val parcel = Parcel.obtain()
            val restored: Bundle
            val bytes: Int
            try {
                parcel.writeBundle(payload)
                bytes = parcel.dataSize()
                // This is an independently measured combined recovery budget, not the title-only result.
                assertTrue(bytes > maxTitle.length * 2)
                assertTrue("Combined native recovery payload is $bytes bytes.", bytes < 64 * 1024)
                parcel.setDataPosition(0)
                restored = requireNotNull(parcel.readBundle(activity.classLoader))
            } finally { parcel.recycle() }
            assertEquals(operationId, restored.getString("audioOperation"))
            assertEquals(before.revision, restored.getLong("audioExpectedRevision"))
            assertEquals(action, AudioProjectJson.decodeChange(JSONObject(requireNotNull(restored.getString("audioChange")))))
            assertEquals(request.requestId, restored.getString("audioSelectionRequest"))
            val restoredTitle = requireNotNull(restored.getBundle("titleRaw"))
            assertEquals(TitleRawLimit.UTF16_UNITS, requireNotNull(restoredTitle.getString("text")).length)
            assertEquals(maxTitle, restoredTitle.getString("text"))
            assertEquals(100, restoredTitle.getInt("selectionStart"))
            assertEquals(104, restoredTitle.getInt("selectionEnd"))
            assertEquals(0, restoredTitle.getInt("composingStart"))
            assertEquals(10, restoredTitle.getInt("composingEnd"))
            TitleNumber.values().forEach { assertEquals(maxNumber, restoredTitle.getString(it.name)) }
            val restoredAudio = requireNotNull(restored.getBundle("audioRaw"))
            AudioNumber.values().forEach { assertEquals(maxNumber, restoredAudio.getString(it.name)) }
            assertEquals(selected.sourceId, restoredAudio.getString("sourceId"))
            assertEquals(selected.trackId, restoredAudio.getString("track"))
            assertEquals(selected.uri, restoredAudio.getString("uri"))
            assertEquals(maxNumber, restored.getString("trimStartText"))
            assertEquals(maxNumber, restored.getString("trimEndText"))
            VisualNumericField.values().forEach {
                assertEquals("-".repeat(64), requireNotNull(restored.getBundle("visualRaw")).getString(it.name))
            }
            assertEquals(recovery.getString("pendingTrimOperation"), restored.getString("pendingTrimOperation"))
            assertEquals(recovery.getString("pendingVisualOperation"), restored.getString("pendingVisualOperation"))
            assertEquals(recovery.getLong("pendingTrimRevision"), restored.getLong("pendingTrimRevision"))
            assertEquals(recovery.getLong("pendingVisualRevision"), restored.getLong("pendingVisualRevision"))
            assertEquals(
                AudioProjectJson.decode(requireNotNull(recovery.getString("pendingTrimProject"))),
                AudioProjectJson.decode(requireNotNull(restored.getString("pendingTrimProject"))),
            )
            assertEquals(visual, VisualProjectJson.decodeChange(JSONObject(requireNotNull(restored.getString("pendingVisualChange")))))
            return restored to bytes
        }
        requireNotNull(scenario).onActivity {
            MainActivity::class.java.getDeclaredMethod("restoreScreen", Bundle::class.java).apply { isAccessible = true }
                .invoke(it, recovery)
            val measured = verifyAndMeasure(it)
            firstCapture = measured.first
            firstBytes = measured.second
        }
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            val measured = verifyAndMeasure(it)
            secondBytes = measured.second
            assertEquals(requireNotNull(firstCapture).getString("audioChange"), measured.first.getString("audioChange"))
        }
        assertEquals(before, saved())
        assertEquals(selected, EditorJournal(context).load().pendingMusic)
        val report = File(context.filesDir, "editor-audio-recovery-captures/${UUID.randomUUID()}/combined-parcel.json")
        check(requireNotNull(report.parentFile).mkdirs())
        report.writeText(JSONObject()
            .put("combinedEditorRecoveryParcelBytes", firstBytes)
            .put("afterRecreationEditorRecoveryParcelBytes", secondBytes)
            .put("combinedRecoveryBudgetBytes", 64 * 1024)
            .put("titleRawUtf16Units", maxTitle.length)
            .put("audioRawNumberUnits", maxNumber.length)
            .put("visualRawFields", VisualNumericField.values().size)
            .put("trimRawNumberUnits", maxNumber.length)
            .put("audioOperationId", operationId).put("audioExpectedRevision", before.revision)
            .put("musicRequestId", request.requestId)
            .put("acceptedGraphUnchanged", true)
            .put("scope", "Native Parcel of the complete explicit editor recovery payload, not the framework/Binder transaction.")
            .toString(2))
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "\nEDITOR_AUDIO_RECOVERY_PARCEL ${report.absolutePath} before=$firstBytes after=$secondBytes\n")
        })
    }

    private fun stageMusic() {
        val source = MusicAudioFixtures.source(context)
        lateinit var owner: EditorViewModel
        requireNotNull(scenario).onActivity { owner = ViewModelProvider(it)[EditorViewModel::class.java] }
        val request = owner.beginMusicSelection(requireNotNull(project).id, MusicPickerPurpose.ADD)
        owner.completeMusicSelection(request.requestId, android.net.Uri.parse(source.uri), MediaFixtures.flags)
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            val numbers = mapOf(
                R.id.editor_audio_start_input to "100001", R.id.editor_audio_end_input to "1200001",
                R.id.editor_audio_placement_input to "100001", R.id.editor_audio_music_gain_input to "-9.123",
                R.id.editor_audio_fade_in_input to "50001", R.id.editor_audio_fade_out_input to "100001",
            )
            numbers.forEach { (id, value) -> it.findViewById<TitleTextInput>(id).setText(value) }
        }
    }

    private fun auditionPhase(): AudioAuditionPhase {
        var phase = AudioAuditionPhase.CLOSED
        requireNotNull(scenario).onActivity { phase = ViewModelProvider(it)[EditorViewModel::class.java].audioAuditionState.value.phase }
        return phase
    }

    private fun findButton(view: View, label: String): android.widget.Button? {
        if (view is android.widget.Button && view.text.toString() == label) return view
        if (view is android.view.ViewGroup) for (index in 0 until view.childCount)
            findButton(view.getChildAt(index), label)?.let { return it }
        return null
    }

    private fun enterGain(value: String) {
        requireNotNull(scenario).onActivity {
            it.findViewById<TitleTextInput>(R.id.editor_audio_source_gain_input).setText(value)
        }
    }
    private fun review() {
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_review).performClick() }
        await("The sound review did not enable Apply.") { buttonEnabled(R.id.editor_audio_apply) }
    }
    private fun apply() {
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_audio_apply).performClick() }
    }
    private fun buttonEnabled(id: Int): Boolean {
        var enabled = false
        requireNotNull(scenario).onActivity { enabled = it.findViewById<View>(id)?.isEnabled == true }
        return enabled
    }
    private fun saved() = requireNotNull(store.readEditState(requireNotNull(project).id))
    private fun captureBundle(activity: MainActivity): Bundle =
        MainActivity::class.java.getDeclaredMethod("captureEditorBundle").apply { isAccessible = true }.invoke(activity) as Bundle
    private fun hash(): String = context.contentResolver.openInputStream(android.net.Uri.parse(requireNotNull(originalUri)))!!.use {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(64 * 1024)
        while (true) {
            val read = it.read(bytes)
            if (read < 0) break
            digest.update(bytes, 0, read)
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { message }
            Thread.sleep(100)
        }
    }
}
