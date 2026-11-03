# Corto design integration

The product's commercial name is **Corto**. Apply the supplied [Android design kit](../assets/README.md) before resuming N5 qualification/alpha packaging. This is a branding/UI work package, not a new editing/rendering phase or a release announcement.

## Plan

1. **Brand foundation:** merge the supplied resource kit without overwriting existing strings/IDs. Add the specified Material Components 1.12.0 and AndroidX splash-screen 1.0.1 dependencies. Use the Views path, not a Compose migration.
2. **Application identity:** label the launcher Corto; use supplied adaptive/round/themed icons, ink splash and white notification symbol. Preserve `org.libreframe.app`, project schemas/storage, grants and service actions so an update keeps existing drafts and permissions.
3. **Screens:** apply semantic light/dark colors, Nunito headings and Nunito Sans body/controls/timecodes. Use Material buttons, outlined trim fields, cards and dialogs; keep 12/20/28 dp rounded shapes and accessible touch targets. Handle system bars, cutouts, keyboard and large text.
4. **Brand moments:** use the unchanged light/reverse logotype at least 96 dp wide with clear space. Use at most one mascot per screen: unbordered on plain cream, sticker on dark/colored surfaces, with empty/loading/done/error poses only where meaningful. Do not expose unimplemented sticker-in-video, music, caption or sharing tools.
5. **Notices:** bundle both supplied SIL OFL files in the APK and expose their complete text from About Corto. Record fonts, brand assets and new runtime dependencies in the license inventory.
6. **Verification:** compile/build/lint; check branding resources, typography and color contrast in light/dark configurations, launcher/splash/notification wiring, accessible layout and in-app notices. Run existing storage/recovery/media/export regressions and inspect the running app. Update the roadmap completion/evidence with actual results and remaining N5 gates.

## Acceptance

- Corto is the user-visible name; no data-losing package rename, uninstall or schema change.
- Supplied logos/fonts/icon geometry and brand palette remain unmodified. Dynamic wallpaper colors do not replace the palette.
- Coral/sun buttons use ink text, not white. Small accent text on cream uses Coral Deep; secondary text uses the semantic muted colors.
- Both day/night layouts remain readable, scrollable and usable with large text; existing field IDs, input retention, confirmation and cancellation semantics remain intact.
- Font notices are available offline inside the installed app. No font download, account, network permission, AI dependency or CI work is introduced.
- Existing functionality is preserved; branding does not imply M1 release, trademark clearance, broad codec/device support or completion of N5.

## Scope decisions

The kit's Compose examples are intentionally not added: the app uses Views, and the kit provides the matching XML implementation. Store artwork and source SVG/PNG sticker libraries remain in the supplied assets for future distribution/manual-editing phases; there is no new rendered-sticker feature. Historical LibreFrame references in old verification records remain historical, while current product copy uses Corto.

## Delivery

Implementation and measured results are recorded in [roadmap completion](roadmap-progress.md) and [architecture/verification](architecture.md). N5 remains next after this branding package.

## Editor widget integration contract

The isolated Views widgets are implementation scaffolding for the approved visual/trim package, **not runtime qualification or a full-M3 completion claim**. The activity/VM owns navigation, raw-input recovery, durable transactions, source/profile guards and rendering. Widgets neither write projects nor create players, exports or bitmap caches.

- **`EditorPreviewFrame`**: call `setPreviewContent` with an unparented, caller-owned VideoView or ImageView; bind `EditorPreviewUiState` with aspect, description, honest precision text and optional real transport action. The full-width ink stage centers the aspect rectangle in both dimensions. Stage decoration is not the rendered canvas background. No View rotation, scale or color filter stands in for an exported effect.
- **Actual composed frames**: the coordinator checks the returned revision/selection/generation before assigning its owned bitmap to the ImageView; stale results are recycled instead. Bind the ready state with the current `EditorWidgetToken`, then call `recordPresentedFrame(EditorPresentedFrame(...))` after assigning the bitmap. This checks bitmap presence/dimensions and tags readiness for screenshots; it does not prove export parity. The coordinator owns copying synchronous callback buffers and recycling replaced images.
- **`TrimRangeView`**: bind canonical Long source duration/start/end plus a token. `onCandidateChanged` is transient; `onCommitCandidate` is one UP-only request, or one explicit keyboard/accessibility/fine-step request. CANCEL/detach restores the prior gesture state. Binding cannot trigger a commit. Float coordinates project the track only; the untouched endpoint is copied exactly. Failed saves retain `candidateForRetry`; reuse the parent's operation ID on retry. Only a subsequent parent `bind` may acknowledge durable success.
- **Raw trim input**: the widget exposes `startInput`/`endInput` under the original `trim_start`/`trim_end` IDs. Wire `onRawInputChanged` to the existing parsing/recovery owner, rather than adding a second TextWatcher that would react to programmatic binds. Preserve raw strings, expected revision and incomplete IME input separately from the last accepted Long range. Pass `recoverRawInput`/`hasUnacceptedRawInput` to reveal the secondary exact panel; default entry keeps it collapsed. Invalid raw input blocks gestures until corrected or explicitly discarded.
- **`VisualInspectorView`**: bind the typed canvas/selected-clip visual snapshot and **metadata-oriented** source dimensions. Picture, Canvas and Adjust controls edit a local typed candidate; `onApplyCandidate` asks the coordinator to save its canvas/clip values together. Crop precedes subsequent user rotation/mirrors, must retain one oriented source pixel, and has numerical alternatives. Positions are normalized −1…1 displacements in canvas width/height. Fine controls do not quantize untouched stored values. Common ratios show 1280×720, 720×720 and 720×1280 suggestions, still subject to planner validation.
- Bind `explicitCanvas` from the visual snapshot. Legacy `canvas=null` is not an explicit Landscape choice; it has an original-sizing explanation, no selected ratio and no falsely implied background default. `candidate.changesFrom(acceptedUiState)` produces the delta: unchanged canvas stays null, unchanged clip entries are omitted, and an explicit ratio/background choice forces a canvas transaction even when it equals the resolved default. Picture/Adjust alone must not silently convert legacy canvas sizing.
- The media contract has a separate bounded-render consequence: **non-neutral** Picture/Adjust settings with `canvas=null` use the default Landscape canvas. The inspector warns about this before Apply, instead of claiming original sizing remains. Only unchanged/neutral legacy values are a no-op preserving original sizing. The coordinator must show/review actual output geometry and size the preview from the returned bitmap; choosing another explicit Canvas is the alternative.
- `onRawDraftChanged` and `captureRawValues` expose invalid/incomplete visual strings independently; restoration accepts both a typed candidate and raw values. Failed Apply retains its candidate, and retry retains the token. Compare is an ephemeral adjustment bypass through `onCompareChanged`; it is never included in the exported candidate. Set `canEditVisuals=false` with a precise explanation until source/color/profile qualification allows the controls; unsupported tools are not exposed as mock buttons.
- **Worker ordering**: the coordinator invokes the revision-checked `commitVisuals`/trim transaction on its worker, binds SAVING while pending, then binds the actual accepted state only after durable success. Failures bind FAILED without replacing accepted values. Stale tokens cannot overwrite a newer revision. Export remains COPY versus RENDER guarded; unsupported visual/color settings are never silently dropped.

`editor_ui_*` resources reuse the bundled Nunito/Nunito Sans, semantic day/night colors and 12/20/28dp families. Controls have 48dp targets; 200% text reflows summaries/tabs vertically and uses the parent's scrolling/insets. The parent composes a compact project heading → stage/transport → primary trim rail → real inspector, rather than placing the oversized branding and duplicate source actions above the preview.

### Approved compact-control refinement

The later UI-only refinement renders trim Start/End/Duration and spoken range values
with **one decimal second** (for example `1.5 s`). Decimal rounding is presentation
only; canonical Long microseconds, untouched submillisecond endpoints, transient
gesture candidates, pending operation receipts and retries remain exact. The
secondary millisecond fields retain their existing IDs, labels and raw/IME recovery,
and stay collapsed by default unless recovery/validation requires them.

Real related actions share adaptive grids: Undo/Redo, frame steps, mirrors,
quarter-turn shortcuts, fine steppers, Apply/Cancel and source/recovery actions.
Grids wrap into fewer columns at narrow widths or 200% text; controls keep at least
48dp touch targets rather than shrinking text or hiding options. Fit/Fill and common
canvas ratios use Material radio buttons with the original option IDs, full spoken
consequences and single-selection semantics. Their View type intentionally changes
from MaterialButton to MaterialRadioButton.

### Bounded static manual-title editor contract

The verified bounded local-development package adds one optional static title, not a text
layer/timeline, subtitle cue, animation preset or font library. `TitleEditorView`
is a Views type card after the existing inspector. Add starts with blank text;
the multiline field never generates writing. Primary project-time/size/box controls
retain secondary exact microsecond and normalized-coordinate inputs. Style is
fixed system sans-serif NORMAL/BOLD, named opaque RGB choices and actual
START/CENTER/END radios. Font size is a fraction of canvas height, never display
density or the user's app font scale. Controls reuse the compact adaptive grids,
semantic themes and existing dropdowns.

The text field is not an output preview. Review invokes the shared title layout
and native frame renderer. Only a matching actual candidate frame, labeled
**Unapplied title review**, enables Apply. Its presentation marker binds the
accepted project revision, draft generation and operation identity separately
from ordinary saved-project preview. Glyph/fallback/overflow diagnostics preserve
the entire authored string; missing glyphs and overflow block Apply. System
fallback faces are honestly UNKNOWN, including API 29; a family name is not
proof of the actual fallback face, and no cross-device font identity or identical
fallback rendering is promised. The 5 percent safe-area guide warns without
automatically resizing. A title outside the canvas is rejected.

The primary receipt stays compact: system family/style, UNKNOWN fallback identity
and understandable review status. Blocking glyph/overflow diagnostics remain
visible, along with safe-area warnings. The full, unmodified backend receipt,
including device/layout/raster fingerprints, is available through the secondary
**Font and layout details** control, closed by default. Its display does not parse
away proof data or change the candidate; capture JSON and immutable export approval
retain the complete proof. Native receipt captures explicitly expand the details
and close them again; the production default is not a debug-information stack.

Legacy original sizing requires explicit consent to adopt the reviewed default
1280×720 landscape/black canvas. Title and canvas are one durable undoable edit.
Delete retains the canvas; Undo can restore the prior title/graph. Trim/relink
that would place title End beyond the project duration is rejected for review,
not silently clamped, moved or rippled. Titles remain in adjustment-only Compare.
Title-bearing output always uses composed preview and rendered export, not COPY.

`EditorTitleDraft` is unaccepted UI state, not another project schema. Widget
callbacks and the activity Bundle retain exact UTF-16 text, selection, pending
composing range, invalid numeric strings, focus, expected revision and pending
operation. No editor-journal/storage format is added for raw input. Input is not
saved on text change, blur, IME Done or composition completion. Active composition
blocks Review/Apply; restoring its range does not claim that keyboard-private
suggestion state survives activity recreation.

Accepted text is limited to 4,096 UTF-16 units; raw text supports 16,384. Oversized
insertion is rejected in full with a visible error, preserving prior text and
selection, never truncated with a LengthFilter. Raw text is encoded once and its
actual recovery Parcel is checked below 64 KiB. Invalid/missing-glyph/overflow
drafts remain editable. Review/Apply/Delete use stable operation identities and
revision checks; failed saves retain raw input and retry payloads. Only a durable
store result or matching already-saved operation receipt acknowledges success.
Stale drafts never rebase automatically.

API-29 lifecycle traces identified an actual focus recipient rather than a Bundle
codec failure: the outgoing Bundle and new Editable both retained composing
`0..31`, then asynchronous raw-preview attachment transferred focus from the new
title input to VideoView. `InputMethodManager.checkFocus` consequently finished
composition on that new input. View-level focus flags alone were insufficient.
The passive preview stage now blocks descendant input focus, clears constructor-
acquired native-view focus before attachment, and defers the native controller
until explicit transport. This prevents focus theft without ignoring legitimate
IME finish callbacks or substituting cached ranges for actual Editable spans.
Five identical API-29 recreation cycles passed with unchanged live-composition,
selection and raw-input assertions, no sleeps or timeout extension; the subsequent
current-generation full API-29 run also passed that recreation case.

Focused additions are `EditorTitleStateTest`, `TitleEditorWidgetsTest` and
`EditorTitleIntegrationTest`. The existing native capture selector
`EditorVisualControlsTest#captureGrantedOneClipEditor` accepts `titleTextCase`
(`static`, `rtl` or `combining`) with tagged `render-*` sources. It records actual
saved-title frames inside an off-grid project interval, title controls, full
scrollable receipts and real dropdown menus. Source hashes, saved revisions,
48dp targets and existing native-readiness checks remain enforced. The coordinator
owns serial builds, API 29/36 execution and generation-linked provenance.

Current matching application/test evidence is retained under
`app/build/reports/m3-static-titles/final/`, with **209 frozen source/build inputs**
and **126 passing host tests**. API 36 passed a **clean 123/123** selected run.
API 29's full run passed **122/123**: its sole failure was
`Render video fixture encoder timed out` during setup for
`savedTitleRoutesTheEditorOnlyToTypedRenderedExportReview`, before app behavior.
The **same unchanged case passed an isolated 1/1 retry in 20.176 seconds**.
All 123 distinct API-29 behavior cases therefore have passing coverage after the
documented retry; this is **not a clean 123/123 API-29 full-run result**. The failed
setup result and retry remain distinct evidence, not silently merged into a clean
suite claim.

Four matching native capture cases passed with saved title frames at **133333 us**
inside the exact end-exclusive project interval **[100001, 4000000)**. They cover
actual portrait/landscape application windows, light/100% and dark/200% text,
visible RTL/combining text, compact primary receipts and secondary font/layout
details. Recorded control targets meet **at least 48dp**, with no recorded clipping.
The five-cycle IME proof is retained under
`app/build/reports/m3-static-titles/intermediate/api29-ime-stage-fixed/`; rejected
earlier generations remain separate. These are bounded local-development checks,
not full-M3 completion, clean N5 requalification, physical-device/performance or
spoken-accessibility qualification. Older visual/compact-control totals below
remain tied to their own frozen APK generations.

### Compact-control dropdowns and frozen evidence

Quarter-turn rotation and named RGB backgrounds use exposed Material dropdowns
with additive IDs `editor_visual_rotation_choice` and
`editor_visual_background_choice`. These contain only already-supported fixed
choices; no custom geometry/color scope is added. An implicit legacy canvas has
**no selected ratio**, and the background field says “Original sizing” rather than
pretending Black/Landscape was chosen. Explicit user choices still submit the
existing typed candidate; programmatic binding and restored selections emit no
candidate, Apply, raw-input or compare callbacks.

The immutable media/editor baseline is archived separately under
`app/build/reports/m3-visual-editing/verified-media-editor/`. Its evidence does not
automatically qualify this later arrangement. Focused selectors for coordinator QA
are JVM `EditorTimeDisplayTest` plus `TrimRangeProjectionTest`, and Android
`EditorWidgetsTest`, `EditorVisualIntegrationTest`, `EditorRecoveryTest`,
`CommandIntegrationTest` and `CortoBrandingTest`. The existing real capture selector
also opens/inspects the actual rotation/background popup options when
`captureInspector=true`; screenshots retain non-black/native/metadata/integrity and
unclipped 48dp control checks. No frontend build/device execution is claimed.

The coordinator verified the frozen compact-control generation under
`app/build/reports/m3-friendly-controls/final/`: **104 unit tests**, **53/53 focused
Android cases on each of API 29 and API 36**, with zero failures/errors/skips, and
**five actual native capture cases passed**. The captures cover portrait and actual
landscape application windows in light/100% and dark/200% text, including the
one-decimal readouts, adaptive grids, radio choices and real dropdown popups.
Lint reports **0 errors / 69 warnings**; all **185/185 recorded source inputs**
match the frozen generation. Reported APK hash prefixes are application
`84117487C3C9` and test `BD37D6F15844`; the final evidence root owns their complete
provenance, not these abbreviated identifiers.

The minimum target contract is **at least 48dp**, not 49dp. The native Material
RangeSlider measured 126px at density 2.625, exactly 48dp, with identical full and
visible bounds. The harness uses `ceil(48 × density)` and retains the complete
rectangle, text-clipping/ellipsis, thumb-target and native-pixel assertions.
Popup visible bounds are translated from window/root coordinates into screen
coordinates before comparison; no actual clipping assertion was waived. Existing
49dp widget sizing is additional margin, not a new acceptance requirement.

Backend/media hashes remain unchanged from the separately verified **102-unit /
186-per-API** media/editor baseline. Those totals are not transferred to the
104-unit / 53-per-API UI refinement; its scope and evidence remain distinct.

### Visual evidence and remaining verification

The archived pre-refinement package passes five real-media capture cases: the
original portrait corpus in light/100% and dark/200% text, a composed portrait,
and actual 1920x1080 landscape windows in light/100% and dark/200%. Native pixels,
window orientation, source metadata/oracle, unchanged-source/model checks and
control bounds are recorded; inspector regions have no recorded reachability
failures. Portrait centering changes from -300 px to 0 px (-0.5 px at 200%).
The trim rail is primary; exact-time and coordinate entry remain secondary.
See [current artifact-linked evidence](architecture.md#staged-m3-visual-package-2026-11-02).
Full spoken TalkBack/switch review and physical performance remain unverified.

The frontend workstream does not run builds or devices. Coordinator selectors: JVM `TrimRangeProjectionTest`; instrumentation `EditorWidgetsTest`; real-media captures `EditorVisualControlsTest#captureGrantedOneClipEditor`. The screenshot harness uses a real granted corpus fixture, preserves prior journal/grants, checks source/model integrity and resolves installed resource IDs by name for baseline compatibility. Legacy capture requires native first-render information plus advancing playback, then checks non-black pixels inside the synthetic source; composed capture requires the actual bitmap/current-token receipt. Prepared clocks and black placeholders are not visual qualification.

Capture before/after compact portrait, landscape/expanded windows, both themes and 100%/200% text; review overview, preview and trim-section PNGs plus their measured configuration/centering JSON. These UI checks do not replace the independently decoded visual geometry/color/profile/recovery tests, preview/export tolerance checks, TalkBack/switch/keyboard testing, physical-device gates or existing protected-original/export qualifications.
