# Corto Studio

Corto Studio is a single-screen, CapCut-style multi-track editor written in Kotlin with Jetpack Compose (Material 3) and
AndroidX Media3, in the dark Corto theme. Studio is the app's main entry: the launcher opens the **Studio projects home**,
which lists every Studio project and opens it in the editor. From **0.2.1/code4**, Studio is the only editor:
Classic navigation, Activity, foreground services and their permissions are removed. Historical Classic implementation
sources remain in the repository, but the release shrinker verifies that its Activity and both services are discarded.
Existing private data and source grants are not deleted or migrated; Classic drafts do not become Studio projects.
Keep the app open while exporting: Studio does not provide Classic's durable background exports.

Studio schema upgrades preserve a byte-verified copy of an older draft in
that project's `migrations/` folder before its first current-schema write.
If the backup cannot be created, the save fails visibly and the old draft
is not replaced. This is recovery metadata, not a second editable project.

Status: an engineering preview, verified on one API 36 emulator (see [Verification](#verification-actual-versus-deferred)).
It is not a release candidate, and the limits below are real, not hidden.

## Setup

Toolchain (same as the [root README](../README.md#build)): JDK 17, Android SDK Platforms 36/37, Build Tools 36.0.0 and the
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

Open Corto: the projects home appears. **New project** creates a project and opens the video picker; tapping a card
reopens a project. Studio autosaves the open project (debounced 3 s, and again when you leave the editor). There is no
account, network permission or analytics. `RECORD_AUDIO` is declared only for *Record voice*; see
[Decisions](#decisions-and-assumptions).

### Projects home

**Help** and **Rate us** are labeled, 48 dp actions below the home header.
Help opens a full-screen native reader with searchable **Guides** and
**Common questions**. Tap an article to expand its steps/answer; Close or
Android Back returns to the same project list. Search matches every entered
word in article titles and text within the chosen category. Help is bundled
offline and never edits projects or opens an external page.

Rate us opens this app's Google Play listing in the Play Store, falling back
to an HTTPS listing in a browser if the Store is unavailable. If neither can
open, a snackbar explains the failure. There are no automatic prompts,
star-rating gates, rewards or review SDKs. A listing may not be visible until
the app is available to that user's Play account/region; connectivity,
sign-in and review eligibility are controlled by Play or the browser.
This external user-initiated action adds no Internet permission to Corto.

`StudioHomeActivity` (the launcher activity, with the Corto splash) shows `HomeScreen`: the Corto wordmark, a gradient
**New project** card, then an adaptive grid of project cards (two columns on a phone in portrait, more on wider screens).
Each card shows a cover frame (the first main-track clip at its trim-in point, through the shared thumbnail cache), the
aspect ratio, the duration, the name, when it was last edited and the clip count. Its menu offers Open, Rename, Duplicate
and Delete; delete asks first and explains that original videos, music and exported videos are not touched.

- A project file that cannot be read is listed as **damaged** (kept aside, can only be deleted) and one saved by a newer
  Corto as **needs a newer Corto** (left byte-identical); neither can be opened, renamed or duplicated.
- An untouched new project is never saved, so backing out of the picker leaves no empty card.
- On first launch the old single Studio draft (`filesDir/studio/draft/draft.json`) is copied into the library, verified
  by reloading, and only then removed; a marker records completion. Its `quarantine/` and `newer/` folders stay.
- Each card is one TalkBack item whose label reads the name, duration, clip count, canvas and age; the menu button is a
  separate 48 dp control.

## Modules and layers

```
:app ──▶ :studio ──▶ :studio-data  ──▶ :studio-domain
              └────▶ :studio-media ──▶ :studio-domain
```

| Module | Layer | What lives there |
|---|---|---|
| `:studio-domain` | domain | Pure Kotlin/JVM, no Android. Project/track/clip model, the command stack, trim and snap rules, and the ports (interfaces) the other layers implement. |
| `:studio-data` | data | Project library and atomic JSON project stores, thumbnail and waveform caches, media probing, voice recorder, gallery publishing. |
| `:studio-media` | data (media engine) | Media3 preview engine (`CompositionPlayer`), Transformer export engine, GL colour/title effects, clip gain. |
| `:studio` | presentation + ui | `EditorViewModel` (state in, intents out), `HomeViewModel`, the Compose screens, `StudioHomeActivity`, `StudioActivity`, and a small manual DI container. |

Dependencies only point downward, so the domain can be unit-tested on the JVM and the UI can be tested against fakes.

## Data model

All times are microseconds. Everything the user edits lives in an immutable `Project`; the UI never owns editing state.

| Type | Fields (abridged) |
|---|---|
| `Project` | `id`, `name`, `aspectRatio` (16:9, 9:16, 1:1, 4:5, 4:3, 3:4, 21:9), `backgroundColorArgb`, `tracks`. `totalDurationUs` and `remainingUs` are derived. |
| `Track` | `id`, `type` (`VIDEO`, `OVERLAY_VIDEO`, `GRAPHIC`, `TEXT`, `AUDIO`), `zIndex`, `muted`, `hidden`, `locked`, `solo`, `volume`, `clips`. |
| `Clip` | `id`, `media` (URI and probe info), `startInTimelineUs`, `sourceInUs`, `sourceOutUs`, `speed`, `transform`, `volume`, `muted`, `fadeInUs`, `fadeOutUs`, `effects`, `blendMode`, optional `text` or `graphic`, `label`. |
| `Transform` | canvas-normalised `x`, `y`, `scale`, `rotationDegrees`, `opacity`, flips, `crop`. The same values drive the preview and any export size. |
| `ClipEffects` | nine `ColorAdjustments` (brightness, contrast, saturation, temperature, tint, highlights, shadows, sharpness, vignette) plus a preset `filter` with an intensity. |
| `TextContent` | text, font, size, colour, bold/italic, alignment, stroke, shadow, background, in/out animation (none, fade, slide, pop). |
| `GraphicContent` | a sticker or picture: `kind` (`STICKER`, `PICTURE`), either a built-in Corto `stickerId` or an imported image `uri`, its pixel size, and in/out animation (the same four as text). |
| `Transition` | stable `id`, adjacent main-track `leftClipId` / `rightClipId`, `type` (cross-dissolve, wipe left, slide left), and integer-microsecond `durationUs`. Stored separately in `Project.transitions`; source trim ranges remain unchanged. |

Limits (`StudioLimits`): project duration **60:00**, minimum clip 100 ms, speed 0.25x to 4x, volume up to 2x, up to 6
overlay tracks, 4 sticker tracks, 4 text tracks and 6 audio tracks, undo depth 200. Sticker tracks draw above every
video layer and text tracks above stickers. Like text, stickers and pictures are virtual clips with no media: a new one
lasts 3 s and can be trimmed, split, moved and stretched freely.

### Command stack

Every edit is an `EditCommand`: a pure function from `Project` to an `EditOutcome`, either `Applied` (the new project) or
`Rejected` with a `Rejection` whose message is shown to the user. `TimelineEditor` owns the current project and the undo/redo history, coalesces slider drags that share a
`mergeKey` into one undo step, and enforces the 60:00 cap for every command. A command that makes the project longer than
the cap and longer than before is refused; shrinking edits are always allowed so an over-long legacy draft can be
repaired. Commands: add/delete/reorder track, track flags and volume, add/delete/split/trim/move/duplicate clip, reorder
main clip, extract audio, transform, volume, fades, mute, speed, effects, blend, text, sticker animation, aspect ratio,
background colour, rename, and a composite.

### Key classes

| Where | Class | Responsibility |
|---|---|---|
| domain | `TimelineEditor`, `EditCommand`, `Commands.kt` | Run commands, history, cap enforcement. |
| domain | `TrimBounds`, `TrimWindow` | One rule for what a trim edge may do; the drag UI and the command share it, so a drag stops exactly where the editor would refuse. |
| domain | `SnapEngine` | Magnetic snapping to the playhead, every clip edge and the timeline origin. |
| domain | `MediaPlanner` | Plans appending several imported videos to the main track in order, and places new overlays, text, stickers and pictures on a free lane. |
| domain | `port/Ports.kt`, `port/ProjectLibrary.kt`, `port/GraphicProbe.kt` | `MediaProbe`, `GraphicProbe`, `ProjectStore`, `ProjectLibrary`, `WaveformProvider`, `ExportEngine`, `ExportErrorReporter`, `IdGenerator`. |
| data | `JsonProjectLibrary` | One folder per project id; lists summaries (never throws), renames, duplicates, deletes only that folder, migrates the legacy draft once, and reports the sources every project references. |
| data | `JsonProjectStore`, `AtomicFiles` | One crash-safe project file (`draft.json.tmp` then rename). Corrupt files go to `quarantine/`, files from a newer app go to `newer/`; neither is overwritten. |
| data | `CachingThumbnailProvider`, `FrameCache`, `RetrieverPool`, `ByteBoundedLru`, `Coalescer` | Thumbnails: a byte-bounded RGB_565 LRU, a bounded retriever pool, duplicate requests coalesced. |
| data | `DiskWaveformProvider`, `AudioPeakDecoder`, `WaveformDiskCache` | Waveforms generated in the background and cached on disk. |
| data | `AndroidMediaProbe`, `MediaRecorderVoiceRecorder`, `MediaStoreOutputPublisher` | Probe, voice recording, publish to `Movies/Corto/` (API 29+). |
| media | `StudioPreviewEngine`, `SurfaceAwarePlayer` | Preview on one Media3 `CompositionPlayer`. |
| media | `CompositionBuilder`, `LayerPlan` | Turn a `Project` into a Media3 `Composition`; shared by preview and export. |
| media | `StudioExportEngine`, `StudioExportErrorReporter` | Transformer export with progress, cancellation and error reporting. |
| media | `ColorGradeEffect`, `TitleOverlay`, `TextLayoutEngine`, `ClipGainAudioProcessor` | GL colour pass, title rendering, per-clip gain and fades. |
| media | `GraphicOverlay`, `GraphicImages`, `CortoStickerAssets` | Sticker and picture rendering (one bitmap overlay per clip, shared by preview and export), bounded image decoding and probing, the bundled Corto sticker set. |
| presentation | `EditorViewModel`, `EditorCore` | State (`StateFlow`), intents, one-shot effects; owns the preview engine and replaces it after a fatal error. |
| presentation | `HomeViewModel`, `HomeText` | Projects home: list, open, rename, duplicate and delete, card labels and spoken descriptions. |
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
| Projects (one folder per project, autosaved 3 s after the last edit and when leaving the editor) | `filesDir/studio/projects/<id>/` (plus `quarantine/` and `newer/` inside each) |
| The pre-library single draft (migrated once into the library, then removed) | `filesDir/studio/draft` (its `quarantine/` and `newer/` stay) |
| Voice takes | `filesDir/studio/recordings` (takes no project references are pruned after a restore or a delete; skipped while any project is damaged or newer) |
| Export error log (about 64 KB, redacted) | `filesDir/studio/export-errors.jsonl` |
| Waveform cache | `cacheDir/studio-waveforms` |
| Export staging file (deleted on cancel; abandoned partials purged on the next export) | `cacheDir/studio-export` |
| Finished video | `Movies/Corto/` through MediaStore |

## The screen

Top to bottom in portrait. In landscape the preview takes the left side, and the timeline and any open tool panel share the
right column.

1. **Top bar**: back, project title (tap to rename), time left before the 60:00 cap, Undo, Redo, Export.
2. **Preview** (about 40 to 45% of the height) at the project aspect ratio, with move/scale/rotate handles for the selected
   overlay, text, sticker or picture. Opacity is a slider in the Overlay and Stickers tools.
3. **Timeline**: transport row (play/pause, current / total time, remaining time, zoom, add track), time ruler, playhead,
   and scrollable lanes with pinch-to-zoom, thumbnails and waveforms, drag handles for trim, drag to move or reorder.
   A track menu offers mute, solo, hide, lock, move up, move down and delete.
4. **Bottom action bar**: Add Media, Split, Trim, Overlay, Text, Stickers, Audio, Adjust, Speed, Effects. Tapping one slides a
   sub-action strip in above it; tapping it again collapses it. Chips that do not apply to the selection are dimmed, and
   tapping one explains why in a snackbar.

| Tool | Sub-actions |
|---|---|
| Add Media | Add videos (Photo Picker, up to 20 at once), At playhead |
| Split | Split, Split all |
| Trim | Start here, End here, Reset trim, Duplicate, Delete |
| Transitions | Between clips |
| Overlay | Add overlay, Opacity, Blend, Fit, Fill |
| Text | Add text, Edit, Animation |
| Stickers | Corto (built-in sticker grid), Import (PNG, WebP or any image file), Picture (Photo Picker), Opacity, Animation |
| Audio | Extract, Add music, Record voice, Volume, Fade, Mute |
| Adjust | Color, Rotate, Flip H, Flip V, Crop, Canvas, Reset (Rotate and Flip also work on stickers and pictures) |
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
| Stickers and pictures | Added like text at the playhead on a sticker lane: 14 built-in Corto stickers, an imported image file or a gallery picture; drag, pinch, rotate, flip, opacity, fade/slide/pop in and out; drawn in the preview and the export. | `GraphicEditingTest`, `GraphicPlacementTest`, `EditorViewModelStickerTest`, `BuildActionBarTest` |
| Audio | Per-track and per-clip volume, mute, solo, fades, extract, import, record; waveform lanes. | `TilesWaveformTest`, `EditorViewModelVoiceTest` |
| Multi-video | Photo Picker import appended in order; drag to reorder the main track. | `MediaPlannerTest`, `EditorViewModelImportTest`, `MoveDragSessionTest` |
| Colour, speed | Nine adjustments, 10 presets plus Original with intensity, speed 0.25x to 4x, rotate, flip, crop, aspect ratio. | `ClipPanelHelpersTest`, `EffectsInstrumentedTest` |
| Action bar | Expand/collapse, disabled state. | `BuildActionBarTest`, `ActionBarInstrumentedTest` |

### Transitions between videos

Tap the **+** at a join on the main video lane, or select a main clip and open
**Transitions > Between clips**. The panel offers12 original styles: **Cross-dissolve**, **Wipe left**,
**Slide left**, **Fade through black**, **Fade through white**, **Zoom in**,
**Spin**, **Blur dissolve**, **Circle reveal**, **Pixel dissolve**,
**Diagonal wipe** and **Venetian blinds**. The fixed **Apply & preview**
action commits the chosen style and numeric duration, seeks just before the
join and plays it. **Preview applied** replays the saved style; the Applied
summary distinguishes it from a pending chip selection. **Close** never
applies pending settings. Applied joins use an animation marker. Markers
have 48 dp targets; crowded joins can always be reached through Previous/Next.
Selecting a clip hides join targets so its trim gestures retain priority;
opening the Transitions tool shows them again.

The transition renderer requires **API 28 or newer**; the packaged app
already requires **API 29**, unchanged by this feature. When Studio is
embedded on API26/27, its panel explains the limit and disables Apply; stored
transitions are retained and can still be removed to recover ordinary preview.

Transitions last **0.1 to 2 seconds**, subject to the exact maximum shown for
the join. They are centered on the cut, use extra trimmed source frames, and
**do not shorten the timeline or move titles, stickers, music or other clips**.
Both neighbours must play at 1x. Leave extra footage after the left trim-out
and before the right trim-in; a whole, untrimmed source normally has no such
handles. Short clips also limit the maximum so neighbouring transitions
cannot overlap. Invalid durations remain visible, rather than being silently
clamped; **Use maximum duration** is an explicit choice.

**Audio keeps its existing cut at the join**, with the original clip volume,
mute and audio fades. Handle footage supplies picture only, not extra audio.
Apply, update and Remove are undoable and use the existing autosave flow.
An edit that would invalidate an existing join is refused; remove that
transition first, make the edit, then add a new transition. Original media
is never modified. Draft schema **3** adds transitions; schemas 1/2 still
open, and older app builds preserve and refuse schema-3 drafts.

When source handles are missing, **Trim handles...** offers a confirmation
before trimming only the missing tail/head footage and inserting the
transition as one undoable edit. That preparation can shorten the main video
and move its downstream clips; the confirmation shows the before/after length.
Text, graphic and music times stay on their existing project clock. This is
never an automatic trim or duration correction. Afterwards the transition
itself preserves the newly accepted timeline.

### Video styles and additional color looks

In **Effects > Filters**, choose a color look and a separate **Video effect**.
The15 styles include2x2 grid, triptych, blur, blur focus, tilt shift, glow,
pixelation, RGB split, glitch, film grain, VHS, sepia, duotone, kaleidoscope
and mirror. Grid/triptych repeat the selected clip, not independent cameras;
focus blur uses a fixed central region, not AI subject tracking. Manual
overlays remain the way to assemble different video sources.

Strength is independently adjustable for the look and style.0% is neutral;
selecting a different look/style starts at100% so a previous zero-strength
choice does not make it silently invisible. Effects > Remove clears both
the look and style while keeping manual Color adjustments. Six original
color recipes are appended without altering existing recipe IDs/values.
One style per clip plus the existing grade/look keeps processing bounded.
Procedural effects use project time and a stable clip seed, not wall time.

Studio draft schema4 adds typed/versioned styles (schema1/2/3 load with no
style; older apps preserve/refuse4). Commands, save/reopen and shared
preview/export validate the style version and strength; unsupported nodes
are not silently bypassed.

This is a bounded Studio slice, not a proprietary transition-pack catalogue or a change
to the Classic editor's separate fixed-dissolve workflow. See
[current transition evidence](../docs/architecture.md#studio-source-handle-transitions-2026-12-01).
The implementation requires Media3 **1.12.0-rc01** for the supported seekable
multi-input frame-processor path. This is a release-candidate dependency for
internal debug development, not release qualification. All Media3 declarations
are synchronized; no-transition preview keeps its existing path.

## Preview and export

**Preview.** `StudioPreviewEngine` feeds the project to one `CompositionPlayer` and shows it in a `SurfaceView` whose buffer
is fixed per aspect ratio (720 px on the short side). Slider and gesture drags update the picture live; discrete edits
rebuild the composition (about 1.9 s on the software-decoder emulator).
Projects containing transitions use the supported RC frame processor for
seekable simultaneous video inputs; both moving source frames are rendered,
not captured stills. The no-transition preview path and its existing
overlay-video notice remain unchanged.

**Export.** `StudioExportEngine` builds a real multi-layer Transformer `Composition` with the same `CompositionBuilder`:
the main track, every overlay with its transform, opacity and colour pass, every sticker and picture, all titles, and a
mix of every audible track.
The user picks 720p, 1080p or 4K, 24, 30 or 60 fps, and H.264 or H.265. Progress is reported, cancelling deletes the
partial file, and a finished file is published to `Movies/Corto/` (API 29+) and can be shared. Export is refused before it
starts, with a plain-language reason, for Screen/Multiply blends, missing media, a source with no video stream, invalid
timing, overlapping clips on one track, HDR or wide-colour input, and a device with no encoder for the chosen codec, size
and frame rate. Failures go through `ExportErrorReporter`: a logcat line plus a
bounded (about 64 KB) redacted JSON-lines file under `filesDir`. Nothing leaves the device.

## Limits that come from Media3 and Android

| Topic | What the platform gives | What Studio does |
|---|---|---|
| Multi-layer preview | The old multi-input graph does not support seeking. Transition projects use Media3 1.12's supported frame processor on API28+. | No-transition preview still draws **one** video layer plus titles/graphics and audio, with an export-only overlay notice. Transition projects draw simultaneous source pictures and video overlays; their shared preview/export path has separate focused evidence. |
| Blend modes | The Media3 compositor does normal alpha-over only. | Screen and Multiply exist in the model, but the Blend panel shows them disabled with the reason. If a draft carries one anyway, the preview shows normal blending with a notice and export is refused with the reason. |
| Preview surface | With `CompositionPlayer`, a `SurfaceView` that is resized while its surface stays alive keeps receiving old-size buffers (black or cropped picture). | Fixed buffer size per aspect ratio. |
| Player errors | A `CompositionPlayer` that reported an error never recovers. | Fatal errors are detected and the engine is replaced, up to 3 times per 30 s, then on the next edit. |
| Release timeout | Replacing a composition releases the old decoders with a hard-coded 500 ms timeout, which fails if a rebuild is still starting its decoder (slow on software codecs, 4K, HEVC). | Rebuilds are serialised: an edit made during a rebuild waits for it (at most 5 s), and several edits in a row become one rebuild. |
| Real-time effects | One full-frame GL colour pass per video layer, and one overlay effect for all titles (at most 15 SDR overlays). | Heavy stacks, 4K and HEVC are device dependent; low-end devices may drop preview frames. HDR is rejected. |
| Stickers and pictures | Media3 draws bitmaps through `OverlayEffect` (15 overlays per effect) on the final frame; it has no per-overlay blend modes or colour effects. | Each sticker or picture is one bitmap overlay drawn above the video layers and below the titles, in preview and export alike; more than 15 overlays use extra passes. Images are decoded once per composition at no more than the canvas' longest side (2048 px cap, power-of-two subsampling, EXIF orientation applied). Files over 40 MB, a side over 16,384 px or more than 120 MP are refused at import. No colour grade, filter or blend mode on graphics. |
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

#### Projects home and launcher switch (2026-11-06)

Run after the home, the project library and the launcher change were added (API 36 emulator only):

| Check | Result |
|---|---|
| JVM: `:studio` 608 (adds `HomeTextTest` 6, `HomeViewModelTest` 12, 2 editor tests), `:studio-data` 142 (adds `JsonProjectLibraryTest` 29 and 5 store tests), `:studio-domain` 218 | 0 failures; 1 data test skipped (deleting through a symlink cannot be set up on Windows) |
| Instrumented: `StudioHomeInstrumentedTest` (rename and delete from a card's menu against the real library), `StudioActivityLaunchInstrumentedTest` | 2/2 (the home test re-run after the status-bar scrim) |
| Merged debug manifest: `StudioHomeActivity` is the only launcher, with `Theme.Corto.Studio.Starting`; `MainActivity` is no longer exported | checked |
| Manual: install over an existing single draft (it migrated into the library, then the old file was removed); New project → picker → two clips → back shows the card with its cover and "0:08 · 2 clips"; backing out of the picker leaves no card; reopening a card restores its clips; Duplicate; Home → Classic editor → *Open Corto Studio* returns to the same home | done |

The other `:studio-media` and `:studio` instrumented classes were not re-run for this change (the editor screen is
unchanged apart from opening a given project). Landscape and wide-screen layouts of the home are not checked on a device.

#### Stickers and pictures (2026-11-06)

Run after the Stickers tool, the GRAPHIC lanes and project schema 2 were added (API 36 emulator only):

| Check | Result |
|---|---|
| JVM: `:studio` 626 (adds `EditorViewModelStickerTest` 14, the sticker `BuildActionBarTest` cases, a `TimelineTextTest` graphic case and updated `TrackActionsTest`/`EditorHelpersTest`), `:studio-domain` 235, `:studio-media` 147, `:studio-data` 142 | 0 failures; 1 data test skipped (symlink, as above) |
| `:studio` instrumented sources compile | compiled; the instrumented suites were not run |
| Manual: a version-1 project opened under schema 2; the Stickers strip (Corto, Import, Picture, Opacity disabled with nothing selected, Animation); the 14-sticker grid; a sticker added at the playhead on its own lane with handles and "Undo Add sticker"; a drag moved it; a photo from the Photo Picker added at its 3:2 aspect on a second lane with "Undo Add picture"; opacity about 40% ("Undo Transform") and Pop in / Fade out ("Undo Edit sticker"), invisible at 0:00 and shown at 0.8 s | done |
| Export parity: 1080p H.264 export logged `graphics=2`; a frame extracted at 1 s shows the photo over the sticker at the previewed positions, and both are gone at 5 s | done |
| Persistence: reinstall and reopen restored both lanes ("4 clips" on the home card) | done |

**Deferred, not passed:** the Import document-picker flow, real two-finger pinch and rotate on graphics, TalkBack on the
sticker grid and lanes, many or very large images (memory and performance), the `:studio` instrumented suites, API 26
to 35 and physical devices.

## Known limitations

- Preview shows one video layer; overlays are export-only (see above). Screen and Multiply blends are unavailable.
- `CompositionPlayer` is experimental in Media3 1.11.1; the engine replacement above works around its failure mode.
- Paused frame accuracy: the shown frame can lead the playhead by 2 to 3 frames and can be stale on slow decoders. A
  1 ms nudge may show the adjacent frame. After a discrete edit the preview keeps the old look until the rebuild is ready.
- Frame-rate chips do not explain the snap to the source rate. Pictures are timed overlays on a sticker lane; there are
  no full-frame photo clips on the main track yet.
- Stickers and pictures: the image cannot be swapped on an existing clip (delete it and add another). Adjust > Reset
  sets a sticker to fit the whole canvas (scale 1) rather than its 35% default. Opening a project straight into a
  sticker can briefly hold the first frame while the image decodes (later ones are preloaded). Decoded images are not
  cached across composition rebuilds. A picture whose file was deleted or whose permission was revoked is flagged as
  missing and blocks export until it is removed or picked again.
- Edits are blocked while an import is being planned or an export is running. A trim drag does not pause playback.
- With a panel open on a 731 dp tall phone, the preview shrinks to about 145 dp and the timeline to its minimum height.
- Cosmetic: the playhead knob covers the ruler's "0:00" and a trim handle can clip a clip label.
- There is no true bitmap pool: thumbnails use a byte-bounded RGB_565 LRU with a retriever pool and load lazily.
- No playback or monitoring during voice recording. Strings are inline English. Studio repeats the Nunito fonts (merged
  into one by resource merging).
- The exported video is one pass in the app process; very large 4K or HEVC jobs depend on the device encoder.
- Projects home: classic-editor projects are not listed or imported (the two editors keep separate project files).
  Deleting a project does not release the persisted read permissions of its videos. While any project is damaged or
  needs a newer Corto, unused voice recordings are not pruned. Moving the launcher to `StudioHomeActivity` can remove a
  home-screen shortcut that pointed at the old entry; add it again from the app drawer.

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
- **Stickers and pictures (project schema 2).** They reuse the text model: a virtual timed clip on its own lane with the
  shared `Transform` and the text in/out animations. A version-1 draft opens unchanged; a project saved with stickers
  is schema 2, which an older Corto build refuses (and keeps) rather than misreading. Sticker lanes sit above overlays
  and below text. *Import* uses the document picker (PNG, WebP or any image, keeping transparency); *Picture* uses the
  Photo Picker. Imported files are referenced by URI with a persisted read grant and never copied. The 14 built-in
  stickers are the owner-supplied Corto mascot artwork, bundled in `:studio-media` assets; release licensing clearance
  for in-video use is still open (see [privacy and licensing](../docs/privacy-and-licenses.md)).

## Build order

1. Domain model, commands, snapping and cap, with unit tests (`:studio-domain`).
2. Storage, thumbnails, waveforms, probe, recorder and publisher (`:studio-data`).
3. A spike to decide what Media3 can do, then the preview and export engines and effects (`:studio-media`).
4. Presentation: view model, playback, autosave, export and import controllers.
5. UI: theme, shell and top bar, timeline, preview with transform handles, bottom action bar, panels.
6. Integration into `:app`, then on-device verification and fixes (surface resize, pause position, release timeout).

See also the [roadmap progress](../docs/roadmap-progress.md) for how this fits the release plan.
