# F01–F75 implementation matrix

Latest feature delivery (2026-11-06): the additive [Corto Studio](../studio/README.md)
Compose editor ([architecture note](architecture.md#corto-studio-compose-modules-2026-11-06-additive-engineering-preview))
adds a multi-track timeline, trim/split, overlay/PiP, text, multi-track audio,
colour/speed tools, draft autosave and layered Media3 export beside the unchanged
Views editor. Its rows below are not re-graded: the matrix rows describe the
legacy editor except where a row says **Corto Studio**, and Studio evidence is one
API 36 emulator only (JVM 1,049; instrumented 59; physical/API 26-35 deferred).

Latest bounded delivery (2026-11-05): [M5 idempotent gallery copying](architecture.md#m5-idempotent-gallery-copy-delivery-2026-11-05-bounded-f73)
adds service-owned exact pending rows, descriptor/hash verification, publication
reconciliation and repeated-save reuse without replacing the SAF original.
Host8/debug assembly, distinct transport/widgets30/31 plus corrected MIME1/1
and collision1/1 are recorded. Final actual UI-to-gallery native1/1 passes
API36: six frames/9,600 PCM frames, exact hash, real recreation/repeat-save
reuse and released ownership. Physical/API29/process-death/full M5 and release
gates stay open.

Latest feature delivery (2026-11-04): [M5 verified completed-output sharing](architecture.md#m5-verified-completed-output-sharing-2026-11-04-bounded-f73)
adds service-owned output receipts/job5, readonly exact-URI/hash preflight,
separate delivery metadata and an honest Android chooser action. Coherent
host12/device34 pass, including actual six-frame service output and intent/
cancel/recreation checks. Actual receiver OS grants, gallery and full M5 remain
unverified; no remote-delivery or release claim.

Latest feature delivery (2026-11-04): [combined three-role compositor](architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference)
adds fixed dissolve plus independently timed PiP/four-audio at current720p30.
Final affected alias+actual native UI/service2/2 verifies three original clocks,
all51 frames/81,600 samples and actual decoder peak3. Record21/content13/
approval11 retain complete history/source data. Earlier split host/device
cohorts stay separate; full M4/locks/physical/release qualification remains open.

Latest feature delivery (2026-11-04): [four-audio reference profile](architecture.md#four-audio-reference-profile-2026-11-04-bounded-f35)
adds optional PiP sound and two independent imported slots, default-muted PiP,
complete shared Listen/native service output and record20/content12/journal12/
approval10. Host24 passes; original device27/28 includes the passing real
four-lane workflow, with only the corrected unpublished-fixture1/1 supplement
rerun. All51 frames/81,600 samples and four carriers pass; no final28 claim.

Latest feature delivery (2026-11-04): [production PiP-first overlay](architecture.md#production-pip-first-video-overlay-2026-11-04-bounded-f02)
with one NORMAL base plus one silent independently timed720p30 video overlay,
real picker/handles/recreation/history/native preview and foreground-service
output. Final actual UI1/1 checks51 frames/81,600 samples and complete existing
M3 layers/audio; earlier host/metadata/fix results remain distinct generations.
Combined dissolve/PiP, four-audio, locks and full M4 remain open.

Latest feature delivery (2026-11-04): [production fixed cross-dissolve](architecture.md#production-fixed-cross-dissolve-2026-11-04-bounded-f08)
with stable Add/Remove/history, record18/content10/approval8, actual native
review/timeline and complete foreground-service export. Final actual UI1/1
passes with51 decoded frames,81,600 samples and unchanged pixel/PCM/AV gates.
Earlier host14/device14 and affected callback1 retain separate generations.
The upright720p30/NORMAL/two-original/fixed0.2s subset is not full M4.

Latest prerequisite checkpoint (2026-11-04): native dissolve preserves existing
picture/color/canvas, three PNGs, captions/title and source/music mixing.
Complete API36 graph1/1 plus affected legacy shader1/1 pass;51 frames,
81,600 stereo samples, scene2/3<=8 and ink0/2<=14, independent PCM hash,
gains<=0.5dB and unchanged50ms A/V gate.
[Exact frozen-generation evidence](architecture.md#native-dissolve-existing-editing-graph-2026-11-04-verified-prerequisite).
Production node/UI/approval/service integration is active, not yet verified;
full F08/M4 remains partial. No transferred old APK results.

Earlier prerequisite checkpoint (2026-11-04): native dissolve plus unchanged
source AAC hard cuts passes host28/28 and mono/stereo native2/2:51 frames,
five mixtures RGB2/8, all81,600 PCM samples, independent PCM hashes and<=50ms
AV markers, with staged decoder/encoder budgets.
[Exact unexposed scope](architecture.md#native-dissolve-source-audio-hard-cuts-2026-11-04-unexposed-capability).
No production transition UI/service or full M4 claim.

Earlier prerequisite checkpoint (2026-11-04): approved silent MediaCodec/OpenGL
dissolve prototype passes host22/22 and actual API36 preview/export1/1:
51 frames/five mixtures, RGB2/8, packet PTS<=1us, two decoders/one encoder and
all native ownership released. [Exact restricted scope](architecture.md#approved-native-dissolve-prototype-silent-video-proof-2026-11-04).
No production transition/audio/overlays/UI or full M4 pass follows.

Earlier prerequisite checkpoint (2026-11-04): cross-dissolve source-handle mapping
passes8 host tests and debug builds, but native shared preview/export is
**blocked** by public compositor color-space/resource controls.
[Exact capability evidence](architecture.md#cross-dissolve-prerequisite-blocked-native-capability-2026-11-04).
No dissolve UI/render success or full M4 completion is claimed.

Latest completed feature delivery (2026-11-04): manual cue Split at explicit
caret/project time and touching-only newline Merge. Host11/11 and actual
native-reviewed UI/ICU/widget split evidence retain
[exact fixture corrections and limits](architecture.md#manual-cue-split-and-touching-merge-2026-11-04-bounded-f31).
No inferred word timing, gap filling, new schema or rendering path.

Previous focused feature delivery (2026-11-04): approved bounded plain-text
SRT/WebVTT import and separately reviewed service-owned sidecar export.
Host24/24 and split native journal/service/widget/actual-file evidence retain
[exact failed/corrected generations](architecture.md#plain-text-srtwebvtt-exchange-and-durable-sidecars-2026-11-04-bounded-m4).
Journal10/job4 protect prior bytes; project timings/styles and originals stay.

Previous focused feature delivery (2026-11-04): approved32-cue manual caption ledger,
shared style and native burn-in with record17/content9/approval7 protection.
Final host12/12 and renderer/UI2/2 pass; initial recovery/widget and failed runs
retain [their own generation-linked evidence](architecture.md#manual-caption-cue-ledger-and-burn-in-2026-11-04-first-bounded-m4-slice).
This is not automatic captions, subtitle-format exchange or complete M4.

Previous focused feature delivery (2026-11-04): bounded graphical project ruler,
clip blocks/global native scrubbing and anchored zoom/pan. Host7/7, actual
native interaction1/1 and corrected widget6/6 retain separate test generations;
[barcode/history proof and limits](architecture.md#bounded-graphical-timeline-2026-11-04-focused-debug-delivery).
No thumbnails/waveforms/cache or physical scrub-performance qualification.

Previous focused feature delivery (2026-11-04): compatible NORMAL Merge with next,
record16/exact `.v15` preservation and native reviewed output. Host8/8 and
API36 core/widget/UI12/12 pass on one frozen debug APK pair;
[exact merge subset/evidence](architecture.md#compatible-merge-with-next-2026-11-04-focused-debug-delivery).
Retimed or incompatible merge and whole F01/M2 completion remain unclaimed.

Previous focused feature delivery (2026-11-04): second qualified video append with
durable request/grants, record15/journal9 protected migration and exact history.
Host8/8, initial core/journal/widget13/13 and corrected actual SAF/service1/1
have [explicit split-run evidence](architecture.md#second-video-append-2026-11-04-focused-debug-delivery);
36 native frames verify source order/orientation without a profile expansion.

Previous focused feature delivery (2026-11-04): selected source drag trim, source
PTS snapping, approved gap-free downstream movement and fixed-overlay rejection.
Record14 protects `.v13`; host8/8, initial core/widget7/7 and final actual
drag/UI/service1/1 keep [distinct evidence generations](architecture.md#selected-source-drag-trim-2026-11-04-focused-debug-delivery).
This is not arbitrary-format trim, Keep-gap rendering or whole-phase completion.

Previous focused feature delivery (2026-11-04): reviewed Duplicate copies only the
selected segment with a stable new clip ID/shared source; global overlays stay.
Record13 protects `.v12`; host11/11 and native14/14 on one frozen debug pair
include exact repeated source-frame output and identity/history recovery.
[Exact duplication evidence](architecture.md#reviewed-segment-duplication-2026-11-04-focused-debug-delivery).

Previous focused feature delivery (2026-11-04): reviewed Move earlier/later retains
duration, selected identity/settings and fixed global overlays; record12 protects
`.v11` originals. Host11/11 and initial native13/14 plus affected fixture1/1
are [separately recorded](architecture.md#reviewed-segment-reordering-2026-11-04-focused-debug-delivery);
actual reordered service output is source-frame identified, not duration-only.

Previous focused feature delivery (2026-11-04): approved reviewed Close gap
deletion, exact selection/history and protected record11 migration.
Host16/16 and API36 core/widget/UI16/16 pass on one frozen debug generation;
[exact subset/output evidence](architecture.md#reviewed-close-gap-deletion-2026-11-04-focused-debug-delivery).
Keep-gap rendering, general trim and full F01/M2 completion are not claimed.

Previous focused feature delivery (2026-11-04): existing one-project-music editing
now works on sequential/retimed graphs without changing selected source sound.
Host5/5, initial core/widget7/7 and corrected actual SAF/UI/service-output1/1
have [generation-linked evidence](architecture.md#project-music-on-sequences-2026-11-04-focused-debug-delivery).
This is not multiple audio tracks, full F35/M3 or later-phase completion.

Previous focused feature delivery (2026-11-04): the existing one project-clock
manual title is now editable on multi-clip/retimed graphs. Host6/6, initial
core/widget7/7 and final UI/service1/1 retain distinct generations;
[exact title evidence and export-handoff repair](architecture.md#project-title-on-sequences-2026-11-04-focused-debug-delivery).
Multiple text overlays, subtitles and full F25/M3 completion are not claimed.

Previous focused feature delivery (2026-11-04): selected-source mute/gain on
sequential/retimed projects, shared full-mix review/audio-over-still audition,
raw recovery, exact Undo/Redo and foreground-service export. Host12/12,
initial core/widget10/10 and final UI/output1/1 retain distinct generations;
[measured scope and open preview finding](architecture.md#selected-segment-source-sound-2026-11-04-focused-debug-delivery).

Previous focused feature delivery (2026-11-04): selected-segment picture and basic
color controls on the complete sequential/retimed graph, with explicit optional
default-canvas consent, exact Undo/Redo and native service rendering. Final
targeted host15/15 and actual UI/export1/1 pass; initial core/widget results and
window-capture limitations retain their own generations. See
[exact evidence](architecture.md#selected-segment-picture-controls-2026-11-04-focused-debug-delivery).
No whole-feature, M3, N5 or release completion is claimed.

Previous focused feature delivery: three local static-PNG layers with normal
alpha, timing/geometry/order/visibility controls and service rendering.
Record10/content8/journal8/approval6 preserve originals and source references.
Targeted checks and the final-build device-repeat limitation are recorded in
[architecture](architecture.md#local-png-graphic-overlays-2026-11-03-focused-debug-delivery);
this is not full-feature or release qualification.

Current speed checkpoint (2026-11-03): bounded selected-segment0.5x/1x/2x,
record9/content7/journal7 and approval5 are implemented. Host203, scoped native
speed/audio/UI/cold/capture checks pass on both APIs. Broader API29 96/97 and
API36 93/94 runs retain unresolved legacy stereo/rotation failures; focused
controls do not make those runs clean. See [current evidence](architecture.md#selected-segment-constant-speed-2026-11-03-bounded-debug-subset).

Latest bounded debug checkpoint (2026-11-03): selected-segment navigation and
Split, record8/content6 and journal6. Host178, native78 per API29/36, strict
paused/UI/export output and actual cold recovery pass; eight final native
visual configurations per API use a test-only supplement on unchanged
application bytes. See [exact scope/provenance](architecture.md#selected-segment-navigation-and-split-2026-11-03).
This does not implement speed, stickers, segment-attached titles or general
simultaneous layers, or complete whole feature rows/M3/N5.

This retains the historical F01–F75 targets for traceability, not as a claim that the prototype is complete or that every target will ship. `Planned` means an unimplemented candidate, not a release commitment; only explicitly scheduled subsets in the [non-AI release roadmap](release-roadmap.md) are in scope. `Excluded` means outside that roadmap. `Partial` identifies the working subset and its remaining gap. No feature is marked Implemented or Verified until its complete workflow passes documented device tests.

AI features are excluded from every planned phase, including on-device inference, model downloads, and cloud AI. Mixed workflows may include only their explicitly manual or deterministic non-model components. References to models below describe missing historical capabilities, not permission to implement them.

## Extended planning and engineering skills

The [F01-F75 planning package](feature-plans/README.md) adds a UI/design review, extended Android front-end and local media/data plans, and one project-shared engineering skill per target. These are plans only: existing statuses, release scope and evidence below are unchanged. Excluded targets have scope-guard reviews rather than implementation plans; optional cloud/publishing work remains decision-only outside the current roadmap.

## Shared evidence and scope

- **Staged M3 resource envelope (2026-11-02):** native admission/acknowledged resource ownership, high-water tracing and release/cancellation hardening have host158, debug-lint0/88 and current-APK API29 clean14/14 evidence. API36 covers the same14 distinct cases through separately retained focused runs, with final max-case1/1; initial failed runs remain unchanged. Two ten-second stereo sources, ten clips and music produce all300 frames/480000 stereo PCM frames with strict timing/gain/cap/cancellation/cleanup checks. This is measured current-profile scope, not full-entropy/physical/longer-profile or every fault-path qualification. See [exact limits](architecture.md#staged-m3-resource-envelope-hardening-2026-11-02).
- **Staged M3 offline UI-to-service flow (2026-11-02):** one complete successful actual-control/picker-result workflow now covers import, trim, picture/exposure/contrast, static title, source/music edits, exact save/reopen and foreground-service export while offline. The same final pair passes 1/1 on each API29/36 with independent geometry/color/title/video/PCM/timing/gain-fade/source-hash/cleanup checks; builds/lint pass (0 errors / 87 warnings). Only two test files were added; the application is unchanged and old unit/device totals are not newly claimed. This closes the bounded manual text/audio vertical-slice proof, not whole features, long-source/max-envelope/physical qualification or release gates. See [exact evidence](architecture.md#staged-m3-offline-ui-to-service-workflow-2026-11-02).
- **Staged M3 static title (2026-11-02, bounded debug subset verified):** one manual timed title, shared native shaping/linear composition, schema-6 atomic title commands and render-approval3 font/layout/raster proof are implemented. Current generation passes 126 units, API36 123/123, four native captures and lint 0 errors / 77 warnings. API29 full run passed 122/123 plus the exact failed fixture-setup case 1/1 on unchanged retry; it is not called a clean full run. A separate 1/1-per-API supplement on the unchanged application verifies original mono/stereo AAC with titles and the 50 ms marker gate, without relabeling primary totals. The user-approved decoded-shape contract retains strict native alpha/opaque-color checks and records lossy-AA error separately. No full rich-text/F25 or M3-completion claim. See [exact subset](architecture.md#staged-m3-static-manual-titles-2026-11-02).
- **Staged M3 visuals (2026-11-02, bounded baseline verified):** schema-5 atomic visual edits, shared transform/canvas/basic-color rendering, centered Views preview, primary drag trimming, secondary precision controls and reviewed visual relink are implemented. The frozen media baseline passes 102 units, 186 selected checks per API 29/36 and lint 0 errors / 66 warnings. The later one-decimal/grid/radio/dropdown UI generation independently passes **104 units, 53 focused tests per API, five native capture cases and lint 0 errors / 69 warnings**, with actual landscape windows and light/dark 100%/200% text. The earlier 186-test totals are not transferred to its changed APKs. No whole feature or M3-completion claim. See [verified subset](architecture.md#staged-m3-visual-package-2026-11-02).
- **Staged M3 renderer prerequisites:** current package passed 77 host units and all 123 selected tests per API 29/36 with matching APKs, including AAC/native clocks and actual preview. The old AAC/preview failures below are historical. Shared video admission, measured native AAC framing/EOS drainage and canonical presentation-clock handling are implemented internally; no M3 tools/whole-feature completion is claimed. See [current proof](architecture.md#staged-m3-renderer-prerequisite-verification-2026-11-01).
- **M2 renderer feasibility (2026-11-01, partial):** Media3 1.11.1 shared immutable composition, capped private snapshots and durable COPY/RENDER jobs exist internally. 77 units and API-36 selected 111 tests passed; API 29 passed 110/111 with a paused-frame failure. API-36 actual preview and independent 51-frame A/B/A/orientation exports passed. A separate AAC qualification failed at 52.041 ms; normal AAC rendering is explicitly gated, stereo/long rendering unverified. No timeline/render controls or whole-feature status upgrade. See [exact evidence](architecture.md#m2-renderer-feasibility-2026-11-01-partial-not-full-qualification).
- **Current N5 alpha requalification (2026-10-30):** one frozen `0.2.0-alpha01` pair passed **64 units, all 106 device tests per API 29/36, four actual dark/200% checks per API, ten real kill cycles per API and guarded 4 MiB ENOSPC per API**. Debug/release lint each **0 errors / 53 warnings**; decoded A/V maximum **42.729 ms**, strict-offline corpus and unchanged-source checks passed. All 131 frozen app/build/harness/license inputs matched before/after host gates. See [current evidence](architecture.md#current-n5-schema-4-alpha-requalification-2026-10-30); physical/provider/performance and external release gates remain open.
- **Schema-3 sequence checkpoint (2026-10-30):** the durable source/clip/sequence foundation is implemented as a bounded F01/F64/F65 subset, with guarded one-clip compatibility. Current focused checks and limits are in [architecture](architecture.md#sequence-foundation-verification-2026-10-30). The frozen N5 candidate/results below predate these APK changes; they are not automatic full qualification of schema 3. No entire feature row is upgraded.
- **Schema-4 command checkpoint (2026-10-30):** headless split, revision-safe reversible one-clip edits and durable bounded undo/redo extend that foundation. Final checks passed **64 unit tests and 100 focused Android tests per API 29/36**, zero failures/errors/skips, debug lint **0 errors / 53 warnings**, with matching APKs and all 120 app-source hashes verified. These are separate from prior schema-3/N5 APK results; see [architecture](architecture.md#command-transaction-verification-2026-10-30). Multi-clip UI/preview/export and release approval remain gated.
- **Historical pre-sequence N5 revision:** its final 77-test suites remain preserved against their own APK pair. The current alpha generation above repeats the same six positive corpus cases and platform-specific seventh outcome without adding a guessed duration fallback. General valid external one-frame support on API 29 remains unqualified.
- **Current version/inspection:** repository inspection on 2026-10-29; Android application version `0.1.0`. No competitor app, official competitor documentation, region, account, or current entitlement was inspected. No competitive comparison is made.
- **Hardware/API:** app minimum API 29, provisional target API 36. Hardware acceleration, model, memory, codec, color, thermal, and performance requirements are not validated. Device test plan is in `docs/architecture.md`.
- **Connectivity:** implemented workflows are local/offline. There is no backend, account, model download, or network permission. Planned remote workflows have no service.
- **Free access:** no billing, ads, account, premium gate, export counter, watermark, or paid asset is included. This source-level inspection is not a release audit.
- **Rights:** app code is Apache-2.0. Corto branding/mascot artwork is user-supplied; bundled Nunito/Nunito Sans fonts retain both SIL OFL notices offline. No model, weight, audio, footage, template or stock library is included. Brand/distribution clearance remains a release gate. See [privacy and licenses](privacy-and-licenses.md).
- **Evidence convention:** a test location is not a passing result. Frozen pre-schema-3 N5 results (2026-10-30): 20 unit tests, all 77 device tests per API (zero failures/errors/skips), ten real process-death cycles per API, ten-minute 64x64 decoded A/V (maximum 42.729 ms) and guarded 4 MiB real ENOSPC on both APIs using matching APKs; debug/release lint each 0 errors / 53 warnings. Both persisted evidence archives passed direct shape/metric/provenance verification. That unsigned local engineering package passed identity/checksum, all 125 source-input, bundled-document and notice checks. Strict offline corpus results partially close media coverage, not complete UI/service or physical/camera/provider qualification. Earlier dark-mode/200% text evidence remains recorded. Separate-context engineering review was complete for that package, not external public-release approval or a review of subsequent schema-3 changes. Broader media/provider/physical/global-storage/performance qualification, signing, clean commit-linked evidence and external clearance remain open. CI is deferred. See [the verification record](architecture.md). “None” means no implementation or evidence exists.

| ID | Target workflow | Status, implementation location, needs, and evidence |
|---|---|---|
| F01 | Non-destructive trim, split, reorder, duplicate, delete, replace, merge, with explicit ripple/gap semantics | **Partial** — reviewed selected trim/Split/Delete/Move/Duplicate, second-video append and exact compatible NORMAL Merge have native review, atomic history and complete service export. Stable identities/settings/global clocks and explicit gap-free policies remain; unsupported source/range/profile/settings reject. Record16 protects `.v15`; journal9 owns pending append access. General replace, retimed/incompatible merge, Keep-gap and arbitrary formats remain undelivered. |
| F02 | Multiple visual/audio layers with overlay/PiP and visibility, mute, lock controls | **Partial** — three static PNGs, independent timed PiP and combined fixed-dissolve/multiclip PiP native profile with3decoder roles and four audio lanes. Current720p30 complete review/timeline/history/service reference passes. General tracks, locks, longer/physical/full-feature qualification remain open. |
| F03 | Zoomable, accurate timeline with scrubbing, snapping, thumbnails, waveforms, selection, undo/redo | **Partial** — bounded graphical project ruler/clip blocks, coalesced global scrub, anchored zoom/pan, numeric Go and accessible nodes now use native revision/selection/generation-bound presentation. Durable navigation preserves redo/history/content timestamps. Selected source trim snaps to admitted source PTS. Current evidence is linked above; raw VideoView remains approximate. No thumbnails/waveforms/cache, moving parity or qualified realtime/physical scrub-performance claim. |
| F04 | Crop, rotate, mirror, position, scale, alignment, fit/fill, source orientation | **Partial** — reversible crop, quarter-turn rotation, mirrors, Fit/Fill and position/scale now have selected-segment controls on the complete sequential/retimed graph. Existing explicit canvas stays intact; missing-canvas adoption requires explicit confirmation. Full-candidate review, raw recreation, exact Undo/Redo and focused native preview/output checks are integrated without a new schema. Arbitrary-angle/animated transforms, a full visual/device matrix and whole-feature qualification remain unclaimed. |
| F05 | Standard/custom aspect ratios and solid/image/blurred backgrounds | **Partial** — explicit 16:9/1:1/9:16 canvases and named opaque solid backgrounds share rendered interpretation and atomic persistence. Null canvas preserves legacy sizing; no custom dimensions, image or blurred backgrounds. Current profile/screenshot qualification is tracked above. |
| F06 | Keyframes for transforms, opacity, effects, masks, and audio; copy/delete/retime | **Planned** — no keyframe model or editor; no evidence. |
| F07 | Editable easing and original in/out/loop animation presets | **Planned** — no animation engine or presets; no evidence. |
| F08 | Editable transitions with source handles and short-clip behavior | **Partial** — stable fixed0.2s/six-frame source-handle dissolve, unchanged duration/hard-cut audio and exact native preview/history/service output; approved3-role profile now combines independent PiP/four-audio without losing layers. Current720p30/NORMAL/monotone limits apply. Editable duration/other transitions and full device/feature qualification remain incomplete. |
| F09 | Constant/curved speed changes with correct timing and pitch policy | **Partial** — selected-segment0.5x/1x/2x, explicit gap-free downstream movement, natural-pitch source sound, unchanged project-clock title/music and strict invalid-range rejection. Rational mappings, reversible history, protected migrations and shared native hold/drop/PCM/export exist; scoped fixtures pass both APIs. Broader native stereo/rotation stability is still open. No arbitrary/curved rates, pitch preservation, interpolation or whole-F09 completion. |
| F10 | Reverse, freeze, still extraction with bounded-memory processing | **Planned** — no reverse/freeze/still extraction; no evidence. |
| F11 | Genuine optical-flow slow motion and motion blur, distinct from frame duplication | **Planned** — no optical-flow model/effect; no evidence. |
| F12 | Animated shape/linear masks, feathering, inversion, compositing | **Planned** — no mask graph; no evidence. |
| F13 | Chroma key with picking, threshold, spill control, edge refinement | **Planned** — no keyer; no evidence. |
| F14 | Temporally consistent subject segmentation, cutout, replacement, correction | **Excluded** — subject-segmentation AI is outside the roadmap; no model, service, implementation, or evidence. |
| F15 | Motion/object tracking, attachable graphics, loss indication and correction | **Planned** — no tracker; no evidence. |
| F16 | Stabilization with crop and quality controls | **Planned** — no stabilizer; no evidence. |
| F17 | Subject-aware aspect-ratio reframing with editable decisions | **Excluded** — subject-aware analysis is outside the roadmap; manual canvas/transform tools are tracked under F04/F05. No evidence. |
| F18 | Adjustable original/licensed filters and user presets | **Planned** — no filters or asset presets; no evidence. |
| F19 | Exposure through vignette adjustments, reset and compare | **Partial** — deterministic linear-BT.709 exposure/contrast/saturation and reset now support the selected segment without changing neighbours. Shared native preview/export and exact history are retained. The legacy one-clip Compare remains; selected-only Compare is not exposed. Focused patch evidence is linked above, not a full color/device matrix. Advanced grading, vignette and animated adjustments remain undelivered. |
| F20 | HSL, curves, LUT import, scopes and documented color behavior | **Planned** — no grading/scopes; no evidence. |
| F21 | Original blur/glow/glitch/film/distortion/lighting effects and stacks | **Planned** — no effects engine or presets; no evidence. |
| F22 | Opacity and documented blend modes with correct alpha/color-space math | **Partial** — bounded normal-alpha PNG composition and opacity0..1 share preview/export geometry, color and premultiplication rules. Native opacity0/.5/1, edges/order/timing fixture passed. No advanced blend modes, generalized layer engine or full-feature qualification. |
| F23 | Distinct denoise, enhancement, upscaling, deblur, relight, flicker reduction | **Planned, non-AI candidates only** — deterministic processing is deferred beyond M5; learned enhancement/upscaling/relighting is excluded. No tools or evidence. |
| F24 | Reversible portrait adjustments and tracked reshaping without identity profiles | **Planned, manual candidates only** — manual adjustments are deferred beyond M5; AI portrait analysis/reshaping is excluded. No portrait tools, biometric storage, or evidence. |
| F25 | Rich text, imported/licensed fonts, Unicode/RTL, fallback, styling | **Partial** — one static user-written project-clock title with system sans-serif NORMAL/BOLD, basic RGB/alignment/box controls, shared native Unicode/BiDi shaping and actual rendered preview/export. Atomic title/history and truthful UNKNOWN fallback/native raster proof are integrated; exact current verification is tracked above. No imported-font library, rich spans, animations or cross-device font-identity promise. |
| F26 | Animated titles and original editable presets | **Planned** — no title renderer/presets; no evidence. |
| F27 | Rights-cleared stickers/emoji/graphics with transforms and keyframes | **Partial** — three user-imported static PNGs, <=1024px/side and4MiB each, rights confirmation, timed project-clock geometry/opacity/order/visibility, reversible persistence and real service rendering. No pack/catalogue, emoji shaping, arbitrary formats, animation, keyframes or branding-as-stickers. Final-build repeat remains unverified after emulator loss; see exact focused evidence. |
| F28 | Manual subtitles; historical on-device speech-caption target excluded | **Partial, manual only** — approved32-cue manual ledger, explicit project timing/shared basic style, raw Unicode/IME recovery, atomic history and shared native burn-in. Nonoverlap/text/frame/canvas limits reject explicitly; full graph and originals remain protected. Current native interval/order/Unicode evidence is linked above. Import formats and full-feature/device qualification remain undelivered; speech recognition/automatic captions stay excluded. |
| F29 | Real word timestamps and karaoke highlighting robust to transcript edits | **Excluded** — automatic word alignment is outside the roadmap; manual per-word highlighting is not scheduled either. No implementation or evidence. |
| F30 | Caption translation and bilingual layouts using licensed local models or funded backend | **Excluded** — model-based translation is outside the roadmap; manual bilingual layouts are not scheduled. No model, backend, or evidence. |
| F31 | Caption styling, batch changes, line breaking, punctuation, merge/split/overlap handling | **Partial** — shared basic style, deterministic wrapping/overlap rejection, explicit caret/project-time Split with ICU grapheme validation and touching-only newline Merge use atomic whole-ledger review/Undo/Redo. Current focused evidence is linked above. No mixed per-cue overrides, selected batch operations, gap-filling merge, automatic punctuation or inferred word timing is delivered. |
| F32 | Editable transcript and reversible silence/filler removal with preview | **Excluded** — transcript/semantic editing is outside the roadmap; no transcription, silence analysis, or evidence. |
| F33 | SRT/WebVTT import/export and burn-in with format limitations | **Partial** — bounded UTF8/BOM plain SRT/WebVTT import with line/cue diagnostics and explicit ledger replacement, separate service-owned sidecars with visible style loss/nearest-ms ties-up rounding, and existing native cue burn-in. Unsupported markup/settings/identifiers/collapsed output cues reject instead of losing content. Current split-run codec/journal/service/actual-file evidence is linked above; richer constructs and whole-feature/provider qualification remain absent. |
| F34 | Teleprompter with scroll, mirror, readability, interruption recovery | **Planned** — no teleprompter; no evidence. |
| F35 | Multitrack audio edit/mix, gain, fades, envelopes, ducking, normalization, clipping protection | **Partial** — source sound, optional default-muted PiP sound and two independent imported48kHz AAC-LC slots share gain/fades/clipping/PCM/Listen/service clocks. Actual short two-visual/four-audio reference verifies all four carriers/51 frames/81,600 samples. Whole sources/project remain<=10 seconds; ten-minute/physical qualification, envelopes/ducking/normalization, recording and library remain undelivered/unverified. |
| F36 | Voiceover with permissions, latency/monitoring, interruption recovery | **Partial (Corto Studio only)** — the explicit *Record voice* action requests `RECORD_AUDIO` after an in-app rationale, records an app-private take and keeps an interrupted take with a Discard action, never resuming automatically. Unit-tested; not exercised on a device in this generation. No route/latency/monitoring qualification, no physical-device evidence, and the legacy editor has no recorder. See the [Studio README](../studio/README.md). |
| F37 | Searchable redistributable music/SFX with export rights | **Planned** — no library/assets; no evidence. |
| F38 | Extract/detach ordinary unprotected video audio with timing | **Planned** — no audio-only export/detach flow; no evidence. |
| F39 | Beat/onset analysis, editable markers, synchronized edits | **Planned** — no beat detector; no evidence. |
| F40 | Voice effects, pitch/formant, tempo, pitch-preserving stretch | **Planned** — no audio DSP; no evidence. |
| F41 | Noise, speech and echo reduction with strength/compare | **Planned, non-AI candidates only** — conventional DSP is deferred beyond M5; learned speech enhancement is excluded. No effects or evidence. |
| F42 | Licensed vocal/instrumental/source separation | **Excluded** — source-separation models are outside the roadmap; no implementation or rights/device evidence. |
| F43 | Offline TTS with supported voices, pronunciation, pacing, timeline placement | **Excluded** — speech synthesis and voice packs are outside the roadmap; no implementation or evidence. |
| F44 | Consent-based personal voice creation/cloning for authorized speakers | **Excluded** — voice creation/cloning is outside the roadmap; no model, consent workflow, or evidence. |
| F45 | Still-image editing with crop/rotate/resize/adjustments/overlays and preserved original | **Planned** — app accepts video only; no photo editor; no evidence. |
| F46 | Distinct photo cutout, replacement, removal, healing and inpainting tools | **Planned, manual candidates only** — deterministic photo tools are deferred beyond M5; model-based removal/inpainting is excluded. No photo pipeline or evidence. |
| F47 | Reversible portrait retouching without compulsory upload or identity profiles | **Planned, manual candidates only** — deterministic retouching is deferred beyond M5; AI portrait processing is excluded. No implementation or evidence. |
| F48 | Restoration/enhancement/colorization/relighting with generative limits disclosed | **Excluded** — restoration/generative enhancement is outside the roadmap; no tools, models, or evidence. |
| F49 | Generative fill/expansion/replacement/stylization with licensed models and resource disclosure | **Excluded** — generative image editing is outside the roadmap; no generator, service, or evidence. |
| F50 | Collage/layout/thumbnail/cover/product graphics | **Planned** — no design workflow or templates; no evidence. |
| F51 | Slideshows, pan/zoom, transitions, music, selectable covers | **Planned** — no still-image/slideshow workflow; no evidence. |
| F52 | Versioned templates with replaceable slots, timing, crop, transitions, effects, beat alignment | **Planned** — no template schema or assets; no evidence. |
| F53 | Template discovery/import/export/sharing and moderated publishing | **Planned** — no feed/service/moderation; no evidence. |
| F54 | Rights-cleared stock media/graphics/content packs with search and license data | **Planned** — no asset library; no evidence. |
| F55 | Script/idea assistance through supported local model or funded service | **Excluded** — AI writing assistance is outside the roadmap; no model, backend, or evidence. |
| F56 | Editable script-to-video assembly with licensed media, narration, captions and music | **Excluded** — script-to-video generation is outside the roadmap; no workflow, assets, or evidence. |
| F57 | Audited text-to-image generation with settings/cancel/resource needs | **Excluded** — image generation is outside the roadmap; no model or evidence. |
| F58 | Genuine text/image-to-video generation with measured device/service limits | **Excluded** — video generation is outside the roadmap; no model, backend, or evidence. |
| F59 | Long-video highlights using scene/speech analysis, editable choices and reframing | **Excluded** — automatic highlight selection is outside the roadmap; no analysis or evidence. |
| F60 | Licensed, consent-respecting avatars with transparent AI labeling | **Excluded** — AI avatars are outside the roadmap; no model, service, consent workflow, or evidence. |
| F61 | Translation, dubbing, alignment and supported lip sync with editable results/errors | **Excluded** — automatic translation/dubbing/lip sync is outside the roadmap; no model, service, or evidence. |
| F62 | Temporally coherent video restyling/generative extension | **Excluded** — generative video editing is outside the roadmap; no generator or evidence. |
| F63 | Scene detection, organization, editable rough cuts without overwriting manual work | **Planned, non-AI candidates only** — deterministic analysis is deferred beyond M5; learned/semantic scene selection is excluded. No analysis or edit-command history; no evidence. |
| F64 | Transactional drafts/autosave/reopen/process-death recovery/schema migration | **Partial** — record21/content13 protects `.v20`, journal12 protects `.v11`; job5 protects exact `.v4` and verified completion receipts. Separate delivery1 READY/chooser state never auto-launches or edits graphs. Approval11/workspace4 retain source/service ownership; older cold/ENOSPC/physical gates stay generation-specific. |
| F65 | Names, duplication, folders/tags/search, relinking and portable archives | **Partial** — list/reopen, reversible revision-checked one-clip relink retaining node identities, and metadata-only deletion. Source accounting includes current/undo/redo content and v1/v2/v3 recovery copies, preserving shared/uncertain grants and original bytes. Multi-clip relink UI, rename/duplicate/folders/tags/search/archives remain absent; physical-provider qualification is open. |
| F66 | Optional encrypted cloud backup, retention, deletion, conflict handling | **Planned** — no cloud service or encryption design; local editing works without network. |
| F67 | Optional workspaces, sharing, review, revocation, versions, conflict-safe collaboration | **Planned** — no collaboration service; no evidence. |
| F68 | Photo-picker/scoped-storage import with persisted grants or copies and explicit errors | **Partial** — request-bound second-video append now journals URI/flags/previous grant ownership before acquisition/probe and retains history-owned access. Existing video/M4A/PNG access, metadata/fingerprint checks and explicit recovery remain. Current actual picker/recreate/Undo/Redo/service evidence is linked above, not a refreshed physical/provider matrix. Photo import/copy strategy remains absent. |
| F69 | Adaptive preview, thumbnail/waveform caches, proxies, bounded storage, original-quality export | **Partial** — bounded sample streaming with a 32 MiB per-buffer cap, approved-content checks, output sync and read-back of every compressed sample's hash/timing before completion. Small-resolution outputs are independently decoded, including a ten-minute reference. No adaptive cache/proxy policy, physical large-media performance baseline or broad comparison corpus. |
| F70 | Supported resolution/FPS/bitrate/codec controls, including hardware-supported 1080p and 4K/60 | **Partial** — COPY, bounded SDR RENDER through combined-profile approval11 and SIDECAR retain immutable service ownership and checked fresh/alias/readback/cancel/cleanup. Short complete three-role/four-audio output is independently decoded on exact frozen generations. Arbitrary profiles/codecs/quality, full-envelope/device qualification and4K/60 remain unclaimed. |
| F71 | Validated HDR/wide-color/high-bit-depth paths and intentional SDR/error handling | **Partial** — explicit narrow SDR validation/rejection policy; HDR and unsupported color/timing are errors, never silent SDR conversion. No HDR/wide-color/high-bit-depth rendering or qualified conversion/output path. |
| F72 | No compulsory application watermark/end card in any export | **Partial** — current sample-copy path adds neither; no text/effect/template/AI exports exist. No complete export-path audit. |
| F73 | MediaStore saving and Android sharing; authorized direct integrations only | **Partial** — verified SAF/chooser plus idempotent gallery copying with service-owned pending rows, exact descriptor/SHA checks, publication/cleanup reconciliation and no overwrite. Separate host8, API36 transport/widgets30/31 plus corrected MIME1/1, collision1/1 and final actual UI-to-gallery native1/1 verify six frames/9600 PCM frames, recreation/repeat reuse and released ownership. Actual receiver OS grants, process-death/API29/physical/provider/full M5 and direct integrations remain unqualified. |
| F74 | H.264/AAC MP4, validated added formats, WAV/M4A/images/GIF/subtitles/projects | **Partial** — GOP copy remains; bounded rendered AVC/AAC passed exact frame/cut/orientation/actual-preview and native mono/stereo/first-tail/clock checks on APIs 29/36. Canonical MP4 edits are validated independently of API-29 raw metadata. Old failures remain historical; no long-rendered/full-envelope or added-format qualification. |
| F75 | Explicit offline/online behavior and local tools working offline | **Partial** — no application network permission/service/account/model path. In addition to frozen alpha corpus evidence, the bounded M3 actual-UI import/edit/title/music/save/reopen/service-export flow passes on API29/36 with six airplane/no-network checkpoints, original hashes and independent complete-output proof. This qualifies local fixture providers/profile only, not a complete physical-provider/offline distribution audit; model management remains excluded. |

## Next acceptance work

Follow the [release roadmap](release-roadmap.md): M1 distribution qualification remains open. M2 now has durable sequence and headless command foundations; the next dependency is a reviewed shared preview/export renderer feasibility package, with no dependency selection assumed. Keep multi-clip tools gated until rendering parity is qualified; separately approve any duration-changing trim/ripple/gap semantics. M3 completes import → trim → text → audio → reopen → export; M4 adds layers/manual subtitles and M5 qualifies the beta. AI targets remain excluded. Record measured checks and never upgrade a whole feature because one subset passed.
