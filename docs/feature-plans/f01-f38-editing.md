# F01-F38: Corto editing implementation proposals

Planning baseline: 2026-10-30. These are plans, not shipped capabilities, estimates, or scope approval.
Read the [shared engineering guide](README.md), [design review](design-review.md),
[matrix](../feature-matrix.md), [current progress](../roadmap-progress.md),
[roadmap](../release-roadmap.md), [architecture](../architecture.md), and
[brand contract](../corto-design-plan.md) together.
The historical roadmap review table is stale; current N1-N5 progress supersedes it.
M1 release gates remain open: physical/provider/media qualification, broader storage/performance evidence,
rights/release review and signed-alpha approval are not satisfied by emulator results.
The frozen pre-schema-3 N5 baseline passed 20 unit tests, 77 tests per API 29/36, ten cold-process cycles,
the synthetic long-sync reference and guarded ENOSPC. The separately authorized M2 data-foundation
checkpoint is recorded in architecture; it does not waive release gates or qualify a sequence renderer.

## Shared implementation and visual contract

- Historical M1 UI/export used one source/one trim and approximate VideoView.
  Current bounded sequences, shared native SDR rendering and M3 picture/title/
  music tools have separate evidence. Primary drag trimming and one-decimal
  summaries retain secondary precision inputs; do not rebuild those features.
  `EditProject.kt`, `ProjectJson.kt`, `ProjectStore.kt`, `EditorViewModel.kt`, `ExportPlan.kt`,
  `ExportPlanner.kt`, `TrimExporter.kt`, `ExportJobs.kt` and `ExportService.kt` are the integration seam.
- A general simultaneous multitrack graph and zoomable timeline remain future
  work. The approved bounded Media3 engine, one project-clock title and source/
  one-music PCM mix already exist; their limits are not whole-feature support.
- Retain Views, stable resource IDs, `org.libreframe.app`, SAF grants, Activity Result restoration,
  integer microseconds, end-exclusive intervals and source/timeline mappings. No Compose or Room rewrite.
- Extend versioned immutable data through validated migrations and AtomicFile sync/readback guarantees.
  Preserve old/corrupt/newer files, migration copies, raw invalid input and last acknowledged draft.
  Accepted edits are durable before acknowledgement; unknown graph nodes fail closed, never disappear.
- Export remains service-owned with immutable approvals, fingerprints, durable job history,
  overlap prevention, cancellation and exact destination-cleanup diagnostics. No Activity-owned worker.
  Do not replace existing error detail with generic failure/success; keep exact affected URI where relevant.
- Existing narrow full-GOP sample copy is not arbitrary frame-accurate rendering. New edit nodes require
  preview/export parity before exposure. Unsupported effects/profiles block output before destination selection.
  No silent flattening, frame duplication sold as flow, downscaling or use of preview proxies for export.
- Originals are never overwritten/deleted. Provider access loss supports retry/relink without losing edits.
  No broad-storage, microphone, network or notification permission is added merely to enable an editor panel.
  Exception (2026-11-06, user-requested, reversible): the additive Compose Corto Studio declares `RECORD_AUDIO`
  for its explicit Record voice action only; see F36 and the [Studio README](../../studio/README.md).
- Fixed palette: Coral #FF5B3A, Sun #FFC93C, Ink #1F1A33, Cream #FFF4E6,
  Coral Deep #C2391B, muted #5A5470/#B7B1CC. Ink, never white, on coral/sun.
  Nunito headings; Nunito Sans body, controls and timecodes; 12/20/28dp shapes.
  All panels support light/dark, 48dp targets, 200% text, TalkBack and non-color state cues.
  Apply [shared design guidance](design-review.md) rather than inventing competing theme tokens.
- Coral on cream is only 2.84:1: use an ink outline/shape/label or Coral Deep for meaningful
  selection/control boundaries. Pale outline variants remain decorative; text/control targets are
  4.5:1/3:1. Respect reduced motion without changing authored export motion.
- Interaction concepts below are original Corto proposals. Any competitor-inspired analogy remains a
  proposal, not a verified competitor fact; public-source evidence belongs in the shared design review.
- AI is permanently excluded by current scope, including local models, downloads, speech captions,
  recognition, semantic editing and generative tools. No later phase reserves AI. No accounts/payments/backend.
- D = designer; FE = Android Views; ME = local media engine; DA = model/storage; QA = validation.
  Feature-ID dependencies below are directional core prerequisites; enhancements never gate their base.
  F64/F65/F68-F70/F74/F75 are cross-team contracts, not implementations owned by this document.
  Acceptance values are proposed gates, not measured performance or hardware-support claims.

## F01 - Non-destructive trim, split, reorder, duplicate, delete, replace, merge, with explicit ripple/gap semantics

### Baseline and phase
- Matrix: Partial; single-source trim metadata and reviewed full-GOP sample-copy bounds exist.
- M1 retains honest requested/effective bounds; M2 explicitly schedules sequential editing.
- The durable schema-3 source/clip/sequence foundation is implemented; see the current architecture/evidence.
- A bounded headless split/undo/redo transaction core follows that foundation.
  The approved shared renderer now supports the qualified sequential profile,
  but there is no general multi-clip timeline UI or merge command.
- The historical 2026-11-01 feasibility checkpoint left AAC and API29 paused
  preview unqualified. The [subsequent renderer-prerequisite package](../architecture.md#staged-m3-renderer-prerequisite-verification-2026-11-01)
  resolved those measured failures; do not repeat them as current blockers.
  Later visual/title/music slices retain bounded profiles and independent
  evidence, not a whole-F01 or arbitrary-format completion claim.
- The 2026-11-03 selected-segment package exposes durable selection, reviewed
  frame-grid Split and undo/redo. Record8 navigation preserves history/redo;
  journal6 retains raw proposals and stable IDs. Current acceptance/evidence
  status is in architecture; generalized trim/ripple/reorder remains separate.
### Outcome and interaction
- Assemble an intentional sequence without touching imported bytes.
- Enter from a selected clip; show Split, Duplicate, Replace and Delete in a scrollable action strip.
- Proposed Corto "cut ticket" previews before/after durations with a coral seam and ink labels.
- Deletion asks Keep gap or Close gap; reorder previews the exact resulting order before commit.
- Replace reviews source identity and duration; shorter media offers explicit trim adjustment.
### State, failure and recovery
- Model idle, provisional drag, validating, saving, saved, invalid-cut and source-missing states.
- Split at either endpoint is rejected; merge requires adjacent compatible source/time ranges.
- Failed persistence restores the prior graph but retains the proposed operation for retry.
- Recreated screens restore selection by ID, never by an obsolete list index.
### Views and access
- Timeline gestures have Move earlier/later, Split at playhead and numeric-bound alternatives.
- Announce clip position, source span, gap policy and resulting sequence duration through TalkBack.
- Keep destructive confirmation reachable with keyboard/insets and 200% text.
### Model and media
- Stable source/clip/sequence IDs and separate source/project bounds now exist in the data-foundation subset.
- Gaps are rejected in that subset; explicit gap intervals/background and ripple commands require their own reviewed policy.
- The approved split retains the left ID, allocates the right ID once and selects it; undo restores prior graph/selection. It preserves duration/downstream positions.
- Schema-4 records atomically persist graph/revision/history/cursor/selection; stale revisions fail, including after undo restores the same graph.
- History is explicitly bounded to 100 entries and 8 MiB serialized state with rejection/no pruning and an explicit reset API. Existing one-clip trim/relink become reversible transactions; multi-clip duration-changing trim remains deferred.
- Render shared sequence timestamps; retain sample copy only when the whole approved graph qualifies.
### Dependencies
- Core: F64/F65 durable graph and F69/F70 rendering contract; F68 media access.
- F03 consumes commands/selection; F01 does not depend on the complete timeline or its thumbnails.
- Enhancement: F08 transitions, F09 retiming and F02 layers remain independent additions.
### Work packages and gates
- D: cut-ticket/ripple storyboards; FE: command actions and accessible move controls.
- DA: graph migration/inverses; ME: sequence evaluator and render eligibility; QA: fixture oracle.
- Ten clips survive migration/reopen; 100 undo/redo operations reproduce the graph exactly.
- Independently decode cuts/order within one output frame; ten-minute A/V offset <=50 ms.
- API 29/36 recreation/process loss and failed-save tests preserve originals and last acknowledged edit.
- Risks/open: gap background policy, merge compatibility, renderer choice and physical-device throughput.

## F02 - Multiple visual/audio layers with overlay/PiP and visibility, mute, lock controls

The subsequent [approved combined reference](../architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference)
now permits independently timed PiP over NORMAL sequential video and one fixed
dissolve with3video decoder roles/one encoder. It retains four audio lanes and
all PNG/caption/title clocks; RemoveTransition leaves multiclip PiP intact.
This supersedes only the earlier first-profile simultaneous-dissolve exclusion,
not the remaining arbitrary-track/lock/physical/full-feature gates.

**Approved PiP-first continuation (2026-11-04; bounded delivery verified):** one
NORMAL base clip and one independently timed silent upright720p30 video
overlay, keeping the two-decoder bound and existing picture/base sound/music/
PNG/text. Simultaneous dissolve and overlay sound are not silently omitted:
they are outside this first profile.
[Actual native UI/service evidence](../architecture.md#production-pip-first-video-overlay-2026-11-04-bounded-f02)
verifies all51 frames/81,600 samples on the frozen final debug pair.

### Baseline and phase
- Matrix: Partial; three static PNG layers already support timing, geometry,
  opacity, visibility and ordering. One-base/one-silent-video PiP now has a
  separate verified slice; persistent locks and full two-visual/four-audio
  qualification remain separate.
- M4 schedules bounded two-visual/four-audio composition, not arbitrary track counts.
- More tracks and advanced compositing are post-M5 unscheduled proposals.
### Outcome and interaction
- Place an overlay/PiP while retaining clear ownership of each visual and sound.
- Enter Add layer from sequence; pick local media and review placement and source duration.
- Proposed Corto "layer ladder" pairs numbered cream cards with a miniature stacked-corner preview.
- Tap a card to select; Visibility, Mute and Lock remain distinct, labelled controls.
- Lock prevents accidental edits, not rendering; hiding is an explicit persisted export property.
### State, failure and recovery
- Distinguish selected, locked, hidden, muted, missing-source and unsupported-capacity states.
- At the profile limit explain the supported count before opening an unusable import.
- Revoked grants mark the affected layer and block dependent output without deleting nodes.
- Save failure reverts the accepted state and leaves the proposed toggle available for retry.
### Views and access
- RecyclerView track cards expose reorder actions without requiring drag gestures.
- TalkBack announces z-order, time interval, lock and independent audio/visual states.
- Large text switches the ladder to a vertical inspector; icons never carry state alone.
### Model and media
- Add stable layer IDs, z-order, source mapping, enabled/mute/lock fields and explicit clipping spans.
- Lock is editor policy; visibility/mute participate in immutable render snapshots.
- Composite normal-alpha SDR using shared preview/export evaluation and F35 audio bus.
- Atomic migrations preserve existing single-sequence projects and permission references.
### Dependencies
- Core: F01 graph, F04 placement subset, F22 normal-alpha contract and F35 bounded mixer.
- F02 supplies track membership; F35 audio arithmetic does not depend on the full F02 UI.
- Enhancement: F06 animation, F12 masks, F15 tracking and advanced F22 blend modes.
### Work packages and gates
- D: ladder/overflow states; FE: track inspector and accessible reorder/toggles.
- DA: layer schema and command transactions; ME: compositor limits; QA: overlap fixtures.
- Two visual/four audio project round-trips all flags and z-order after process death.
- Preview/export frame alignment <= one output frame, including hidden and muted layers.
- Validate API 29/36 low-memory cancellation, source relink and unchanged original hashes.
- Risks/open: simultaneous decoder budget and whether muted hidden layers release resources safely.

## F03 - Zoomable, accurate timeline with scrubbing, snapping, thumbnails, waveforms, selection, undo/redo

### Baseline and phase
- Matrix: Partial; approximate bounded VideoView seek exists, not an accurate timeline.
- M2 schedules timeline/commands; M5 budgets caches, proxies and performance qualification.
- The historical schema-4 command subset persists exact history/cursor and undo/redo.
  The selected-segment package exposes selection/frame-step/Split/undo/redo
  controls with native presentation receipts, not a zoomable timeline/cache.
  Navigation is persisted separately from content history. See current
  architecture for its verification, not inherited schema-4/N5 totals.
- M1 preview must retain its approximate label until decoded-frame evidence replaces it.
### Outcome and interaction
- Find and revise an exact edit without losing orientation in a long sequence.
- Enter editor with ruler/playhead; pinch zoom keeps the playhead's sequence time anchored.
- Proposed Corto "time loupe" lifts a cream frame/time card above the scrub thumb.
- Snapping shows a labelled sun tick and can be bypassed explicitly.
- Undo/redo descriptions name the operation; selection survives scrolling and zoom.
### State, failure and recovery
- Separate dragging, seeking, decoded-frame-ready, buffering, stale-thumbnail and cache-error states.
- Cancel stale seeks by generation ID; never display an old frame with a new exact timestamp.
- Decoder failure leaves ruler/numeric navigation available and reports source-specific diagnostics.
- Command save failure does not consume undo history or falsely enable redo.
### Views and access
- Custom View ruler provides virtual accessibility nodes for clips, markers and handles.
- Numeric Go to time, step frame and zoom buttons duplicate touch gestures.
- TalkBack traversal avoids announcing every scrub pixel; announce final settled time.
### Model and media
- Use Long microseconds and rational frame mapping, not floating-point screen pixels as storage.
- F01 owns command inverses; timeline projects current graph and command cursor.
- Thumbnail/waveform caches key source fingerprint, range and preview profile and remain disposable.
- Shared renderer reports presented timestamp; proxies never determine export quality.
### Dependencies
- Core: F01 commands/graph and F69/F70 shared renderer; F64/F65 restored editor state.
- Waveforms use F35 decoded PCM summaries but do not require a multitrack mixing UI.
- Enhancement: F39 beat markers and F06 keyframe lanes; neither blocks core navigation.
### Work packages and gates
- D: loupe/snap affordances; FE: ruler virtualization and accessible actions.
- DA: persisted command cursor/selection; ME: cancellable seeking/cache; QA: time oracle.
- Random seeks land within one output frame on declared CFR fixtures; stale results never win.
- 100 undo/redo commands restore graph exactly across reopen; caches obey an explicit byte cap.
- M5 target warm-cache p95 scrub <=250 ms on declared physical reference profile, not a guarantee.
- Risks/open: VFR display policy, waveform latency and large-project virtual-node performance.

## F04 - Crop, rotate, mirror, position, scale, alignment, fit/fill, source orientation

### Baseline and phase
- Matrix: Partial; the approved [staged-M3 visual package](../architecture.md#staged-m3-visual-package-2026-11-02) adds a reversible transform node, shared preview/export effect, Views inspector and visual relink review. Current-generation device qualification is tracked there, not inferred from this plan.
- M3 schedules manual crop/rotate/mirror/position/scale/fit/fill.
- Advanced animated transforms remain unscheduled enhancements.
### Outcome and interaction
- Frame footage deliberately while keeping reversible source geometry.
- Select clip -> Frame inspector -> adjust crop or numeric transform -> compare -> commit.
- Proposed Corto "paper window" keeps the crop interior clear and excluded source softly hatched.
- Fit/Fill preview names the consequence: bars or clipped edges, never an unexplained zoom.
- Reset returns to decoded source orientation, not a guessed landscape default.
### State, failure and recovery
- Distinguish source orientation loading, draft transform, invalid crop and accepted transform.
- Empty/negative crop and singular matrices are rejected with field-level errors.
- Source replacement invalidates dimensions and asks to review any clamped geometry.
- Back/cancel restores previous values; failed save retains draft numbers for retry.
### Views and access
- Handles have 48dp hit areas even when the visible affordance is smaller.
- Provide numeric X/Y/width/height/rotation and labelled mirror toggles.
- TalkBack announces crop extent and excluded edges; large text moves controls below preview.
### Model and media
- Normalize geometry in source coordinates; document matrix order and pixel-center convention.
- Apply source metadata orientation once before user crop and canvas positioning.
- Persist reversible values and original dimensions, not a destructive rewritten bitmap.
- Shared sampling/filtering and rounding must match preview and rendered export.
### Dependencies
- Core: F01 clip graph, F69/F70 rendering and F68 decoded orientation.
- F05 consumes the output geometry; core F04 can target the existing canvas without F05 UI.
- Enhancement: F06 animation and F17's excluded automatic reframing never gate manual framing.
### Work packages and gates
- D: paper-window/fit-fill comprehension; FE: handles plus numeric inspector.
- DA: transform schema/inverses; ME: matrix evaluation; QA: orientation/color-grid corpus.
- Test all right-angle metadata orientations, both mirrors and non-square pixels if supported.
- Grid corners match export within one output pixel at the declared resolution.
- API 29/36 process loss restores accepted crop; cancelled input never changes source bytes.
- Risks/open: arbitrary-angle resampling, coordinate precision and unsupported pixel-aspect metadata.

## F05 - Standard/custom aspect ratios and solid/image/blurred backgrounds

### Baseline and phase
- Matrix: Partial; the staged-M3 package implements atomic 16:9/1:1/9:16 canvases and named opaque solid backgrounds with matching rendered profiles. Legacy null canvas is preserved. See [current evidence and limits](../architecture.md#staged-m3-visual-package-2026-11-02).
- M3 approves common ratios and solid backgrounds only.
- Custom ratios, image and deterministic blurred backgrounds are post-M5 unscheduled.
### Outcome and interaction
- Choose a delivery canvas without accidental stretching or hidden cropping.
- Open Canvas -> ratio -> per-clip Fit/Fill review -> solid background -> confirm.
- Proposed Corto "canvas postcards" show the same frame in labelled ratio silhouettes.
- Changing ratio displays affected clips and safe-area edges before accepting.
- Unscheduled image/blur concepts stay in this plan, not as enabled or misleading UI.
### State, failure and recovery
- Track current canvas, uncommitted ratio, affected-clips review and invalid-size states.
- Reject zero/overflow dimensions and unsupported encoder profiles before output selection.
- Missing future background URI offers relink or explicit solid replacement, never silent substitution.
- Save/cancel restore the full canvas and dependent transform transaction atomically.
### Views and access
- Ratio chips include spoken names and numeric values; do not rely on rectangle shape alone.
- Solid swatches expose names and selected state; provide text/color-value alternative.
- Preview letterboxing and application chrome use different borders in both themes.
### Model and media
- Store canvas ratio separately from output profile dimensions.
- Persist background kind and color in a versioned project-level node.
- Composite solid before visual layers; render bars intentionally rather than via platform UI capture.
- Future image/blur nodes require source fingerprints, bounded decoding and defined edge sampling.
### Dependencies
- Core: F01 graph, F04 fit/fill transform primitives and F69/F70 profile validation.
- F05 sets canvas; F04 math does not depend on custom-ratio/background enhancements.
- Enhancement: F21 deterministic blur may supply later background filtering, never a base requirement.
### Work packages and gates
- D: postcard/affected-clips review; FE: canvas inspector and colour selection.
- DA: atomic canvas transaction; ME: background compositor; QA: ratio/reference-frame fixtures.
- Verify 1:1, 9:16 and 16:9 dimensions; no stretching of orientation-grid fixtures.
- Export corner pixels equal selected solid colour within declared codec tolerance.
- API 29/36 font scaling and dark-theme selection remain readable; reopen preserves canvas.
- Risks/open: supported common-ratio list, odd-dimension encoder restrictions and custom-limit policy.

## F06 - Keyframes for transforms, opacity, effects, masks, and audio; copy/delete/retime

### Baseline and phase
- Matrix: Planned; no keyframe model or editor.
- Entire feature is post-M5 unscheduled; no M3/M4 animation commitment follows from static tools.
- Property-by-property capability proof is required before any public animation control.
### Outcome and interaction
- Animate an explicit property with editable, reversible timing.
- Select property -> Add key at playhead -> edit value -> inspect interpolation -> commit.
- Proposed Corto "sun beads" places labelled key points on a narrow property ribbon.
- Copy shows destination time and affected property; retime previews collisions before save.
- Static value remains an explicit base value when the last key is removed.
### State, failure and recovery
- Model no-key, selected-key, draft-key, collision, unsupported-property and save-failed states.
- Duplicate timestamps require Replace or Cancel; never discard a key silently.
- Trimming a clip retains out-of-range keys with an explicit inactive indication.
- Failed save keeps pending key edits separate from the last durable animation.
### Views and access
- A key list with time/value fields duplicates dragging on the ribbon.
- TalkBack actions move to previous/next key and announce property, units and interpolation.
- Reduced motion disables decorative UI motion, not the user's exported animation.
### Model and media
- Stable key IDs and microsecond local clip times; define extrapolation and retime mapping.
- Serialize typed property channels, sorted keys and explicit interpolation identifiers.
- Evaluate channels identically at render timestamps in preview and export.
- Numeric ranges are property-specific; audio dB and spatial pixels must not share untyped values.
### Dependencies
- Core: F01 graph, F03 navigation and whichever static property feature is being animated.
- F04/F22/F19/F12/F35 are separate property providers, not an all-or-nothing prerequisite.
- Enhancement: F07 easing/presets consumes base channels; F06 does not depend on F07.
### Work packages and gates
- D: bead/collision storyboards; FE: property ribbon and accessible key list.
- DA: typed channels/inverses; ME: deterministic sampling; QA: sampled-value oracle.
- Round-trip copy/delete/retime with exact microseconds and stable IDs after process death.
- Test keys at zero/end, collisions, trimmed spans and 100 reversible key commands.
- Render sampled positions/alpha/audio values against numeric expectations at every boundary.
- Risks/open: local-versus-sequence retime policy and interpolation for discrete properties.

## F07 - Editable easing and original in/out/loop animation presets

### Baseline and phase
- Matrix: Planned; neither easing editor nor presets exists.
- Post-M5 unscheduled; animated-title packs are not in M3.
- Only original/licensed, deterministic property animations are eligible.
### Outcome and interaction
- Tune motion intent without hiding the keys or inserting opaque templates.
- Open selected key segment -> easing -> edit control points -> preview one cycle.
- Proposed Corto "motion postcard" pairs a miniature path with a readable speed silhouette.
- Applying a preset displays the exact property channels and duration it will create.
- Loop controls expose repeat count and final-state behavior rather than infinite hidden output.
### State, failure and recovery
- Distinguish selected segment, modified curve, preview-playing and unsupported curve.
- Reject nonfinite controls and invalid time ordering with numeric error detail.
- Conflicting existing keys require Replace channels, Copy to new item or Cancel.
- Interrupted preview restores editor playhead; it never changes the durable command.
### Views and access
- Cubic control-point fields and named easing choices complement curve dragging.
- TalkBack announces acceleration/deceleration plus actual numeric points.
- Reduced-motion UI offers a static curve/endpoint summary instead of autoplay samples.
### Model and media
- Store curve coefficients or normalized control points with versioned semantics.
- Expand original presets to inspectable F06 keys and retain provenance/version.
- Evaluate bounded loop phase using integer time; prevent accumulated floating-point drift.
- Preview and export share curve evaluation, clamping and end-state policy.
### Dependencies
- Core: F06 typed keyframes and a supported animated property such as F04.
- F03 supplies playhead navigation but requires no preset knowledge.
- Enhancement: F26 title-specific designs consume presets; base F07 never requires F26.
### Work packages and gates
- D: original motion language/postcards; FE: curve and numeric editors.
- DA: preset expansion transaction; ME: interpolation oracle; QA: loop boundary corpus.
- Verify linear, cubic and bounded-repeat values at endpoints and 25/50/75% samples.
- Changing preview FPS must not change exported key timing or final value.
- Accessibility/recreation tests retain uncommitted curves without applying them silently.
- Risks/open: licensed preset inventory, overshoot safety and loop duration/trim interactions.

## F08 - Editable transitions with source handles and short-clip behavior

**Studio expansion authorized (2026-12-07):** the user reported invisible
transition changes and explicitly requested at least10 types. The new bounded
Studio catalogue has12 styles, a fixed Apply & preview action, applied/draft
state and a replay action. For whole untrimmed sources, missing handles can
be created only through a confirmed reversible trim that discloses main-video
shortening/downstream movement; the transition then preserves that timeline.
The existing NORMAL1x/0.1..2s/source-handle/audio-hard-cut rules remain.
This specific authorization also covers15 deterministic video-style operators
and6 original color recipes, not model effects, proprietary packs or a general
unbounded stack. Current pixel/duration/native checks belong to this new
generation, not the older3-type evidence.

**Studio-specific authorization (2026-12-01):** the user requested and selected
true cross-dissolve, wipe-left and slide-left with source handles and unchanged
timeline length, including the two-video preview prerequisite. This supersedes
the one-type scheduling limit **for this Studio slice only**, not the Classic
editor or a general transition-pack roadmap. Numeric0.1..2s durations require
adjacent1x clips and adequate head/tail handles; audio retains its cut. Current
implementation/verification belongs to the
[Studio transition package](../architecture.md#studio-source-handle-transitions-2026-12-01),
not the older fixed-dissolve evidence below.

The [combined reference](../architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference)
now verifies the fixed source-handle transition together with independent PiP,
four-audio and global layers under the explicitly approved3-role budget.
Duration/audio policies below remain fixed; broader transitions are not added.

**Approved bounded development contract (2026-11-04):** the user selected one
fixed0.2s/six-frame visual dissolve centered on adjacent NORMAL-speed clips,
using three extra source-handle frames on each side. Project duration and
global overlay clocks do not change; source audio keeps its hard cut, without
an implicit fade. Insufficient handles reject without shortening the duration.
This intentionally narrows the generic editable-duration/loop proposal below.
The [production fixed-transition slice](../architecture.md#production-fixed-cross-dissolve-2026-11-04-bounded-f08)
now verifies durable command/UI/service integration on that restricted profile,
with complete existing picture/audio/global overlays and real mixed pixels.
This does not qualify editable duration, retimed graphs or the full M4 profile.

### Baseline and phase
- Matrix: Partial; stable fixed-six-frame source-handle node and reviewed native workflow.
- M4 schedules one editable cross-dissolve only.
- Wipes, graphic transitions and transition packs are post-M5 unscheduled.
### Outcome and interaction
- Join adjacent clips with a known overlap and no unexplained duration change.
- Select seam -> Cross-dissolve -> set duration -> review needed source handles.
- Proposed Corto "seam bridge" shows two source ribbons meeting under a sun duration pill.
- A before/after duration label makes sequence shortening explicit.
- Preview loops only the seam region and returns to the previous playhead on exit.
### State, failure and recovery
- Track no-transition, valid-draft, insufficient-head/tail-handle and accepted states.
- Too-short clips produce an exact maximum supported duration and a user-confirmed correction.
- Gap-separated or incompatible neighbors reject insertion; never silently close a gap.
- Replace/delete a neighbor invalidates the transition visibly and blocks inconsistent export.
### Views and access
- Provide numeric duration and labelled Previous/Next seam buttons.
- Screen readers announce clip names, overlap requirement and affected total duration.
- Handle warnings use text/icons in addition to coral; confirmation remains scrollable.
### Model and media
- Store transition ID, neighbor IDs, type/version, duration and handle allocation.
- Define source/timeline mapping across overlap before implementing the visual blend.
- Blend decoded frames and matching audio policy through the shared renderer.
- No compressed-sample concatenation or preview-only dissolve qualifies.
### Dependencies
- Core: F01 adjacency/time mapping and F22 normal-alpha primitive.
- F35 supplies explicit audio overlap policy; F02 layer UI is not required for a two-clip seam.
- Enhancement: F07 easing/custom transition designs are outside the M4 cross-dissolve.
### Work packages and gates
- D: seam bridge/short-handle explanation; FE: seam inspector and loop controls.
- DA: transition validation/migration; ME: overlap evaluator; QA: source-handle fixtures.
- Test zero/one-frame/maximum durations, short clips and seam removal with undo.
- Reference exports match blend weights and sequence duration within one output frame.
- API 29/36 missing-source and save-failure tests preserve prior valid adjacency.
- Risks/open: audio equal-power versus linear policy and handle behavior after trim.

## F09 - Constant/curved speed changes with correct timing and pitch policy

### Baseline and phase
- Matrix: Planned; no retiming or audio stretch exists.
- Previously post-M5 unscheduled, including constant speed. On 2026-11-03 the
  user reprioritized selected-segment slow/fast editing for a separate bounded
  follow-up after durable segment selection and Split. No speed implementation,
  ratio/audio/ripple/overlay-anchor policy or broader profile is implied.
- Pitch preservation requires a separately proven conventional DSP path, never a model.
- The user-approved 2026-11-03 bounded implementation policy is constant
  0.5x/1x/2x on the selected segment, gap-free downstream movement after a
  duration change, and source audio with natural pitch shift. Title/music
  keep their project-clock times; edits leaving them outside the project
  reject without silent trimming. Existing profile/resource limits remain.
  The bounded implementation now has source-qualified native speed/audio,
  actual UI/service, undo/recovery and capture evidence; see
  [architecture](../architecture.md#selected-segment-constant-speed-2026-11-03-bounded-debug-subset).
  Record9/content7 and journal7 preserve prior originals. Existing broader
  normal-renderer stereo/rotation failures remain open; no curved/arbitrary
  rates, pitch preservation or whole-feature qualification is claimed.
### Outcome and interaction
- Change pacing while understanding duration, audio pitch and frame-sampling consequences.
- Select clip -> Speed -> constant ratio or explicit curve -> compare source/output clocks.
- Proposed Corto "time accordion" shows compression/expansion without moving the source ruler.
- Audio policy is a visible choice: muted, pitch-shifted or supported pitch-preserved.
- Curve edits show resulting duration before acceptance.
### State, failure and recovery
- Distinguish invalid ratio, nonmonotone mapping, unsupported audio policy and render-ready.
- Zero/negative speed and mapping overflow are rejected; reverse belongs to F10.
- Reject unsupported stretch ranges instead of claiming quality through frame repetition.
- Relink/trim invalidates derived mapping and asks for explicit review.
### Views and access
- Numeric ratios and ordered time/speed rows duplicate curve gestures.
- TalkBack announces speed, output duration and audio policy as one summary.
- At 200% text retain separate source/output labels rather than shrinking timecodes.
### Model and media
- Store monotone source-to-output mapping with rational/integrated time evaluation.
- Microsecond boundaries and frame rounding must be defined once, not separately by player/exporter.
- Conventional resampling or stretch uses bounded windows and explicit latency compensation.
- Derived frame/PCM caches invalidate on mapping, source or policy changes.
### Dependencies
- Core: F01 graph/time map, F69/F70 rendered output and F35 audio policy interface.
- Curved editor may reuse F06 controls but constant speed must not require keyframe UI.
- Enhancement: F11 classical interpolation and F40 conventional stretch contracts; no circular gate.
### Work packages and gates
- D: accordion/clock comprehension; FE: ratios and curve inspector.
- DA: mapping validation/inverse commands; ME: scheduler/stretch; QA: clock/impulse corpus.
- Validate 0.5x/1x/2x duration and alignment within one output frame.
- Audio impulses remain aligned <=50 ms after declared latency compensation.
- Reopen/undo reproduces exact maps; low-storage cancellation cleans only owned intermediates.
- Risks/open: supported ratios, pitch-quality limits, VFR and fractional-frame accumulation.

## F10 - Reverse, freeze, still extraction with bounded-memory processing

### Baseline and phase
- Matrix: Planned; no reverse, freeze or still extraction.
- Post-M5 unscheduled; this is not part of M2 rendering acceptance.
- Each subtool requires an independent capability gate and explicit audio policy.
### Outcome and interaction
- Reuse a precise frame or reversed span without damaging source media.
- Select range -> Reverse; or pause -> Freeze duration / Save still.
- Proposed Corto "frame stamp" shows source time and output action on a perforated cream card.
- Freeze previews insertion versus replacement duration before acceptance.
- Still extraction chooses a new destination and discloses supported image encoding.
### State, failure and recovery
- States include decoding-to-frame, indexing, cached-window-ready, cancelled and storage-full.
- Frame unavailable offers retry/nearest-frame confirmation with actual timestamp, never fake precision.
- Reverse cancellation clears only owned cache windows and retains the original clip graph.
- Refused still-output cleanup reports the exact URI and does not report successful deletion.
### Views and access
- Frame-step and numeric timestamp controls supplement scrub selection.
- TalkBack names the actual decoded timestamp and freeze output duration.
- Long preparation uses meaningful progress/cancel labels, not an indefinite decorative mascot alone.
### Model and media
- Reverse maps bounded source spans and decodes GOP windows to disk-backed caches.
- Freeze stores source fingerprint/time plus duration; it is not a copied full video in memory.
- Save still uses orientation/color-aware decode and strips or documents retained metadata.
- Preview/export use the same selected frame and reverse audio mute/reverse policy.
### Dependencies
- Core: F01 time graph, F03 frame navigation and F69/F70 decoding/export.
- F64/F65 persist references and F68 protects grants; no automatic gallery write.
- Enhancement: F09 retime and F45 photo editing may consume outputs, not gate extraction.
### Work packages and gates
- D: stamp/insertion review; FE: frame actions/destination handling.
- DA: reversible nodes; ME: bounded reverse windows; QA: numbered-frame corpus.
- A 300-frame reverse exports exactly reversed visible numbering with documented audio treatment.
- Freeze duration differs by <=one output frame; still matches the reviewed oriented frame.
- Enforce configured RAM/disk caps and API 29/36 cancellation/process-loss cleanup.
- Risks/open: cache size, unsupported GOP structures, still format and color metadata.

## F11 - Genuine optical-flow slow motion and motion blur, distinct from frame duplication

### Baseline and phase
- Matrix: Planned; no flow implementation, effect, model or support evidence.
- Post-M5 unscheduled **feasibility only** for classical nonlearned optical flow.
- No neural model, inference SDK, hardware acceleration or supported-device promise is authorized.
### Outcome and interaction
- Evaluate whether conventional motion estimation can produce honest interpolated motion.
- Proposal: a lab-only Slow motion study compares original, repeated frames and classical flow.
- Corto "motion proof strip" labels each synthesized timestamp and confidence/artifact regions.
- Motion blur is a separately labelled integration experiment, not evidence that flow succeeded.
- No user-facing quality claim until objective/corpus and device feasibility gates pass.
### State, failure and recovery
- Separate analysis pending, bounded analysis, low-confidence, occlusion and unsupported-resource states.
- Artifacts permit explicit disable/cancel; never silently swap to duplication while retaining Flow label.
- Resource refusal leaves conventional F09 sampling intact and explains the failed limit.
- Stale analyses invalidate on crop, source, retime or resolution change.
### Views and access
- Side-by-side labelled proof frames have a static accessible description and numeric timestamps.
- Confidence uses textual categories; reduced motion avoids auto-looping the comparison.
- Do not imply special hardware availability through an enabled acceleration toggle.
### Model and media
- Prototype nonlearned pyramidal/block/gradient flow and bounded temporal windows only.
- Store algorithm/version, parameters and source fingerprints; caches remain disposable.
- Occlusion policy, edge treatment and deterministic output require documented evaluation.
- Export must reuse approved algorithm semantics; frame duplication is a different named path.
### Dependencies
- Core: F09 time mapping and F69/F70 frame access/resource budgets.
- F03 can host comparison UI; F06/AI features are not prerequisites.
- Enhancement: F21 motion-style effects may consume validated output, never certify feasibility.
### Work packages and gates
- D: honest comparison labels; FE: internal comparison controls.
- ME: classical algorithm/CPU profiling; DA: cache/provenance; QA: occlusion/motion corpus.
- Prove synthesized samples differ from repeated frames on known translation ground truth.
- Report endpoint error, occlusion artifacts, wall time, peak RAM and thermal data on real devices.
- A failed feasibility gate means no shipping plan; preserve cancel/cleanup and offline operation.
- Risks/open: acceptable artifacts, deterministic performance and whether any viable profile exists.

## F12 - Animated shape/linear masks, feathering, inversion, compositing

### Baseline and phase
- Matrix: Planned; no mask node, rasterizer or editor.
- Static and animated masks are post-M5 unscheduled.
- Manual geometric masking is eligible; subject segmentation remains excluded under F14.
### Outcome and interaction
- Reveal a deliberate region using editable geometry rather than automatic subject understanding.
- Select layer -> Mask -> rectangle/ellipse/linear region -> feather/invert -> compare.
- Proposed Corto "cut-paper stencil" overlays a cream outline with numbered editable points.
- Feather preview shows inner/outer extents and actual canvas units.
- Add animation only after static preview/export mask parity is demonstrated.
### State, failure and recovery
- Model empty mask, valid shape, draft handle, invalid geometry and out-of-bounds states.
- Self-intersection/unsupported shapes reject explicitly rather than rasterizing unpredictably.
- Invert applies to the defined layer bounds; missing sources retain mask geometry.
- Save failure preserves uncommitted handles and last durable mask separately.
### Views and access
- Geometry list exposes coordinates and numeric feather width.
- TalkBack announces shape, inversion, feather and target layer; handles have labelled actions.
- Outlines remain visible in both themes with non-color selected-point markers.
### Model and media
- Store normalized layer-local mask geometry, fill rule and feather semantics.
- Define alpha multiplication and feather kernel before choosing implementation.
- F06 channels animate typed mask parameters, never an opaque preview bitmap.
- Render at output resolution with matching normalized geometry and bounded scratch textures.
### Dependencies
- Core: F04 coordinates and F22 compositor primitive with F01 node persistence.
- F02 supplies a selectable layer; base geometry can target a single clip before layer UI.
- Enhancement: F06 animation is not needed for a static stencil.
### Work packages and gates
- D: stencil/feather visualization; FE: handles and numeric geometry.
- DA: mask schema/validation; ME: raster/alpha evaluation; QA: analytical alpha fixtures.
- Test inverted/noninverted edges and feather widths at multiple export resolutions.
- Preview/export alpha edges differ by <=one output pixel under the declared kernel.
- API 29/36 failed save/recreation restores mask; no auto-cutout control is introduced.
- Risks/open: feather definition, mask-space after crop and future polygon support.

## F13 - Chroma key with picking, threshold, spill control, edge refinement

### Baseline and phase
- Matrix: Planned; no chroma-key processor or picking tool.
- Post-M5 unscheduled deterministic color-key proposal.
- Color similarity is not subject recognition; no model-based matting is allowed.
### Outcome and interaction
- Remove a selected background color while keeping thresholds understandable.
- Open Key -> pick pixel or enter color -> threshold -> softness -> spill compare.
- Proposed Corto "key swatch dock" pins sampled color beside original/alpha/output views.
- Picker magnifier displays the actual decoded pixel and sample coordinates.
- Spill controls disclose affected channels and never masquerade as learned edge repair.
### State, failure and recovery
- Track awaiting-frame, sampled, draft-key, clipped-color and unsupported-color-space states.
- No decoded frame disables picking with Retry, not a default green key.
- Excessive threshold warning offers compare/reset without blocking intentional artistic choices.
- Source relink retains settings but invalidates sampled provenance and requests review.
### Views and access
- Numeric color values and threshold/softness/spill fields replace precision-only gestures.
- TalkBack announces key color and alpha-view mode; checkerboard is not the sole transparency cue.
- Magnifier stays clear of controls/insets at 200% text.
### Model and media
- Store key color, working space, distance function and deterministic parameter ranges.
- Evaluate color distance, alpha softness and despill in a specified order.
- Define premultiplied-alpha handling with F22 to avoid dark/green halos.
- The same color conversion and shader/math path must drive export, not UI screenshot effects.
### Dependencies
- Core: F22 alpha math, F04 coordinates and F69/F70 decoded-color contract.
- F02 provides practical background layers but is not required for alpha-debug fixtures.
- Enhancement: F12 manual masks refine key regions; keying does not depend on masks.
### Work packages and gates
- D: swatch/alpha modes; FE: picker and accessible numeric key inspector.
- DA: key schema/commands; ME: deterministic key/spill processor; QA: color-edge corpus.
- Known key swatches produce expected alpha/softness; near-color foreground preserves documented limits.
- Decode export over bright/dark backgrounds and measure halo edges against reference tolerances.
- Missing-frame/save/cancel tests preserve source and prior accepted key.
- Risks/open: color-distance space, compressed spill artifacts and SDR-only eligibility.

## F14 - Temporally consistent subject segmentation, cutout, replacement, correction

### Boundary review only
- Matrix: Excluded; subject-segmentation AI has no implementation, model, service or evidence.
- Current product scope permanently excludes this capability, including offline/on-device variants.
- No phase, implementation package, model spike, download or later-release reservation is proposed.
- Temporal subject identity/matting must not be relabelled as a generic background tool.
### Allowed alternative
- F12 manual geometric masks and F13 deterministic chroma key may support deliberate compositing.
- Both remain separately unscheduled; their availability is not asserted by this boundary review.
- A user may manually choose geometry/color; software must not infer a subject or semantic region.
- F04/F05 manual framing does not authorize cutout or replacement analysis.
### UI and data guard
- No Auto cutout, Subject isolate or background-replacement recognition entry point.
- Do not add segmentation nodes, model URIs, face/subject IDs, inference SDKs or hidden services.
- Existing drafts and original media remain untouched when rejecting an excluded operation.
- Explain the scope boundary and link only to available manual tools; never show a fake result.
### Enforceable review gates
- Dependency/manifest checks reject model/inference/download/network additions for this workflow.
- UI tests assert no excluded action in menus, accessibility actions or deep links.
- Schema tests reject unsupported segmentation nodes without dropping other saved data.
- QA verifies offline execution of alternatives cannot initiate model loading or recognition.
- Ownership: D reviews truthful labels; FE/DA guard entry/schema; ME reviews dependency boundary.
- Open decision: none authorizes implementation; future scope discussion cannot silently reverse exclusion.

## F15 - Motion/object tracking, attachable graphics, loss indication and correction

### Baseline and phase
- Matrix: Planned; no tracker or motion-attachment model.
- Post-M5 unscheduled conventional nonlearned tracking only.
- No recognition, learned detector, biometric profile or implicit object identity is permitted.
### Outcome and interaction
- Follow a user-selected textured region and correct drift explicitly.
- Select region -> choose bounded range -> Track -> review confidence -> attach an existing graphic.
- Proposed Corto "breadcrumb trail" marks accepted positions with gaps at lost frames.
- Manual correction pins a timestamp/position and offers retrack from that anchor only.
- Attached graphic remains editable; analysis does not silently move the base clip.
### State, failure and recovery
- States: selected region, analyzing, tracked, low confidence, lost, corrected and stale.
- Loss stops or holds according to a reviewed explicit policy; never invent continued certainty.
- Occlusion/re-entry requires manual reacquisition, not identity recognition.
- Cancellation preserves accepted anchors and removes only owned analysis intermediates.
### Views and access
- Numeric region bounds and timestamped position list duplicate target/trajectory gestures.
- TalkBack announces lost intervals and correction actions rather than reading a moving marker continuously.
- Confidence uses labels and line patterns; decorative tracking loops respect reduced motion.
### Model and media
- Evaluate classical correlation/feature/optical-flow tracking on user-selected pixels.
- Store track samples, source fingerprint, algorithm/version and manual correction anchors.
- Attachment uses explicit transform composition and source-to-timeline time mapping.
- Preview/export consume reviewed trajectory data; no export-time undisclosed retracking.
### Dependencies
- Core: F04 coordinates, F01 timing and F69/F70 bounded analysis.
- F27/F25 provide attachable graphics/text independently; a debug region can validate tracking first.
- Enhancement: F06 editable trajectory channels; F11 flow is optional, not a required tracker.
### Work packages and gates
- D: breadcrumb/loss explanation; FE: ROI/correction inspector.
- ME: nonlearned tracker/profiling; DA: trajectories/invalidation; QA: occlusion corpus.
- Synthetic translation follows within a declared pixel tolerance and flags designed occlusions.
- Corrected spans round-trip after reopen; exported attachment matches stored trajectory within one pixel.
- API 29/36 cancellation/storage limits pass without model assets or network permission.
- Risks/open: viable algorithm/profile, confidence calibration and lost-frame hold behavior.

## F16 - Stabilization with crop and quality controls

### Baseline and phase
- Matrix: Planned; no stabilizer, motion analysis or crop budget.
- Post-M5 unscheduled deterministic stabilization proposal.
- No learned motion estimation, subject tracking or hardware-support claim is included.
### Outcome and interaction
- Reduce camera shake while seeing the tradeoff in field of view.
- Select clip -> Analyze shake -> strength/crop budget -> compare -> accept.
- Proposed Corto "steady window" overlays original frame edges around the stabilized safe rectangle.
- Strength changes update predicted crop and invalid-border warnings before rendering.
- User can disable stabilization without losing the underlying manual frame transform.
### State, failure and recovery
- States: analysis-needed, analyzing, solved, excessive-motion, insufficient-crop and stale.
- Low-feature or rolling-shutter failures offer disable/manual F04 framing, not a fake steady result.
- Analysis cancellation leaves the prior accepted solution active.
- Relink/trim/speed changes invalidate only affected solution/cache ranges.
### Views and access
- Numeric crop percentage and strength controls supplement comparison gestures.
- TalkBack announces lost field of view and insufficient-crop intervals.
- A static before/after comparison is available under reduced motion.
### Model and media
- Estimate conventional frame motion and smooth an explicitly defined camera path.
- Store source fingerprint, algorithm/version, transforms and reviewed crop parameters.
- Compose stabilization and user F04 transforms in a fixed documented order.
- Preview/export evaluate identical sampled transforms and border handling.
### Dependencies
- Core: F04 transform math, F01 source mapping and F69/F70 analysis/render.
- F15 tracking UI and F11 interpolation are not prerequisites for camera-motion estimation.
- Enhancement: F06 manual correction points can follow a validated static solution.
### Work packages and gates
- D: steady-window tradeoffs; FE: analysis/compare/crop inspector.
- ME: estimator/smoother/resource limits; DA: solution provenance; QA: shake fixtures.
- Synthetic known translations reduce path variance by a declared target without revealing invalid borders.
- Export/reference corners differ <=one pixel; deliberate pans retain documented behavior.
- Bound RAM/disk; test interrupted analysis, process loss and unchanged source hashes on API 29/36.
- Risks/open: rolling shutter limitations, crop limit and whether acceptable real-device performance exists.

## F17 - Subject-aware aspect-ratio reframing with editable decisions

### Boundary review only
- Matrix: Excluded; subject-aware analysis has no implementation or evidence.
- No AI subject recognition, on-device model or automatic reframing is in any phase.
- No implementation, scheduling or analysis experiment is proposed for this excluded capability.
- "Smart crop" cannot be used to smuggle subject detection into manual canvas controls.
### Allowed alternative
- F04 manual position/scale/crop and F05 approved common-ratio/solid-canvas subset.
- A user reviews each framing decision; no inferred subject trajectory or saliency map is created.
- Future F06 manual keyframes remain unscheduled and do not authorize automatic subject following.
- Preserve the source aspect/orientation and expose fit/fill consequences honestly.
### UI and data guard
- Do not expose Auto reframe, Keep person centered or subject-lock actions.
- Do not persist semantic labels, identity IDs, saliency maps or automatic reframing decisions.
- Rejected unsupported nodes retain project recovery paths and never overwrite originals.
- Manual ratio changes must not trigger analysis jobs or hidden model acquisition.
### Enforceable review gates
- UI/deep-link/accessibility tests assert excluded actions are absent.
- Dependency checks reject subject detection, inference SDKs and model downloads.
- Manual transform tests assert deterministic output from explicit user numbers alone.
- Schema validation rejects unknown automatic-reframe nodes without silent conversion.
- Ownership: D/FE check names and affordances; DA/ME guard schema and pipeline; QA proves boundary.
- Open decision: manual composition quality remains a design question, not permission for recognition.

## F18 - Adjustable original/licensed filters and user presets

The user-authorized 2026-12-07 creative package adds six original color
recipes, retaining existing IDs/resolved values and independent look strength.
See [current catalogue and evidence](../roadmap-progress.md#creative-expansion-under-verification-2026-12-07).
This does not implement local user-preset management or authorize copied
branded looks.

### Baseline and phase
- Matrix: Planned; no filter assets, processor or preset storage.
- Post-M5 unscheduled; M3 basic adjustments do not imply a filter catalogue.
- Original/licensed deterministic recipes only; no inferred looks or model downloads.
### Outcome and interaction
- Apply a known adjustable look and save its editable parameters.
- Open Looks -> original recipe -> strength -> compare -> Save personal preset.
- Proposed Corto "recipe receipts" show exposure/curve ingredients rather than opaque marketing names.
- Strength starts from a neutral reference and always offers reset.
- User presets remain local and require no account or shared marketplace.
### State, failure and recovery
- Distinguish catalogue-empty, preview-loading, unsupported-recipe, modified and saved states.
- Missing/unknown recipe versions retain draft data and block application/export explicitly.
- Name conflicts offer rename/replace confirmation, never overwrite a preset silently.
- Failed preset save does not claim the project edit was lost or vice versa.
### Views and access
- Recipe cards carry text names, strength values and selected state, not thumbnail-only choices.
- TalkBack can read ingredients and activate compare/reset.
- 200% text shows fewer cards per row rather than clipping recipe names.
### Model and media
- Define versioned immutable recipes from supported F19/F20 operations and blend strength.
- Persist resolved parameters/provenance so catalogue changes cannot change old exports.
- Use one deterministic working-space/order contract for preview and export.
- Keep catalogue licensing metadata separate from user-authored preset values.
### Dependencies
- Core: F19 adjustment primitive, F01 graph and F69/F70 color pipeline.
- F20 advanced operators are required only by recipes that explicitly use them.
- Enhancement: F06 animated strength and F21 effect stacks do not gate basic recipes.
### Work packages and gates
- D: original names/receipt design; FE: catalogue/strength/preset management.
- DA: preset versioning/conflicts; ME: recipe evaluator; QA: reference color patches.
- At strength zero output is neutral within declared codec tolerance; one matches the reference recipe.
- Save/reopen/rename preserves resolved values even after recipe-catalogue updates.
- API 29/36 offline/no-network and asset-license gates pass before distribution.
- Risks/open: recipe inventory rights, color consistency and catalogue-version migration policy.

## F19 - Exposure through vignette adjustments, reset and compare

### Baseline and phase
- Matrix: Partial; the staged-M3 package implements exposure/contrast/saturation in linear BT.709, reset and ephemeral adjustment Compare, atomic commands and shared preview/export evaluation. See [current patch/device qualification](../architecture.md#staged-m3-visual-package-2026-11-02).
- M3 approves exposure, contrast and saturation with reset/compare only.
- Temperature/tint/highlights/shadows/vignette and remaining controls are post-M5 unscheduled.
### Outcome and interaction
- Make deliberate basic corrections without promising unsupported grading.
- Select clip -> Adjust -> supported property -> numeric/slider change -> compare -> accept.
- Proposed Corto "three-dial strip" pairs each M3 control with a neutral-center tick and live value.
- Compare is press-and-hold or persistent accessible toggle, clearly labelled Original/Adjusted.
- Reset current control and Reset supported adjustments are separate confirmed actions.
### State, failure and recovery
- States: neutral, draft-adjusted, accepted, out-of-range and unsupported-color-source.
- Reject NaN/overflow and unknown parameters before evaluation.
- Decoder/color-space mismatch gives a specific unsupported-source message, not random approximate grading.
- Save failure keeps draft values; compare never modifies the saved graph.
### Views and access
- Sliders expose units, min/max/current and fine increment accessibility actions.
- Numeric fields permit precise correction and preserve incomplete text across recreation.
- Labels remain readable independently from patch colors in both themes.
### Model and media
- Store typed deterministic operations with explicit order and neutral values.
- Specify linear/nonlinear working space, range conversion and clipping policy during engine spike.
- Apply matching math in preview/export; screenshots of preview controls are not output effects.
- Store parameters, not destructively processed source media.
### Dependencies
- Core: F01 graph, F69/F70 color/render contract and F68 source metadata.
- F18 filters and F20 grading consume primitives but are not M3 prerequisites.
- Enhancement: F06 animated adjustments and advanced F19 controls remain unscheduled.
### Work packages and gates
- D: dial/compare behavior; FE: bounded numeric and slider inspector.
- DA: parameter schema/inverses; ME: basic color pipeline; QA: generated color ramps.
- Neutral settings preserve reference pixels within codec tolerance; extremes match documented clamps.
- Preview/export patch deltas meet an engine-defined tolerance recorded before implementation approval.
- API 29/36 200% text, TalkBack, recreation and last-valid-draft tests pass.
- Risks/open: color working space, numeric ranges and supported SDR input precision.

## F20 - HSL, curves, LUT import, scopes and documented color behavior

### Baseline and phase
- Matrix: Planned; no advanced grading, LUT parser or scopes.
- Post-M5 unscheduled; no HDR/wide-color support is inferred.
- Each operator and imported format needs bounded deterministic parsing and licensing review.
### Outcome and interaction
- Grade with inspectable color math and understand limitations of the output profile.
- Open Grade -> HSL/Curves or local LUT -> validate -> adjust -> inspect scopes -> commit.
- Proposed Corto "color workbench" pairs a cream recipe rail with an ink scope drawer.
- Imported LUT review shows size, domain, interpolation and unsupported directives before use.
- Scope labels disclose SDR range and whether they reflect pre- or post-adjustment frames.
### State, failure and recovery
- States: grading-draft, parsing, invalid-LUT, unsupported-domain, scopes-stale and saved.
- Invalid/oversized tables fail with line/directive diagnostics; no partial LUT application.
- Missing LUT media offers relink or explicit remove; never silently substitute neutral.
- Scope refresh cancellation never changes the accepted grade.
### Views and access
- Numeric HSL rows and ordered curve points supplement color wheels and graph gestures.
- TalkBack exposes point coordinates and channel names; scopes have textual clipping summaries.
- Scope colors are reinforced by line labels/patterns and large-text layouts remain scrollable.
### Model and media
- Persist working-space/version, operation order, curve points and LUT fingerprint/metadata.
- Specify interpolation, out-of-domain behavior, alpha handling and integer/float conversion.
- Scope analysis is bounded/downsampled and explicitly separate from full-resolution export evaluation.
- Export must resolve the approved LUT content and reject stale/unsupported representations.
### Dependencies
- Core: F19 color contract, F01 graph and F69/F70 rendering.
- F68 SAF access supports LUT documents without broad-storage permissions.
- Enhancement: F18 reusable recipes/F06 animation consume grading; they do not gate it.
### Work packages and gates
- D: workbench and LUT diagnostics; FE: points/HSL/import/scope drawer.
- DA: grade schema/provenance; ME: parser/evaluator/scopes; QA: reference ramps/tables.
- Identity LUT/curves preserve neutral; known tables match a CPU oracle within defined channel tolerance.
- Fuzz malformed/huge LUTs; enforce entry/byte caps and retain originals on parse failure.
- API 29/36 offline save/relink/process-death tests and preview/export color comparisons pass.
- Risks/open: supported LUT formats, SDR range convention and portable GPU precision.

## F21 - Original blur/glow/glitch/film/distortion/lighting effects and stacks

The user-authorized 2026-12-07 creative package implements one versioned,
bounded video-style pass per clip, shared by preview/export, with 15 styles
and independent strength. Procedural styles use project time and a stable
clip seed. Multi-panel styles repeat one source; focus blur is fixed-region.
See [current catalogue and evidence](../roadmap-progress.md#creative-expansion-under-verification-2026-12-07).
Arbitrary stacks, reordering, keyframes and learned effects are not included.

### Baseline and phase
- Matrix: Planned; no effects engine, catalogue or presets.
- Post-M5 unscheduled deterministic/original effects only.
- An effects catalogue is not implied by M3 basic correction or M4 alpha compositing.
### Outcome and interaction
- Build a readable effect stack with reversible order and bounded cost.
- Select clip -> Effects -> add supported effect -> tune -> reorder/bypass -> compare.
- Proposed Corto "recipe stack" displays numbered effect tiles with cost and bypass labels.
- Add review states whether an effect changes geometry, alpha or only color.
- Original parameterized looks avoid copied branded effects or unlicensed film textures.
### State, failure and recovery
- Model empty stack, valid effect, unsupported parameter, resource-limit and bypassed states.
- Unsupported stack depth/cost is rejected before acceptance with the limiting operation named.
- Unknown effect versions remain recoverable data, not silently omitted output.
- Render failure identifies the effect and offers explicit removal/disable, not hidden fallback.
### Views and access
- Accessible Move up/down and Bypass buttons duplicate drag reorder.
- Numeric parameters expose actual units; animated previews can be paused.
- TalkBack names stack order and export-affecting bypass state.
### Model and media
- Version each effect type, parameter schema, order and random seed if procedural.
- Bound intermediate textures and cache by source/stack/profile fingerprint.
- Deterministic time-dependent effects evaluate from project timestamp, not wall-clock randomness.
- Preview/export share evaluator/order; lower preview resolution must not alter effect timing.
### Dependencies
- Core: F19 color pipeline, F01 graph and F69/F70 render/resource contract.
- Geometry-changing effects also require F04 coordinate rules; alpha effects use F22 math.
- Enhancement: F06 parameter animation and F18 reusable recipes are not base requirements.
### Work packages and gates
- D: original catalogue/stack; FE: effect inspector and accessible reorder.
- DA: versioned nodes/seeds; ME: bounded evaluator; QA: time/color/geometry fixtures.
- Repeated exports of procedural fixtures match deterministic decoded reference within codec tolerance.
- Stack reorder/bypass/undo survive reopen and produce documented noncommutative results.
- Test texture-budget rejection, cancellation and API 29/36 resource release.
- Risks/open: first viable effect set, texture budgets, licensing and device shader consistency.

## F22 - Opacity and documented blend modes with correct alpha/color-space math

### Baseline and phase
- Matrix: Planned; no compositor or blend-mode implementation.
- M4 schedules normal alpha only; other modes are post-M5 unscheduled.
- Do not label normal-alpha readiness as complete F22 verification.
### Outcome and interaction
- Adjust transparency predictably over any background.
- Select visual node -> Opacity -> numeric value/slider -> compare against background.
- Proposed Corto "alpha window" pairs a transparency percentage with bright/dark test swatches.
- M4 shows only Normal, not disabled menus implying a hidden blend catalogue.
- Future advanced modes require per-mode formulas and supported-space documentation.
### State, failure and recovery
- States: opaque, draft-opacity, transparent, accepted and unsupported-mode.
- Reject nonfinite/out-of-range alpha; zero-alpha nodes remain editable/selectable.
- Missing background is distinct from transparency; never imply missing media is valid empty output.
- Save failure restores prior alpha while retaining entered value for retry.
### Views and access
- Numeric percent and fine-step accessibility actions supplement slider gestures.
- Selection outlines remain visible at zero opacity; TalkBack announces percentage and mode.
- Checkerboard has a text transparency label; no state relies solely on swatches.
### Model and media
- Store normalized opacity and mode/version; specify straight versus premultiplied alpha boundaries.
- Define normal compositing in the chosen working space, including transparent RGB policy.
- Implement compositor as reusable primitive independent from layer-management UI.
- Preview/export share blend order and conversion; validate codec output against flattened reference.
### Dependencies
- Core: F01 graph and F69/F70 working-space/render contract.
- F02 consumes the compositor; F22 primitive does not require full F02 UI, avoiding a cycle.
- Enhancement: F06 animated alpha and advanced modes are not M4 prerequisites.
### Work packages and gates
- D: alpha-window inspector; FE: numeric opacity and zero-alpha selection.
- DA: alpha schema/inverses; ME: normal-alpha primitive; QA: analytic RGBA fixtures.
- Check alpha 0/0.5/1 over light/dark/color backgrounds against a CPU formula oracle.
- Preview/export edge pixels meet agreed tolerance without dark fringes or double premultiplication.
- Reopen/recreation/undo preserve exact alpha; unsupported modes block output explicitly.
- Risks/open: linear-versus-encoded compositing choice and surface alpha interoperability.

## F23 - Distinct denoise, enhancement, upscaling, deblur, relight, flicker reduction

### Baseline and phase
- Matrix: Planned, non-AI candidates only; no processor or evidence.
- Deterministic experiments are post-M5 **unscheduled**, not an M5 quality promise.
- Learned denoise/upscale/relight/restoration remains permanently excluded.
### Outcome and interaction
- Evaluate narrowly named conventional corrections without claiming reconstructed detail.
- Proposal: select a deterministic operation -> inspect limitation -> compare crop -> apply only if proven.
- Corto "evidence loupe" shows original/output patches at equal scale and actual processing dimensions.
- Conventional resize must say Resample, not AI upscale or recovered-detail enhancement.
- Each operation has independent feasibility/quality approval; a vague Enhance button is not acceptable.
### State, failure and recovery
- Track unsupported-operation, analysis-required, provisional parameters, artifacts and accepted state.
- Low-light/motion artifact warnings name observed limitations rather than promising repair.
- Cancel preserves prior graph; unsupported resources reject explicitly without lower-quality substitution.
- Stale analysis/cache invalidates on source, crop, timing or operator change.
### Views and access
- Named parameter fields, static comparison and textual limitations accompany visual patches.
- TalkBack distinguishes resampling from detail recovery and states output size.
- Reduced motion disables blinking comparisons; 200% text retains full warning copy.
### Model and media
- Candidate operators: spatial/temporal conventional filters, explicit interpolation and periodic gain correction.
- Store deterministic algorithm/version, kernel/window, parameters and provenance.
- Temporal windows remain bounded; preview/export use identical timestamp/edge policies.
- No dependency or serialized node may reference learned weights, inference or semantic relighting.
### Dependencies
- Core: F19 color contract, F01 timing and F69/F70 resource/render proof.
- F20 analysis/scopes can aid comparison but do not gate a basic deterministic experiment.
- Enhancement: F06 adjustable strength only after a viable static operator exists.
### Work packages and gates
- D: honest operation names/loupe; FE: comparison and parameter panel.
- ME: per-operator feasibility; DA: versioned provenance; QA: noise/motion/flicker corpus.
- Report per-operator noise/detail/artifact metrics and measured device time/RAM, not one quality score.
- Verify neutral/no-op and deterministic repeated output; reject oversized temporal windows.
- Audit dependencies/assets/manifests for any model/service; failed feasibility means no shipping plan.
- Risks/open: which, if any, conventional operators meet useful quality without unacceptable artifacts.

## F24 - Reversible portrait adjustments and tracked reshaping without identity profiles

### Baseline and phase
- Matrix: Planned, manual candidates only; no portrait tools or biometric storage.
- Manual deterministic work is post-M5 **unscheduled**; no portrait milestone exists.
- Face detection, learned reshaping/beautification, identity profiling and biometric tracking are excluded.
### Outcome and interaction
- Consider user-placed reversible local geometry/color edits without interpreting a person's identity.
- Proposal: user draws region/control mesh -> edits explicit strength -> compares -> accepts.
- Corto "manual mesh card" exposes every control point; nothing is auto-located on a face.
- No beauty score, age/gender inference or automatic before/after judgment is permitted.
- Any temporal following is explicit conventional F15 user-region tracking, never face recognition.
### State, failure and recovery
- States: no-manual-region, editing-mesh, foldover-invalid, tracked-lost and accepted.
- Reject singular/folded meshes; loss requires manual correction or disabling temporal following.
- Back/cancel restores previous geometry; failed saves retain user-created mesh draft.
- Relink invalidates dimensions/analysis and asks for review without storing identity descriptors.
### Views and access
- Numeric control-point list complements touch handles and supports fine adjustment.
- TalkBack names generic point/region indices, not inferred facial anatomy.
- Static compare and clear reset support reduced motion and nonjudgmental UX.
### Model and media
- Persist explicit manual mesh/region, strength and optional conventional trajectory.
- Store no face embeddings, person IDs, demographic fields or hidden detection outputs.
- Define deterministic warp sampling, border policy and transform order.
- Preview/export share mesh evaluation; originals remain referenced unchanged.
### Dependencies
- Core: F04 coordinates and F69/F70 warp feasibility plus F01 persistence.
- F15 is core only for a separately approved tracked variant, not manual static edits.
- Enhancement: F06 manual parameter animation; no dependency on excluded F14/F17.
### Work packages and gates
- D: neutral manual-edit language; FE: point list/mesh inspector.
- ME: bounded deterministic warp; DA: nonbiometric schema; QA: geometry/boundary tests.
- Neutral mesh is identity; known control moves match reference grid within one output pixel.
- Validate foldover rejection, reset/reopen and conventional lost-track correction.
- Dependency/schema/permission tests prove no detection/model/identity collection path.
- Risks/open: whether this niche manual tool is useful enough to propose at all; no scheduling implied.

## F25 - Rich text, imported/licensed fonts, Unicode/RTL, fallback, styling

### Baseline and phase
- Matrix: Partial; the [bounded M3 static-title package](../architecture.md#staged-m3-static-manual-titles-2026-11-02) adds one timed project-clock title, native shared shaping/composition, basic system-font controls and atomic recovery. Current verification is tracked there, not inferred from source presence.
- M3 schedules manual timed text, basic styling/alignment and system-font fallback with Unicode/RTL.
- Imported font library and advanced rich text are post-M5 unscheduled.
### Outcome and interaction
- Place user-authored readable titles with predictable font fallback and export.
- Add Text -> type -> set interval/alignment/basic style -> position -> compare -> commit.
- Proposed Corto "type card" shows a safe-area rectangle and a font-fallback receipt.
- Text entry never generates copy; typing and paste/import are user initiated.
- Mixed-script preview identifies fallback without replacing unsupported characters silently.
### State, failure and recovery
- States: editing-text, composing-IME, fallback-used, overflow, invalid-timing and saved.
- Preserve raw composing text on recreation without committing partial IME input unexpectedly.
- Missing glyphs produce a truthful warning; do not export empty boxes without review.
- Save failure retains text and selection while last durable title remains available.
### Views and access
- Multiline EditText preserves Unicode/BiDi; explicit logical reading order in controls.
- App chrome uses Nunito/Nunito Sans while rendered title fonts follow the selected supported family.
- Numeric timing/position/style controls work at 200% text with TalkBack.
### Model and media
- Store text, spans/style, locale/direction policy, font descriptor, fallback and timed geometry.
- Use a shared deterministic shaping/layout path for both preview and exported glyphs.
- Resolve system fonts on the declared device profile; avoid claiming cross-device identical fallback.
- Future imported fonts need SAF validation, rights/provenance and bounded parsing.
### Dependencies
- Core: F01 timed graph, F04 geometry and F69/F70 text-render contract.
- F05 safe-area/canvas geometry supports layout but custom backgrounds are not required.
- Enhancement: F26 animation/F28 caption semantics/F06 keys; none gates static M3 titles.
### Work packages and gates
- D: type card/overflow/fallback; FE: editor and accessible style controls.
- DA: text/span schema; ME: shaping/rasterization; QA: Unicode/RTL corpus.
- Test Arabic/Hebrew, combining marks, emoji sequences, CJK and mixed numbers without text corruption.
- Preview/export baselines/bounds match within one output pixel on declared font profile.
- Reopen/recreation/IME/save-failure tests preserve exact text and originals.
- Risks/open: font reproducibility, color emoji export support and long-text wrapping limits.

## F26 - Animated titles and original editable presets

### Baseline and phase
- Matrix: Planned; no title presets or animation renderer.
- Post-M5 unscheduled; M3 text does not include animated-title packs.
- Original deterministic editable recipes only, with font/asset rights recorded.
### Outcome and interaction
- Animate manually written titles without trapping content in a flattened template.
- Select title -> Motion -> original recipe -> duration -> inspect generated keys -> accept.
- Proposed Corto "title cue card" displays entrance/hold/exit as labelled timing bands.
- Changing text reruns layout explicitly while preserving user-reviewed animation anchors.
- Preset application lists affected properties and key replacements.
### State, failure and recovery
- States: static, preset-preview, key-conflict, text-reflow-needed and accepted.
- Short title intervals reject impossible entrance/exit durations with exact supported maxima.
- Missing fonts block or request explicit fallback review rather than silently changing layout.
- Cancellation restores original text/keys as a single transaction.
### Views and access
- Numeric entrance/hold/exit fields replace duration-band dragging.
- TalkBack names preset, timing and animated properties; samples do not autoplay under reduced motion.
- Screen controls remain distinct from decorative rendered title lettering.
### Model and media
- Expand preset/version into inspectable F06 keys plus F25 text/style data.
- Store local title time mapping and anchor behavior when glyph bounds change.
- Evaluate all motion on project timestamps, never UI animation clocks.
- Shared layout/easing/effect order must produce matching preview/export frames.
### Dependencies
- Core: F25 text rendering and F06 keyframe channels.
- F07 required only for presets using editable easing; linear title motion need not await its catalogue.
- Enhancement: F21 title effects/F27 decorative graphics are independent optional components.
### Work packages and gates
- D: original cue cards/motion recipes; FE: timing and conflict editor.
- DA: preset expansion transaction; ME: animated text sampling; QA: title-time fixture suite.
- Sample entrance/hold/exit boundaries and short intervals against numeric expected transforms.
- Text edit, reset, undo and reopen preserve keys and chosen anchor exactly.
- Test long RTL titles, fallback changes and export glyph positions within one pixel.
- Risks/open: approved original preset set, reflow anchor policy and typography licensing.

## F27 - Rights-cleared stickers/emoji/graphics with transforms and keyframes

**Focused implementation (2026-11-03):** the approved first slice now imports
three static local PNGs with rights confirmation, project-clock timing and
position/size/opacity/quarter-turn/order/visibility controls. Video remains
below graphics and the existing title remains above them. Record10/content8/
journal8/approval6 retain full graph/source identity. See
[focused evidence](../architecture.md#local-png-graphic-overlays-2026-11-03-focused-debug-delivery);
do not inherit earlier APK passes or claim the interrupted final device repeat.
Packs, emoji, animations, locks and general track composition remain separate.

### Baseline and phase
- Matrix: Planned; Corto mascot assets currently decorate app states only.
- Previously post-M5 unscheduled; on 2026-11-03 the user reprioritized authorized
  user-supplied local graphic overlays for a separate package after selected
  segments/Split. Layer/anchor/format/byte/pixel/rights contracts remain required.
  Supplied artwork is not a ready licensed library release.
- Distribution clearance and individual asset provenance remain mandatory gates.
### Outcome and interaction
- Add a user-selected, rights-cleared graphic with reversible position and timing.
- Add Graphic -> local or approved bundled item -> review provenance -> place -> set interval.
- Proposed Corto "sticker passport" pairs thumbnail, origin/license and editable size/time.
- App-state mascot remains visually separate from user-added rendered media.
- No remote marketplace, account, premium pack or AI image generator is introduced.
### State, failure and recovery
- States: validating-asset, ready, unsupported-format, missing-grant, rights-unresolved and saved.
- Oversized/malformed asset rejects with byte/dimension limit before raster allocation.
- Missing graphic offers relink or explicit remove; it never disappears silently during export.
- Cancellation/failed save retain the prior composition and do not release shared grants.
### Views and access
- Graphic cards have meaningful labels/alt descriptions, origin and selected state.
- Numeric placement/rotation/scale complements handles; TalkBack reads interval and layer order.
- At 200% text provenance is expandable, not truncated beyond access.
### Model and media
- Store asset reference/fingerprint, dimensions, rights record and F04 geometry/timed span.
- Rasterize supported formats with bounded dimensions and deterministic alpha.
- Emoji as text follows F25 shaping/fallback, not an assumed portable bitmap.
- Preview/export use the same approved graphic pixels and alpha math.
### Dependencies
- Core: F04 transforms, F22 compositing, F01 graph and F68 grants.
- F02 supplies track placement when overlays require it; engine can validate single graphic nodes first.
- Enhancement: F06 animation, F15 conventional attachment and F26 title decorations.
### Work packages and gates
- D: passport/library separation; FE: local picker/placement/provenance.
- DA: asset references/rights; ME: bounded decoder; QA: alpha/format/rights fixtures.
- Reject decompression bombs and unsupported vector directives; no network fetch on selection.
- Reopen/relink/undo retain fingerprints and geometry; decoded output matches reference edges.
- Verify unmodified source hashes and that unapproved Corto assets cannot enter a distributed pack.
- Risks/open: artwork redistribution clearance, supported import formats and cross-device emoji fidelity.

## F28 - Manual subtitles; historical on-device speech-caption target excluded

### Baseline and phase
- Matrix: Planned, manual subset only; no caption editor or recognition exists.
- M4 schedules user-authored/imported captions and editable timing.
- Speech recognition, automatic captions and model acquisition are permanently excluded.
### Outcome and interaction
- Type or import captions and review every timing choice locally.
- Captions -> Add cue -> enter text -> set start/end -> preview -> accept.
- Proposed Corto "cue ledger" aligns numbered cream text cards with sun timing tabs.
- Playhead-to-start/end buttons are user-triggered and display actual chosen microseconds.
- Entry copy says Manual captions, never Auto captions or Transcribe.
### State, failure and recovery
- States: empty ledger, draft text, invalid interval, overlap-warning, missing-glyph and saved.
- End <= start and out-of-sequence spans reject with exact cue/field details.
- Save failure retains raw text/timing draft; process loss recovers acknowledged cues only.
- Revoked source access keeps captions editable but blocks media-dependent preview/output.
### Views and access
- Multiline EditText, labelled time fields and cue traversal work with TalkBack and IME.
- Numbered list avoids requiring precise timeline dragging; 200% text expands cue rows.
- User-authored caption size/contrast warnings do not override app accessibility theme.
### Model and media
- Persist stable cue IDs, exact text, integer microseconds, style reference and explicit ordering.
- Keep imported text provenance but no audio-derived transcript, word aligner or biometric data.
- Shared text layout/burn-in uses the same interval inclusivity and line wrapping.
- Original media remains untouched; captions exist as reversible metadata.
### Dependencies
- Core: F25 text renderer, F01 timing and F69/F70 composition.
- F31 supplies structural/style operations after base cue CRUD; base F28 does not depend on F31.
- Enhancement: F33 format adapters consume cue DTOs; F28 does not require import/export.
### Work packages and gates
- D: manual cue ledger; FE: cue CRUD and accessible timing.
- DA: cue schema/commands; ME: interval/text rendering; QA: manual/RTL caption corpus.
- Cue boundaries appear/disappear within one output frame; exact cue text survives reopen.
- Test invalid/overlap intervals, failed saves, IME recreation and ten-cue edits offline.
- Dependency/UI/manifest audits prove no speech/word-alignment/translation/model path.
- Risks/open: overlap policy, minimum readable cue duration and font-fallback evidence.

## F29 - Real word timestamps and karaoke highlighting robust to transcript edits

### Boundary review only
- Matrix: Excluded; automatic word alignment has no implementation or evidence.
- Word-timestamp inference and karaoke alignment are outside all current phases.
- Manual per-word highlighting is not scheduled either; no replacement implementation is proposed.
- This review does not authorize an alignment library, transcript model or later-phase promise.
### Allowed alternative
- F28 user-authored whole cues, F31 cue-level timing/style and F33 supported subtitle interchange.
- Users may manually split whole cues where available; do not reinterpret that as word alignment.
- Existing external subtitle text remains user input, not evidence that Corto generated timestamps.
- Whole-cue display must not claim speech synchronization at individual-word precision.
### UI and data guard
- No Auto-align words, Karaoke or Highlight spoken word entry point.
- Do not add word-confidence/alignment arrays, forced-aligner assets or hidden transcript jobs.
- Reject unsupported word-animation nodes without dropping the recoverable project original.
- Import adapters explicitly report unsupported word-level timing constructs.
### Enforceable review gates
- UI/accessibility/deep-link tests assert excluded actions are absent.
- Dependency checks reject forced alignment, recognition, model weights and inference services.
- Subtitle tests prove unsupported constructs produce diagnostics, not invented timestamps.
- Caption edit tests retain manual whole-cue semantics after text changes.
- Ownership: D/FE check truthful labels; DA/ME guard import/model boundaries; QA tests rejection.
- Open decision: none schedules manual karaoke; ordinary cue editing remains the permitted alternative.

## F30 - Caption translation and bilingual layouts using licensed local models or funded backend

### Boundary review only
- Matrix: Excluded; no model, backend or translation evidence.
- Caption translation is permanently outside current scope, including licensed/local/offline models.
- Manual bilingual layouts are unscheduled and receive no implementation or scheduling here.
- Funding, consent or model licensing cannot override the non-AI product boundary.
### Allowed alternative
- F25/F28 can retain user-written/imported multilingual text with normal Unicode/RTL support.
- Corto does not generate translations or certify linguistic accuracy.
- A user may write text in any supported script without activating a translation workflow.
- Do not imply dual-language synchronized editing exists merely because a text field accepts Unicode.
### UI and data guard
- No Translate captions, language detection, bilingual auto-layout or remote translation controls.
- No source/target translation jobs, model packs, service keys or account requirements.
- Reject unsupported translation nodes while preserving original draft bytes and manual text.
- Language metadata used solely for explicit font/direction rendering is not semantic detection.
### Enforceable review gates
- Menus/accessibility/deep links contain no translation action or misleading automatic language selector.
- Dependency/manifest checks reject translation SDKs, model downloads and network permissions.
- Unicode/RTL tests validate user text round-trip without generated or replaced words.
- Import tests report unsupported bilingual layout constructs rather than flattening silently.
- Ownership: D reviews copy; FE/DA preserve user text; ME guards services; QA checks offline boundary.
- Open decision: multilingual typography limits, not permission to schedule bilingual tooling.

## F31 - Caption styling, batch changes, line breaking, punctuation, merge/split/overlap handling

### Baseline and phase
- Matrix: Planned; no caption editor or batch/style engine.
- M4 schedules timing/style/wrapping/merge/split and overlap diagnostics.
- Automated linguistic punctuation/rewriting is excluded; punctuation changes are explicit user edits.
### Outcome and interaction
- Repair and style manual captions without surprising timing/text changes.
- Select cues -> Style or Merge/Split -> inspect change preview -> accept.
- Proposed Corto "cue patch sheet" highlights exactly which text, timing and style fields change.
- Split requires a user-selected text boundary and explicit time; no inferred word timing.
- Overlap diagnostics navigate to affected cues and offer manual correction only.
### State, failure and recovery
- States: multi-selected, mixed-style, draft-batch, incompatible-merge and overlap-detected.
- Merge nonadjacent cues rejects; merged gap/timing policy is reviewed before acceptance.
- Split at invalid grapheme/time boundary produces precise field errors.
- Failed batch save rolls back every affected cue, never partially acknowledges a batch.
### Views and access
- Checkbox cue selection and named batch actions replace long-press-only interaction.
- Mixed values show textual Mixed state; TalkBack announces selection count and affected fields.
- Wrapping preview works with RTL and 200% app text without changing authored export style.
### Model and media
- F28 cue DTO is authoritative; shared style IDs and explicit per-cue overrides are versioned.
- Batch operations use atomic command groups with reversible before/after snapshots.
- Preserve exact user punctuation and grapheme clusters; wrapping is deterministic text layout.
- Export and preview consume identical style resolution and overlap ordering.
### Dependencies
- Core: F28 cue CRUD and F25 shaping/text layout.
- F03 navigation helps diagnostics but full waveform/timeline enhancements are not prerequisites.
- Enhancement: F33 adapters reuse cue operations; F31 never depends on F33.
### Work packages and gates
- D: patch-sheet/mixed-style states; FE: selection, style and diagnostics.
- DA: atomic batches/inverses; ME: deterministic wrapping; QA: Unicode/overlap corpus.
- Merge/split/undo preserve exact text and intended timing across save/reopen.
- Batch save failure leaves all prior cues unchanged; no partial successful status.
- Test grapheme/RTL splits, overlapping cues and export line breaks within one pixel of reference.
- Risks/open: legal cue-overlap ordering, merge gap policy and maximum caption/style counts.

## F32 - Editable transcript and reversible silence/filler removal with preview

### Boundary review only
- Matrix: Excluded; no transcription, silence analysis or semantic editor.
- Transcript-driven/silence/filler removal receives no implementation or scheduling.
- Automatic speech captions, recognition and inferred filler labels are permanently excluded.
- Reversibility does not make semantic analysis an eligible non-AI feature.
### Allowed alternative
- F01 manual split/delete with explicit ripple/gap semantics and original-source preservation.
- F03 waveform/scrub navigation may help a user find a point, without labelling words or silence.
- F28 manually written captions remain independent of audio recognition or transcript editing.
- Do not schedule an automatic silence detector as an alternative through this boundary section.
### UI and data guard
- No Edit by transcript, Remove filler or Delete silence actions.
- Do not create inferred token/timing/silence ranges or semantic cut commands.
- Imported text remains manual caption content, never an executable edit script.
- Unsupported transcript nodes fail explicitly without deleting recoverable draft data.
### Enforceable review gates
- UI/accessibility/deep-link tests assert excluded actions are absent.
- Dependency checks reject speech/semantic/model services and hidden silence-analysis jobs.
- Manual cut tests prove edits occur only after explicit user selection/confirmation.
- Caption edits cannot alter clip graph or media timing as a side effect.
- Ownership: D/FE check actions; DA guards graph commands; ME checks analysis boundary; QA tests it.
- Open decision: manual waveform usability, not a proposal for automated transcript cleanup.

## F33 - SRT/WebVTT import/export and burn-in with format limitations

### Baseline and phase
- Matrix: Planned; no subtitle format parser, writer or burn-in.
- M4 schedules SRT and documented WebVTT text-cue subset plus burn-in.
- Unsupported styling/regions/word timestamps are diagnostics, not silently lost information.
### Outcome and interaction
- Exchange user-authored captions and export a composition that visibly includes them.
- Import captions -> choose local file -> validation report -> cue preview -> atomic accept.
- Proposed Corto "import receipt" groups accepted cues, recoverable warnings and blocking lines.
- Export offers Sidecar or Burn into video as distinct outputs and explains editability.
- Supported sidecar export has a deterministic timestamp rounding policy.
### State, failure and recovery
- States: reading, parsing, unsupported-construct, invalid-encoding, review and accepted.
- Malformed timing reports cue/line; importing nothing must not clear existing captions.
- Duplicate cue IDs/numbers normalize only after explicit reviewed mapping.
- Provider write/cleanup failure preserves existing project and reports exact destination URI.
### Views and access
- Validation list navigates to line/cue with text descriptions readable by TalkBack.
- File picker cancellation retains selection/editor drafts and grants safely.
- Import receipt and long diagnostics remain scrollable at 200% text.
### Model and media
- Bounded parser creates F28 cue DTOs without interpreting speech or generating text.
- Preserve original imported file/reference where authorized; never overwrite it on export.
- Document supported encoding, multiline markup, timestamp precision and WebVTT omissions.
- Burn-in uses F25/F28 shared layout; sidecar and video exports use fresh owned destinations.
### Dependencies
- Core: F28 cue model, F25 rendering and F68 SAF access.
- F69/F70 required for burn-in; parsing/sidecar export can be validated independently.
- Enhancement: F31 batch repair consumes parsed cues but basic parser must not depend on batch UI.
### Work packages and gates
- D: receipt and sidecar/burn distinction; FE: picker/review/export options.
- DA: bounded parsers/writers; ME: burn-in integration; QA: round-trip/fuzz corpus.
- Supported cues round-trip text and timing with <=1 ms timestamp rounding.
- Fuzz invalid UTF/timing/markup/oversized files; unsupported constructs never disappear silently.
- API 29/36 cancelled picker, revoked grant and refused-cleanup tests preserve original subtitle/media.
- Risks/open: exact supported markup subset, BOM/encoding policy and sidecar style limitations.

## F34 - Teleprompter with scroll, mirror, readability, interruption recovery

### Baseline and phase
- Matrix: Planned; no prompter, scrolling script or recovery.
- Post-M5 unscheduled; this is not a camera/recording or speech-following commitment.
- Manual scripts and deterministic timed scrolling only.
### Outcome and interaction
- Read user-authored text hands-free with recoverable position and explicit mirroring.
- Tools -> Prompter -> type/import plain script -> text size/speed/mirror -> Start.
- Proposed Corto "reading runway" places an adjustable sun focus band over cream/ink text.
- Pause is always reachable; returning from interruption asks Resume from saved position.
- No speech recognition, gaze tracking or automatic pace matching.
### State, failure and recovery
- States: script-draft, ready, counting-down, scrolling, paused and interrupted.
- Background/audio interruption pauses with visible reason; no unexpected resume on focus return.
- Invalid script import preserves current script and position.
- Failed checkpoint explains recoverability and never claims the new reading point was saved.
### Views and access
- Controls remain unmirrored while only script display mirrors for physical rigs.
- TalkBack mode disables automatic scrolling or offers explicit user-controlled navigation.
- 200% text, line spacing, contrast and focus band are independently adjustable.
### Model and media
- Persist script text/reference, grapheme-aware anchor, speed, mirror and reader preferences.
- Position is text anchor plus intra-line offset, not fragile absolute pixels.
- Prompter display is not automatically included in timeline/export or camera capture.
- If an explicit future export use is proposed, it requires a separate renderer contract.
### Dependencies
- Core: F64/F65 atomic script/session persistence and F25 text-layout capability.
- F68 required only for explicit script import; no media import is necessary for typed scripts.
- Enhancement: F36 recording coordination is separately unscheduled, not a base dependency.
### Work packages and gates
- D: runway/pause/recovery; FE: scroll/mirror/accessible script viewer.
- DA: anchor checkpoints; ME: deterministic scroll clock only; QA: interruption/readability tests.
- Resume anchor survives rotation/process loss and font-size changes without skipping a paragraph.
- Mirror affects script only; countdown/pause controls remain operable and labelled.
- Test background/focus/screen-lock interruptions and no microphone/network permission request.
- Risks/open: keep-screen-on/battery policy, checkpoint frequency and physical-rig use testing.

## F35 - Multitrack audio edit/mix, gain, fades, envelopes, ducking, normalization, clipping protection

**Approved four-lane subset (2026-11-04):** base sound, optional PiP sound and
two independent imported slots now share PCM/Listen/service rendering.
PiP remains muted by default. The [short actual reference proof](../architecture.md#four-audio-reference-profile-2026-11-04-bounded-f35)
verifies all four carriers, exact PCM and video timing on separate retained
workflow/fixture-supplement generations. No ten-minute, physical, advanced DSP
or combined dissolve/PiP qualification follows.

### Baseline and phase
- Matrix: Partial; the bounded M3 source mute/gain and one local music track
  implementation has separate artifact-linked host/API29/API36 evidence. Earlier
  rendered source-AAC support was already present; "copy only" is historical.
- Current bounds: seekable AAC-LC 48 kHz mono/stereo ISO M4A music, no input
  resampling; stereo with unity mono duplication when music is present.
  Whole declared source duration and project duration are each at most ten
  seconds; trimming a longer asset does not qualify it for this profile.
  Shared PCM analysis precedes narrowing; clipping may save as warned metadata
  but blocks Listen/export. Audition is audio over a still, not moving parity.
- Record7/content6/approval4 and journal5 preserve migrations, history, source
  ownership and unfinished picker checks. Exact profile/clock/resource limits
  and evidence are in [architecture](../architecture.md#staged-m3-source-sound-and-one-local-music-track-2026-11-02).
- M3 approves source mute/gain plus one user-supplied music track, placement/trim/gain/fades and clipping warnings.
- M4 extends bounded four-audio profile; envelopes/ducking/normalization beyond that are unscheduled.
### Outcome and interaction
- Balance original sound and music with honest loudness/clipping feedback.
- Add local music -> review start/trim -> set gain/fades -> listen -> accept.
- Proposed Corto "sound lanes" pair source/music cards with ink meters and sun fade ramps.
- Muting source is distinct from deleting audio; each change remains reversible.
- Clipping warnings identify times/channels and never promise automatic protection not yet implemented.
### State, failure and recovery
- States: decoding, waveform-pending, draft-mix, clipping-warning, unsupported-format and saved.
- Unreadable music keeps its node and offers relink; export blocks rather than omitting it.
- Audio-focus loss pauses preview according to platform policy; service export remains independent.
- Save/decode failure preserves accepted mix and raw parameter draft.
### Views and access
- Numeric dB/fade durations and Move to time fields supplement sliders/waveform gestures.
- TalkBack announces mute, gain, interval and clipping count; meters have text summaries.
- Meters never use color alone and reduced motion can freeze visual peak animation.
### Model and media
- Store source/track mappings, gain in documented units, fades and mute independently from clip visibility.
- Decode PCM in bounded blocks, align on common microsecond timeline, resample/channel-map explicitly.
- Mix/encode AAC with latency compensation; preview/export share gain/fade arithmetic.
- Conventional advanced DSP is separate; no automatic ducking or normalization enters M3 silently.
### Dependencies
- Core: F01 time graph, F68 media access and F69/F70 audio-render contract.
- F02 consumes independent mixer/bus primitives; F35 does not depend on layer-management UI.
- Enhancement: F06 envelopes, F38 detach, F39 markers and F40 DSP are not M3 gates.
### Work packages and gates
- D: sound lanes/clipping copy; FE: music placement/gain/fades.
- DA: track schema/inverses; ME: PCM mixer/resampler/AAC; QA: impulse/sine fixtures.
- M3 source+music placement within one frame; measured gain/fade curves meet declared dB tolerance.
- M4 four tracks preview/export align <=one frame; ten-minute A/V offset <=50 ms.
- API 29/36 focus/cancellation/process-loss tests preserve originals and exact cleanup diagnostics.
- Risks/open: sample-rate/channel policy, mixer headroom, AAC latency and physical audio-device behavior.

## F36 - Voiceover with permissions, latency/monitoring, interruption recovery

### Baseline and phase
- Matrix: Partial in Corto Studio only (2026-11-06); the legacy editor has no recorder or voiceover session.
- Studio's bounded subset: the explicit Record voice action requests `RECORD_AUDIO` after an in-app rationale,
  writes an app-private take and keeps an interrupted take with a Discard action, never resuming automatically. It
  has no route/latency/monitoring review, countdown or Listen/Retake step, no physical-device evidence and is
  unit-tested only so far.
- Post-M5 unscheduled for the legacy editor; do not request microphone access in current M1-M5 workflows.
- Conventional recording only; synthesis, cloning and automatic transcription remain excluded.
### Outcome and interaction
- Record a voluntary local take aligned to a reviewed timeline position.
- Audio -> Record take -> permission rationale -> device/monitoring review -> countdown -> Record.
- Proposed Corto "take ribbon" separates uncommitted recording from accepted sound lanes.
- Stop leads to Listen, Retake or Keep; no automatic insertion of incomplete takes.
- Monitoring has an explicit feedback warning and supported-route/latency disclosure.
### State, failure and recovery
- States: permission-needed/denied/permanently-denied, armed, recording, interrupted, review and kept.
- Call/focus loss, route change, background or storage exhaustion stops safely with a specific reason.
- Partial take offers salvage review only if container integrity is validated.
- Denied permission leaves ordinary editing available; repeated requests require user action.
### Views and access
- Record/Stop/Pause controls have stable labels, large targets and TalkBack state announcements.
- Countdown has visible/text alternatives; do not rely solely on audio/haptics.
- Text scale and screen reader operation do not hide Stop or elapsed time.
### Model and media
- Record into app-owned bounded files with atomic take journal/checkpoints.
- Store intended timeline anchor, measured latency policy, format and committed-take reference.
- On Keep, transfer to F35 track model in one durable transaction.
- Preview/export use the same accepted take and latency offset; source media is unchanged.
### Dependencies
- Core: F35 insertion/mix, F01 timing and F64/F65 durable take ownership.
- F68-style URI/file ownership contracts apply; F69 service export remains separate from recorder lifecycle.
- Enhancement: F34 prompter and F40 conventional effects do not gate basic recording.
### Work packages and gates
- D: rationale/take ribbon; FE: permission/routes/record-review UI.
- ME: recorder/latency tests; DA: take journal/cleanup; QA: permission/interruption matrix.
- Permission denial/permanent denial never traps user; no microphone access before affirmative action.
- Impulse-loopback tests publish measured route latency; alignment target <=one frame only for qualified routes.
- Test process loss, storage-full and route disconnect; preserve validated takes and delete only owned rejects.
- Risks/open: recording foreground/background policy, route matrix, monitoring feedback and salvage format.

## F37 - Searchable redistributable music/SFX with export rights

### Baseline and phase
- Matrix: Planned; no music library, assets or clearance records.
- Post-M5 unscheduled; M3 user-supplied music does not include a bundled catalogue.
- No remote marketplace, downloads, account, payment or rights-free marketing claim.
### Outcome and interaction
- Find a genuinely cleared local sound and understand its export attribution obligations.
- Audio -> Local library -> search/filter -> listen -> review rights -> add to F35.
- Proposed Corto "sound passport" keeps creator/license/attribution beside duration and waveform.
- Search uses local tags/text only; no semantic model or cloud recommendation.
- Empty catalogue says no bundled sounds instead of showing inaccessible sample packs.
### State, failure and recovery
- States: empty, indexed, searching, auditioning, rights-blocked and inserted.
- Missing asset reports exact library record and supports retry/reinstall only through approved local process.
- Unclear redistribution/export rights block inclusion, not merely display a disclaimer.
- Cancel audition restores previous preview audio focus and never inserts a track.
### Views and access
- Search, explicit genre/type/duration filters and labelled audition buttons support TalkBack.
- License text is accessible offline and not hidden behind a tiny icon.
- Selected/auditioning state uses text/icons; 200% text keeps Add and rights review reachable.
### Model and media
- Version local catalogue records with asset hash, creator, source, license and attribution fields.
- Bundle only independently cleared audio; avoid external URLs as runtime dependencies.
- Search index is disposable; asset provenance remains durable.
- Insertion snapshots content/rights version so catalogue updates cannot silently replace old music.
### Dependencies
- Core: F35 track insertion and F64/F65 stable asset references.
- F75 free-access/license review and F72 offline contract apply; no backend-library prerequisite.
- Enhancement: F39 beat markers and F53 stock catalogue coordination remain separate.
### Work packages and gates
- D: passport/search/empty states; FE: local index/search/audition.
- DA: catalogue/provenance; ME: bounded audition/decoding; QA: rights/hash/offline tests.
- Every distributed file has reviewed redistribution and exported-use rights plus required notices.
- Search fixtures return exact tag/text matches; catalogue/hash mismatch blocks insertion clearly.
- API 29/36 offline audition/focus/reopen tests preserve inserted media and original sources.
- Risks/open: viable asset inventory, attribution transport and app/distribution size budget.

## F38 - Extract/detach ordinary unprotected video audio with timing

### Baseline and phase
- Matrix: Planned; no audio-only export or detach flow.
- Post-M5 unscheduled; source-audio copying in current MP4 output is not audio extraction.
- Only ordinary unprotected media; no DRM/access-control bypass or source separation.
### Outcome and interaction
- Reuse existing audio as a reversible track or save a clearly described audio-only output.
- Select clip -> Audio -> Detach to track or Export audio -> review range/format -> accept.
- Proposed Corto "sound peel" shows the audio lane separating while the video retains a mute badge.
- Detach policy explicitly mutes linked video audio to avoid unintended doubling.
- Export audio selects a fresh destination after codec/container/range review.
### State, failure and recovery
- States: inspecting-tracks, no-audio, protected/unsupported, reviewed, extracting and detached.
- Multiple audio tracks require explicit selection; unsupported codec does not silently transcode.
- Cancel restores video mute/link state and deletes only owned partial extraction.
- Cleanup refusal identifies exact output URI; source permissions/original bytes remain untouched.
### Views and access
- Detach versus Export labels explain whether a new file or timeline node is created.
- Numeric source/timeline ranges and track language/channel labels support TalkBack.
- Progress/cancel remain available during preparation and large-text layouts.
### Model and media
- Detach can reference existing source audio via stable link/source mapping without copying bytes.
- Store link ID, independent timing/gain and reversible source-video mute command atomically.
- Audio-only export chooses validated sample-copy eligibility or an explicitly supported encoded path.
- F35 preview/export use identical source offsets; fingerprints detect stale approved media.
### Dependencies
- Core: F35 audio-track primitives, F01 mapping and F68 grants.
- F69/F70/F74 output/service guarantees apply to separate audio export; detach can be tested independently.
- Enhancement: F40 effects and F39 markers consume detached audio, never gate basic separation.
### Work packages and gates
- D: sound-peel review; FE: track selection/detach/export controls.
- DA: linked-track transaction/inverses; ME: audio extractor/profile proof; QA: impulse/codec fixtures.
- Detach/undo/reopen preserves exact offsets and prevents duplicate audible source audio.
- Independently decode audio output; impulses align within one output frame of reviewed interval.
- Test no-audio/protected/multitrack input, cancellation, alias rejection and refused cleanup on API 29/36.
- Risks/open: audio-only supported containers, sample-boundary rounding and link behavior after replace.
