# Corto Studio

Corto Studio is a single-screen, CapCut-style multi-track editor written in Kotlin with Jetpack Compose (Material 3) and
AndroidX Media3, in the dark Corto theme. It is **additive**: the original Views editor in `:app` is unchanged, and Studio
opens from the project list through **Open Corto Studio**.

Status: an engineering preview, verified on one API 36 emulator (see [Verification](#verification-actual-versus-deferred)).
It is not a release candidate, and the limits below are real, not hidden.

## Setup

Toolchain (same as the [root README](../README.md#build)): JDK 17, Android SDK Platform 36, Build Tools 36.0.0 and the
included Gradle wrapper (AGP 9.0.1). On Linux/macOS use `./gradlew`.

```powershell
# Build everything and install on a connected device or emulator
.\gradlew.bat :app:installDebug

# JVM tests (no device)
.\gradlew.bat :studio-domain:test :studio-data:testDebugUnitTest :studio-media:testDebugUnitTest :studio:testDebugUnitTest

# Instrumented tests (one connected device or emulator; the data and media tests generate their own synthetic videos).
# :studio-data and :studio run every instrumented class they contain (counted below). For :studio-media the class
# filter selects the two asserting classes; without it the module also runs LayeredCompositionSpikeTest (slow, see
# Verification).
.\gradlew.bat :studio-data:connectedDebugAndroidTest
.\gradlew.bat :studio:connectedDebugAndroidTest
.\gradlew.bat :studio-media:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.studio.media.engine.StudioEngineSmokeTest,org.libreframe.app.studio.media.effects.EffectsInstrumentedTest"
```

Open Corto, then tap **Open Corto Studio**. Studio autosaves its draft (debounced 3 s) and restores it on the next
launch. There is no account, network permission or analytics. `RECORD_AUDIO` is declared only for *Record voice*; see
[Decisions](#decisions-and-assumptions).

## Modules and layers

```
:app ──▶ :studio ──▶ :studio-data  ──▶ :studio-domain
              └────▶ :studio-media ──▶ :studio-domain
```

| Module | Layer | What lives there |
|---|---|---|
| `:studio-domain` | domain | Pure Kotlin/JVM, no Android. Project/track/clip model, the command stack, trim and snap rules, and the ports (interfaces) the other layers implement. |
| `:studio-data` | data | Atomic JSON draft store, thumbnail and waveform caches, media probing, voice recorder, gallery publishing. |
| `:studio-media` | data (media engine) | Media3 preview engine (`CompositionPlayer`), Transformer export engine, GL colour/title effects, clip gain. |
| `:studio` | presentation + ui | `EditorViewModel` (state in, intents out), the Compose screen, `StudioActivity`, and a small manual DI container. |

Dependencies only point downward, so the domain can be unit-tested on the JVM and the UI can be tested against fakes.

## Data model

All times are microseconds. Everything the user edits lives in an immutable `Project`; the UI never owns editing state.

| Type | Fields (abridged) |
|---|---|
| `Project` | `id`, `name`, `aspectRatio` (16:9, 9:16, 1:1, 4:5, 4:3, 3:4, 21:9), `backgroundColorArgb`, `tracks`. `totalDurationUs` and `remainingUs` are derived. |
| `Track` | `id`, `type` (`VIDEO`, `OVERLAY_VIDEO`, `TEXT`, `AUDIO`), `zIndex`, `muted`, `hidden`, `locked`, `solo`, `volume`, `clips`. |
| `Clip` | `id`, `media` (URI and probe info), `startInTimelineUs`, `sourceInUs`, `sourceOutUs`, `speed`, `transform`, `volume`, `muted`, `fadeInUs`, `fadeOutUs`, `effects`, `blendMode`, optional `text`, `label`. |
| `Transform` | canvas-normalised `x`, `y`, `scale`, `rotationDegrees`, `opacity`, flips, `crop`. The same values drive the preview and any export size. |
| `ClipEffects` | nine `ColorAdjustments` (brightness, contrast, saturation, temperature, tint, highlights, shadows, sharpness, vignette) plus a preset `filter` with an intensity. |
| `TextContent` | text, font, size, colour, bold/italic, alignment, stroke, shadow, background, in/out animation (none, fade, slide, pop). |

Limits (`StudioLimits`): project duration **60:00**, minimum clip 100 ms, speed 0.25x to 4x, volume up to 2x, up to 6
overlay tracks, 4 text tracks and 6 audio tracks, undo depth 200. Text tracks always draw above every video layer.

### Command stack

Every edit is an `EditCommand`: a pure function from `Project` to an `EditOutcome`, either `Applied` (the new project) or
`Rejected` with a `Rejection` whose message is shown to the user. `TimelineEditor` owns the current project and the undo/redo history, coalesces slider drags that share a
`mergeKey` into one undo step, and enforces the 60:00 cap for every command. A command that makes the project longer than
the cap and longer than before is refused; shrinking edits are always allowed so an over-long legacy draft can be
repaired. Commands: add/delete/reorder track, track flags and volume, add/delete/split/trim/move/duplicate clip, reorder
main clip, extract audio, transform, volume, fades, mute, speed, effects, blend, text, aspect ratio, background colour,
rename, and a composite.

### Key classes

| Where | Class | Responsibility |
|---|---|---|
| domain | `TimelineEditor`, `EditCommand`, `Commands.kt` | Run commands, history, cap enforcement. |
| domain | `TrimBounds`, `TrimWindow` | One rule for what a trim edge may do; the drag UI and the command share it, so a drag stops exactly where the editor would refuse. |
| domain | `SnapEngine` | Magnetic snapping to the playhead, every clip edge and the timeline origin. |
| domain | `MediaPlanner` | Plans appending several imported videos to the main track in order. |
| domain | `port/Ports.kt` | `MediaProbe`, `ProjectStore`, `WaveformProvider`, `ExportEngine`, `ExportErrorReporter`, `IdGenerator`. |
| data | `JsonProjectStore`, `AtomicFiles` | Crash-safe draft (`draft.json.tmp` then rename). Corrupt drafts go to `quarantine/`, drafts from a newer app go to `newer/`; neither is overwritten. |
| data | `CachingThumbnailProvider`, `FrameCache`, `RetrieverPool`, `ByteBoundedLru`, `Coalescer` | Thumbnails: a byte-bounded RGB_565 LRU, a bounded retriever pool, duplicate requests coalesced. |
| data | `DiskWaveformProvider`, `AudioPeakDecoder`, `WaveformDiskCache` | Waveforms generated in the background and cached on disk. |
| data | `AndroidMediaProbe`, `MediaRecorderVoiceRecorder`, `MediaStoreOutputPublisher` | Probe, voice recording, publish to `Movies/Corto/` (API 29+). |
| media | `StudioPreviewEngine`, `SurfaceAwarePlayer` | Preview on one Media3 `CompositionPlayer`. |
| media | `CompositionBuilder`, `LayerPlan` | Turn a `Project` into a Media3 `Composition`; shared by preview and export. |
| media | `StudioExportEngine`, `StudioExportErrorReporter` | Transformer export with progress, cancellation and error reporting. |
| media | `ColorGradeEffect`, `TitleOverlay`, `TextLayoutEngine`, `ClipGainAudioProcessor` | GL colour pass, title rendering, per-clip gain and fades. |
| presentation | `EditorViewModel`, `EditorCore` | State (`StateFlow`), intents, one-shot effects; owns the preview engine and replaces it after a fatal error. |
| presentation | `PlaybackController`, `DraftSync`, `ExportController`, `MediaImporter`, `VoiceRecordingController`, `SubActionHandler` | Playhead and playback, autosave, export UI state, import, recording, action-bar routing. |

Data flow is unidirectional: the UI renders `EditorUiState` and sends `EditorIntent`s. Gestures send an
`EditorIntent.LiveUpdate` per frame (no history, rendered without re-preparing the composition) and **one**
`EditorIntent.Edit` on release, which is one undo step. One-shot `EditorEffect`s (snackbar, haptic, picker, permission
request, share, navigate back) are collected once.

### Where data lives

Everything Studio writes stays in the app's private storage until the user exports; source videos are never copied or
modified.

| Data | Location |
|---|---|
| The single project draft (autosaved 3 s after the last edit) | `filesDir/studio/draft` (plus `quarantine/` and `newer/`) |
| Voice takes | `filesDir/studio/recordings` (takes no clip references are pruned after a draft restore) |
| Export error log (about 64 KB, redacted) | `filesDir/studio/export-errors.jsonl` |
| Waveform cache | `cacheDir/studio-waveforms` |
| Export staging file (deleted on cancel; abandoned partials purged on the next export) | `cacheDir/studio-export` |
| Finished video | `Movies/Corto/` through MediaStore |

## The screen

Top to bottom in portrait. In landscape the preview takes the left side, and the timeline and any open tool panel share the
right column.

1. **Top bar**: back, project title (tap to rename), time left before the 60:00 cap, Undo, Redo, Export.
2. **Preview** (about 40 to 45% of the height) at the project aspect ratio, with move/scale/rotate handles for the selected
   overlay or text. Opacity is a slider in the Overlay tools.
3. **Timeline**: transport row (play/pause, current / total time, remaining time, zoom, add track), time ruler, playhead,
   and scrollable lanes with pinch-to-zoom, thumbnails and waveforms, drag handles for trim, drag to move or reorder.
   A track menu offers mute, solo, hide, lock, move up, move down and delete.
4. **Bottom action bar**: Add Media, Split, Trim, Overlay, Text, Audio, Adjust, Speed, Effects. Tapping one slides a
   sub-action strip in above it; tapping it again collapses it. Chips that do not apply to the selection are dimmed, and
   tapping one explains why in a snackbar.

| Tool | Sub-actions |
|---|---|
| Add Media | Add videos (Photo Picker, up to 20 at once), At playhead |
| Split | Split, Split all |
| Trim | Start here, End here, Reset trim, Duplicate, Delete |
| Overlay | Add overlay, Opacity, Blend, Fit, Fill |
| Text | Add text, Edit, Animation |
| Audio | Extract, Add music, Record voice, Volume, Fade, Mute |
| Adjust | Color, Rotate, Flip H, Flip V, Crop, Canvas, Reset |
| Speed | 0.5x, 1x, 2x, Custom |
| Effects | Filters, Intensity, Remove |

Haptics fire on split, on snapping (timeline and preview guides), on reaching the duration limit and when a disabled chip
is tapped, with a confirmation tick for a finished export or recording. Icons carry content descriptions and custom
controls share a 48 dp `minTouchTarget()` modifier (asserted for the action-bar and recording-bar controls in the
instrumented tests). TalkBack itself has not been exercised on a device.

## How the requested features map to code

| Feature | Behaviour | Tests |
|---|---|---|
| Trim | Drag handles on a selected clip, live frame under the handle, snaps to the playhead and neighbouring edges, stopped by the source length, by neighbours and by the cap. | `TrimClipTest`, `TrimBoundsTest`, `TrimDragSessionTest` |
| Split | At the playhead, on any track type, both halves keep effects, transform, text and fades. | `SplitClipTest`, `ClipActionsTest` |
| Duration cap | Blocks the edit, shows a snackbar and a haptic, and the remaining time stays in the top bar and transport row. | `DurationCapTest`, `TimelineEditorTest`, `EditorViewModelCommandsTest` |
| Undo / redo | Command stack with coalescing. | `TimelineEditorTest` |
| Snapping | Playhead, clip edges and origin. | `SnapEngineTest`, `DragMathTest` |
| Multi-track timeline | Lanes per track, reorder, mute, hide, lock, delete. | `TrackCommandsTest`, `TrackActionsTest`, `TimelinePanelInstrumentedTest` |
| Overlay / PiP | New layer above the main track, drag, pinch, rotate, opacity, centre and edge guides. | `TransformGeometryTest`, `TransformGestureTrackerTest` |
| Text | Bottom-sheet editor, direct manipulation, fade/slide/pop in and out. | `TimelineTextTest`, `PreviewElementsTest` |
| Audio | Per-track and per-clip volume, mute, solo, fades, extract, import, record; waveform lanes. | `TilesWaveformTest`, `EditorViewModelVoiceTest` |
| Multi-video | Photo Picker import appended in order; drag to reorder the main track. | `MediaPlannerTest`, `EditorViewModelImportTest`, `MoveDragSessionTest` |
| Colour, speed | Nine adjustments, 10 presets plus Original with intensity, speed 0.25x to 4x, rotate, flip, crop, aspect ratio. | `ClipPanelHelpersTest`, `EffectsInstrumentedTest` |
| Action bar | Expand/collapse, disabled state. | `BuildActionBarTest`, `ActionBarInstrumentedTest` |

## Preview and export

**Preview.** `StudioPreviewEngine` feeds the project to one `CompositionPlayer` and shows it in a `SurfaceView` whose buffer
is fixed per aspect ratio (720 px on the short side). Slider and gesture drags update the picture live; discrete edits
rebuild the composition (about 1.9 s on the software-decoder emulator).

**Export.** `StudioExportEngine` builds a real multi-layer Transformer `Composition` with the same `CompositionBuilder`:
the main track, every overlay with its transform, opacity and colour pass, all titles, and a mix of every audible track.
The user picks 720p, 1080p or 4K, 24, 30 or 60 fps, and H.264 or H.265. Progress is reported, cancelling deletes the
partial file, and a finished file is published to `Movies/Corto/` (API 29+) and can be shared. Export is refused before it
starts, with a plain-language reason, for Screen/Multiply blends, missing media, a source with no video stream, invalid
timing, overlapping clips on one track, HDR or wide-colour input, and a device with no encoder for the chosen codec, size
and frame rate. Failures go through `ExportErrorReporter`: a logcat line plus a
bounded (about 64 KB) redacted JSON-lines file under `filesDir`. Nothing leaves the device.

## Limits that come from Media3 and Android

| Topic | What the platform gives | What Studio does |
|---|---|---|
| Multi-layer preview | In Media3 1.11.1 `CompositionPlayer`'s multi-input video graph delivered no frame after a seek in our spike (API 36). | The preview draws **one** video layer (the main track, else the top visible one) plus titles and the audio mix. Overlay video layers appear in the export only; a notice in the preview says so. |
| Blend modes | The Media3 compositor does normal alpha-over only. | Screen and Multiply exist in the model, but the Blend panel shows them disabled with the reason. If a draft carries one anyway, the preview shows normal blending with a notice and export is refused with the reason. |
| Preview surface | With `CompositionPlayer`, a `SurfaceView` that is resized while its surface stays alive keeps receiving old-size buffers (black or cropped picture). | Fixed buffer size per aspect ratio. |
| Player errors | A `CompositionPlayer` that reported an error never recovers. | Fatal errors are detected and the engine is replaced, up to 3 times per 30 s, then on the next edit. |
| Release timeout | Replacing a composition releases the old decoders with a hard-coded 500 ms timeout, which fails if a rebuild is still starting its decoder (slow on software codecs, 4K, HEVC). | Rebuilds are serialised: an edit made during a rebuild waits for it (at most 5 s), and several edits in a row become one rebuild. |
| Real-time effects | One full-frame GL colour pass per video layer, and one overlay effect for all titles (at most 15 SDR overlays). | Heavy stacks, 4K and HEVC are device dependent; low-end devices may drop preview frames. HDR is rejected. |
| Frame rate | Frame dropping can only thin the source to every n-th frame; it never repeats or resamples frames. | The effective rate is the fastest source rate divided by a whole number nearest the request, never above the source: a 30 fps source exports at 30, 15 or 10 fps (so a 24 fps request gives 30). The 24/30/60 chips do not yet show the effective rate. |
| Export lifetime | Export runs in the app process, with no foreground service. | A killed process loses the export; partial files are purged on the next export. |
| Gallery save | `MediaStore` publishing needs API 29. | `:app` has minSdk 29; the Studio modules compile for 26 but only run through `:app`. |
| Microphone | Needs `RECORD_AUDIO` and a foreground user action. | Rationale first; no monitoring or countdown while recording. An interrupted take (app backgrounded, another app took the microphone, storage or length limit, recorder error) is kept as a "Voice" clip with a snackbar that offers Discard, and recording never resumes by itself. |

## Verification: actual versus deferred

Run on the final source state, 2026-11-06:

| Check | Result |
|---|---|
| JVM unit tests: `:studio-domain` 218, `:studio-data` 108, `:studio-media` 135, `:studio` 588 | 1,049 tests, 0 failures |
| `:studio-media` instrumented on the API 36 emulator (class filter from Setup): `StudioEngineSmokeTest` 9, `EffectsInstrumentedTest` 11 | 20/20 |
| `:studio-data` instrumented on the API 36 emulator: `StudioDataInstrumentedTest` 5 (probe, unreadable sources, thumbnails, waveform, gallery publishing that never overwrites; the microphone recorder is not covered) | 5/5 |
| `:studio` instrumented on the API 36 emulator (one unfiltered run): `PreviewPanel` 10, `StudioActivityLaunch` 1, `ActionBar` 12, `TimelinePanel` 11 | 34/34 |
| Manual on the emulator: two picked clips, play/pause, portrait and landscape rotation, opening and closing panels, a colour-slider swipe followed by Undo (repeated on a heavy clip), an unreadable source (the original failure plus 3 automatic engine swaps, then stop, no crash, honest error banner), then recovery on the next edit | done |

Honest caveats:

- `StudioEngineSmokeTest.preview_quickSuccessiveChanges_endHealthyAndShowTheLastProject` checks the end state only. With
  its cheap synthetic clip it passes with and without the rebuild serialisation, so it does not reproduce the release
  race. The race was reproduced and the fix confirmed through the real UI on a heavy clip (7 consecutive clean runs of a
  slider swipe followed by Undo, with the picture shown and no error banner; the same sequence failed before the fix).
- Engine replacement is unit-tested with fakes and was exercised once on the emulator with a real fatal error.
- `LayeredCompositionSpikeTest` (the Step-0 feasibility spike, also in the `:studio-media` instrumented set) was not re-run
  on the final state. Only its export case asserts on output (decoded pixels and tones of a two-layer render). Its six
  preview cases log what they observe (`MATRIX-PLAY`, `MATRIX-SEEK`, `PROBE`, `HARD-SEEK`, `FILLER-PLAY`,
  `PROBE-ENGINE` lines about the multi-input graph) and log a missing frame (for example `NO-FRAME`) instead of
  asserting it, so a green run of them says nothing about preview parity; they are the reproducible record of the
  "no frame after a seek" finding. The production export path is covered by
  `StudioEngineSmokeTest.export_layeredProject_rendersWindowsTitleAndMixedAudio`, which did run.

**Deferred, not passed:** API 26 to 35, physical devices, TalkBack, 200% font scale, real accelerometer rotation, HDR,
4K and H.265 export, long (hour-scale) projects, memory and stress runs, release minification, and the on-device
Audio, Export and Text flows (their code is unit-tested; they were not walked through on a device).

## Known limitations

- Preview shows one video layer; overlays are export-only (see above). Screen and Multiply blends are unavailable.
- `CompositionPlayer` is experimental in Media3 1.11.1; the engine replacement above works around its failure mode.
- Paused frame accuracy: the shown frame can lead the playhead by 2 to 3 frames and can be stale on slow decoders. A
  1 ms nudge may show the adjacent frame. After a discrete edit the preview keeps the old look until the rebuild is ready.
- Frame-rate chips do not explain the snap to the source rate. No photo clips in this version.
- Edits are blocked while an import is being planned or an export is running. A trim drag does not pause playback.
- With a panel open on a 731 dp tall phone, the preview shrinks to about 145 dp and the timeline to its minimum height.
- Cosmetic: the playhead knob covers the ruler's "0:00" and a trim handle can clip a clip label.
- There is no true bitmap pool: thumbnails use a byte-bounded RGB_565 LRU with a retriever pool and load lazily.
- No playback or monitoring during voice recording. Strings are inline English. Studio repeats the Nunito fonts (merged
  into one by resource merging).
- The exported video is one pass in the app process; very large 4K or HEVC jobs depend on the device encoder.

## Decisions and assumptions

- **Compose is additive.** The legacy Views editor is kept; Studio ships beside it in new modules, so the existing
  M1 trim/export workflow and drafts are untouched.
- **Hilt was not adopted** (AGP 9's built-in Kotlin versus KSP/kapt compatibility). A small manual container
  (`StudioContainer`, `StudioDependencies`) wires the app; tests replace the engine and stores through it.
- **kotlinx.serialization JSON, not Room**, for the single draft. It is simpler and gives atomic, inspectable files.
- **Microphone policy change.** The legacy docs promised no microphone permission. *Record voice* was requested, so
  `RECORD_AUDIO` and an optional microphone feature are declared, requested at runtime only after an in-app rationale.
  Denial leaves audio import available. This is reversible: remove the permission and the chip. See
  [privacy and licensing](../docs/privacy-and-licenses.md).
- **minSdk.** `:app` is API 29; Studio modules are written for 26 but untested below 36.

## Build order

1. Domain model, commands, snapping and cap, with unit tests (`:studio-domain`).
2. Storage, thumbnails, waveforms, probe, recorder and publisher (`:studio-data`).
3. A spike to decide what Media3 can do, then the preview and export engines and effects (`:studio-media`).
4. Presentation: view model, playback, autosave, export and import controllers.
5. UI: theme, shell and top bar, timeline, preview with transform handles, bottom action bar, panels.
6. Integration into `:app`, then on-device verification and fixes (surface resize, pause position, release timeout).

See also the [roadmap progress](../docs/roadmap-progress.md) for how this fits the release plan.
