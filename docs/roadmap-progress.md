# Roadmap completion

Updated: 2026-12-07. Development version: `0.1.0`; historical internal candidate: `0.2.0-alpha01`; current Studio-only Play handoff: `0.2.3`/code6.

## Creative expansion under verification (2026-12-07)

**Final handoff:** signed0.2.3/code6 is built and verified with the existing
upload key. Final release lint has0errors/141warnings; bundle/signature/
identity/noFGS/Classic-discard and64-bit static16KB checks pass. The final
signed APK updates in place, preserves old/styled draft bytes before launch,
backs up the exact oldschema3 draft on its first real edit, saves Fade through
white on nonzero-offset clips, restores grid/Circle reveal after reopening,
and exports that combined graph to348 decoded720p30 frames/11.6s with audio
within one video frame. Originals retain their SHA256. Use
`app/build/outputs/play/0.2.3/release-verification.json` and the creative ZIP;
the initial signed generation remains separate. No Play upload, commit,
physical/full-regression or16KB-runtime qualification was performed.

The user requested working transitions, at least 10 transition choices and
10–15 researched video effects, followed by another signed build. Three owners
are delivering 12 transitions, 15 deterministic styles and six additional
original color looks. Multi-panel styles repeat the selected clip; focus blur
uses a fixed central region, not subject recognition.

The coordinator reproduced a hidden-Apply/pending-selection path in signed
0.2.2: selecting Wipe left and closing left Cross-dissolve saved. The new fixed
Apply & preview footer distinguishes pending/applied state, seeks to the join
and offers replay. Missing source handles require explicit, undoable trimming
confirmation, with main-video shortening disclosed; originals remain unchanged.
Typed styles use Studio schema 4 with older-schema defaults and invalid-version
load/save/preview/export rejection.

Final focused coordinator checks pass: draft34 plus1 Windows symlink skip,
Help3/3, transition presentation9/9, native controls3/3 and debug assembly.
The earlier Help search wording fixture is corrected and rerun. The effects
native cohort passes4/4, all15 visible/zero/strength/deterministic and trimmed2x
preview/export with320 decoded frames; worst mean RGB/channel error5.63<=12.
Initial codec-fixture failures are preserved separately. The transition boundary/transform and
Cross-dissolve paused parity checks passed in a fresh native context, but the
playback observation captured five frames against a required ten. Initial
decoder-ownership failures and this incomplete all-12 run remain recorded in
`studio-media/build/reports/transition-12-native`; assertions are unchanged.
The corrected all12 transition proof passes24 type/layer-parity cohorts,
plus boundary/transform and focused parity1 checks, with15..28 playback frames.
The initial signed0.2.3 export decodes348frames/11.6s with audio within a frame.
A directly coupled older-schema byte-backup gap was fixed before handoff:
draft35passed/1Windows skip and domain21/21 plus debug assembly pass.
The final same-key rebuild/signed smoke is tracked separately from that
initial signed cohort, which remains archived.
Historical failed/test-fixture cohorts are not relabelled as current passes.
This bounded user authorization does not close N5, physical/provider,
performance, general effect stacks or public-release gates.

## Signed Help release (2026-12-07)

At the user's subsequent request, signed0.2.2/code5 with the existing
external upload key, including Help and Rate us. Signed release build/lint
pass with0errors/141warnings. Final AAB identity/signature/bundle structure,
native64-bit/static16KB packaging and absence of Classic/FGS components
are verified. The actual signed APK installs/launches on API36 and opens
the native Help reader offline, returning to home with Android Back.
No rating, Play upload, new key or public rollout was performed.

Use the0.2.2 handoff and its exact checksums; older code3/code4 archives
remain unchanged. Earlier debug feature tests and signed-device smoke are
different evidence cohorts. Full physical/provider/performance/16KB-runtime,
policy and release-approval gates remain open.

## Help and Rate us (2026-12-07)

Studio home adds labeled Help/Rate us actions. Help is a bundled offline
native reader with10 detailed guides and18 solved FAQs, category-scoped
all-word search, expanded articles and saved reader state across recreation.
Rate us explicitly opens the app's Play listing, then a browser if necessary,
with a visible error if neither handles it. No automatic review prompts,
rating gate, new SDK, network/FGS permission, Activity, store schema or export
change is added. Closing Help preserves projects.

Coordinator owned UI/rating integration; one content engineer owned guide
content/search tests (F75/F03). Focused JVM17/17 and debug/test APK builds
pass. Initial native5/6 had a test-locator ambiguity; corrected affected
help1/1 passes, with earlier rating4/home1 results retained as their own
cohort, not a new whole-suite pass. The installed app also passes a bounded
airplane-mode/200% text reader smoke. See
[exact evidence](architecture.md#studio-help-and-rate-us-2026-12-07).
No new signed release, publication or CI was performed. Existing signed
0.2.1 artifacts do not contain this later feature; physical/TalkBack and
broader release checks remain separate.

## Studio-only package (2026-12-03)

The user removed Classic and its foreground-service features rather than
submitting evidence videos for them. The Activity/menu/navigation hook, both
services, allFGS permissions and notification permission are removed.
Release shrinking checks the old Activity/services are discarded without
optimizing/obfuscating Studio. A release manifest guard checks the declared
surface. Existing stores/originals/grants remain; no draft conversion or
destructive migration occurs.

Current targeted home JVM12/12 and nativehome1/1 pass; signed0.2.1/code4
shrink-only builds and artifact checks are recorded in the
[Studio-only handoff](google-play/studio-only-release.md). Final signed UI
export/gallery save and independent240frame/8,000,000us audio decode pass.
Initial optimized-generation decoder/render failures and separate upgrade
cohorts remain explicit, not relabelled. The local policy is updated; its
Cloudflare refresh is blocked by expired OAuth and is not claimed deployed.
Exact final-generation evidence remains separate from historical passes.
Old code3 bundles still require their old declarations until replaced in
the relevant Play tracks. No Play upload/rollout or broad/N5 qualification is
performed as part of this package.

## Signed Google Play handoff (2026-12-02)

At the user's explicit request, prepared an externally upload-signed AAB and
direct-install APK, preserving`org.libreframe.app`. The separate Play release
flag selects0.2.0/code3 and fails closed on missing/partial signing credentials.
Private signing material stays outside the repository and submission ZIP,
with current-Windows-user ACL/DPAPI protection and backup guidance.

The [submission kit](google-play/README.md) includes six actual release
screenshots, supplied logos/store artwork, English listing/notes, draft
privacy HTML, Data safety/permissions/IARC/FGS guidance and dated official
Google sources. Coordinator owned signing/build/screenshots; one publishing
engineer owned policy research/documents. No upload, deployment, commit or
hosted CI was performed.

Current release checks: signed build/lint0errors/141warnings, bundletool/JAR/
APK signature and identity checks,16KB ZIP and all64-bit ELF LOAD/RELRO
checks (plus3 focused checker cases), install/cold launch and an actual8s
720p30 cross-dissolve/title UI export saved to gallery and externally decoded
to240frames/8,000,000us audio. See [exact identities/evidence](google-play/release-verification.json).
The emulator has4KB pages, not a16KB runtime qualification.

This is a **testing-first signed candidate**, not production/public-policy
approval. Contacts/privacy hosting and in-app policy access, rights,
audience/IARC, FGS demonstration links, Play account/package decisions,
physical/provider/performance/16KB-runtime and the full release gates remain
open. Older unsigned/debug qualifications are not relabelled as its passes.

## Completion boundary and next phase

The **current schema-4 alpha engineering checks are verified**, not a signed alpha or public-release approval. A coherent `0.2.0-alpha01` generation passed 64 units, all 106 tests per API, real recovery/storage and current media/offline checks. Unsigned candidate provenance is recorded separately from those installed debug APKs. The old 20/77/125-input evidence remains historical. Public N5/M1 physical and external release gates remain open.

**Engineering track: bounded M3/M4 editing delivery.** The user approved automatic continuation through dependency-ready internal packages. Remaining M1 distribution work, signing, release approval and CI are non-blocking. Technical fidelity, data-safety and dependency decisions still gate consumers; do not repeat completed N5 solely because release gates remain open. Completed subsets do not qualify an entire milestone.

**Separate release track:** physical low-memory/midrange workflows, broader provider/storage/performance checks, approved signing/update proof, clean release provenance and legal/policy clearance remain open. No release gate is waived.

## Development cadence: feature-first debug delivery (2026-11-03)

- The user explicitly stopped repeated early-phase regression/hardening
  campaigns. Default validation is the smallest related tests and a debug
  build, with a focused device/render check only when the change needs it.
  Full suites, dual-API sweeps, stress/recovery repetitions and visual matrices
  are deferred, not prerequisites for every next feature.
- Current native-stability work delivered bounded durable failure causes,
  stage/track/PTS receipts and two proven preview cancellation fixes:
  player-owned playback-loop identity is available before graph discovery;
  flush/pending queries require actual input registration. Ownership remains
  protected until real stop/release acknowledgement.
- The frozen native-stability generation passes **113/113 integrated API36
  checks** under `app/build/reports/native-stability/generation6-api36-integrated-final/`.
  This does not imply an API29 pass or close the older intermittent
  rotation/stereo causes. The additional API29 sweep and broader hardening
  are **deferred by user direction**, not silently passed.
- Resume the user-facing queue: one bounded local graphic/overlay slice after
  its necessary asset/layer contracts are agreed. Keep remaining native
  stability findings in the backlog unless they concretely block that slice.
  Protected originals, durable saves, truthful export and actual failures
  remain non-negotiable; signing/release/CI remain separate and non-blocking.

## Corto Studio source-handle transitions (2026-12-01)

The user selected true cross-dissolve, wipe-left and slide-left with source
handles, unchanged timeline length, and matching two-video preview/export.
Studio adds a Transitions tool and join targets, numeric0.1..2s durations,
exact handle maximums, Apply/Remove and undo/redo. Both clips must be1x;
invalidating edits reject with a reason instead of deleting a transition.
Extra source frames supply picture only; source audio keeps its original cut.
Studio schema3 preserves older schema1/2 loading. The Classic editor and
its older fixed-dissolve evidence are unchanged.

- Current focused checks: domain25/25; draft persistence30 passed,1 skipped
  (the Windows symlink test); media35/35. Initial Studio JVM68/69 exposed a
  new test's missing autosave timestamp expectation; the corrected affected
  selector passes6/6 (the other63 remain the earlier cohort). Actual panel/
  timeline UI2/2 and native transition/ordinary-preview2/2 pass on API36;
  app/debug UI APK builds pass. The stricter one-frame container-duration
  gate initially failed on a55ms AAC tail; a supported transition-only muxer
  EOS correction passes the affected native1/1 across all three types:
  container/video/audio exactly4s, decoded audio4.00399s, including final-tone
  checks. The final app was rebuilt, installed and cold-launched on API36.
  Earlier cohorts retain their own generations; the older70ms allowance is
  not passed off as meeting the strict gate. Exact limits and APK identities
  are in the architecture link below, not transferred from older APKs.
- Owners: coordinator (controls/integration), domain/data engineer, media
  engineer. Skills: F08/F01/F03/F22/F35/F64.
- Full F08/M4, broad regression, physical/second-API/performance, N5, signing,
  release and CI remain open/deferred. See
  [architecture](architecture.md#studio-source-handle-transitions-2026-12-01)
  and [Studio usage](../studio/README.md#transitions-between-videos).

Next bounded candidate: seam-only audition looping and additional directional
variants, separately prioritized; no transition-pack catalogue is implied.

## Corto Studio stickers and pictures (2026-11-06)

The user asked to add stickers (bundled Corto stickers or imported ones) and
pictures to a video "in the same way that text can be added". Studio now has a
**Stickers** tool (chips: Corto, Import, Picture, Opacity, Animation). Each sticker or picture is a timed virtual clip (3 s by default) on its
own sticker lane (up to 4, above overlays and below text), placed at the
playhead, moved, pinched and twisted in the preview with the same handles as
text, and given opacity and fade/slide/pop in-out animation; the existing Split,
Trim and Delete tools and Adjust's rotate/flip work on it, all through the
undoable command stack. The 14
bundled stickers are the owner-supplied Corto mascot poses; *Import* reads a
PNG/WebP/any image through the document picker and *Picture* uses the Photo
Picker, keeping a persisted read grant without copying the file. Preview and
export share one Media3 `OverlayEffect` bitmap path. Project drafts move to
schema 2 (version 1 still opens; older builds keep and refuse version 2).
Details: [Studio README](../studio/README.md).

- Checked, API 36 emulator only: JVM `:studio` 626 (adds
  `EditorViewModelStickerTest` 14 and sticker action-bar/timeline tests),
  `:studio-data` 142 (1 symlink test skipped on Windows), `:studio-domain` 235,
  `:studio-media` 147; `:studio` instrumented sources compile. Manual: an
  existing version-1 project opened; a Corto sticker was added, dragged and shown
  in the preview with handles on its own lane; a photo was added through the
  Photo Picker at its own aspect ratio; a 1080p H.264 export logged
  `graphics=2`, and a frame decoded from the file at 1 s shows the picture over
  the sticker at the previewed positions, both gone after their 3 s.
- **Open or deferred, not passed:** the Studio instrumented suites on this
  source, the *Import* document-picker flow and the Opacity/Animation panels on
  a device, pinch/rotate gestures on a real touchscreen, TalkBack, large pictures
  and many-sticker performance, API 26-35 and physical devices. Release rights
  for using the mascot artwork inside exported videos are not cleared. Signing,
  release approval and CI remain open and non-blocking.

## Corto Studio becomes the main entry, with a projects home (2026-11-06)

The user asked for Corto Studio to be the editor the app opens into, because the
existing project list "doesn't look good at all". The launcher now opens
`StudioHomeActivity`: a dark Compose home with a **New project** card and an
adaptive grid of project cards (cover frame, canvas, length and clip count, name,
last edit; Open, Rename, Duplicate, Delete with confirmation). Studio moves from
one draft to a multi-project library (`ProjectLibrary`, `JsonProjectLibrary`, one
atomic JSON draft per project folder). The legacy Views editor and its projects are
unchanged and stay reachable as **Classic editor** from the home's menu; its *Open
Corto Studio* button returns to the home. This supersedes "opens from the project
list" in the entry below. Details: [Studio README](../studio/README.md#projects-home).

- Data safety: the earlier single Studio draft is copied into the library,
  verified by reloading and only then removed (a marker records completion).
  Damaged files are listed as damaged and kept aside, and files from a newer
  Corto are left byte-identical; neither can be opened, renamed or duplicated.
  Delete never touches original videos, music or exports. An untouched new
  project is not saved. Voice recordings are pruned only when every project
  reads cleanly.
- Checked, API 36 emulator only: JVM `:studio` 608, `:studio-data` 142 (one
  symlink test skipped on Windows), `:studio-domain` 218; instrumented
  `StudioHomeInstrumentedTest` and `StudioActivityLaunchInstrumentedTest` 2/2;
  merged manifest (single launcher, `MainActivity` no longer exported); manual
  draft migration, New project → picker → card with cover, no empty card after
  cancelling the picker, reopen, duplicate and the Classic editor round trip.
- **Open or deferred, not passed:** the other Studio instrumented classes on
  this source, landscape/tablet home on a device, TalkBack and 200% text, API
  26-35 and physical devices. Classic projects are not imported into Studio;
  deleting a project does not release its URI grants; moving the launcher can
  drop an existing home-screen shortcut. The `RECORD_AUDIO` policy change below
  still needs confirmation. Signing, release approval and CI remain open and
  non-blocking.

## Corto Studio Compose editor (2026-11-06; additive engineering preview)

The user asked for a CapCut-style single-screen editor: multi-track timeline,
trim, split, overlay/PiP, text, multi-track audio, colour/speed tools, a
60-minute cap, autosave and Media3 export. It is delivered as four new modules
(`:studio-domain`, `:studio-data`, `:studio-media`, `:studio`) beside the
unchanged Views editor and opens from the project list. Because the request is
explicit and additive, it is not the *incidental* Compose/Room migration that the
phase prompt and design contract rule out; the M1 decision to keep Views and
`AtomicFile` stands for the legacy editor. Hilt was skipped (AGP 9 built-in Kotlin
versus KSP/kapt) for a manual container, and Studio drafts are atomic JSON, not
Room. Architecture, limits and verification: [Studio README](../studio/README.md).

- Delivered in Studio: immutable project/track/clip model, 200-step command
  history and a hard 60:00 cap; trim, split, move, reorder, duplicate; magnetic
  snapping; PiP and text with on-preview handles; per-track and per-clip audio
  with waveforms, extract, import and Record voice; nine colour adjustments, ten
  presets and speed; draft autosave; bounded thumbnail/waveform caches; and a
  Transformer export of the full layer stack with progress, cancellation and
  error reporting.
- Platform limits found and recorded, not hidden. Media3 1.11.1's multi-input
  video graph gave no frame after a seek, so the preview draws one video layer
  (overlays are export-only and the preview says so) while export builds the
  multi-layer composition; Screen/Multiply blends are unavailable. A resized
  `SurfaceView` showed a black or cropped picture (fixed buffer per aspect
  ratio). A rebuild that overlapped an old player's release hit Media3's fixed
  500 ms release timeout, a fatal `CompositionPlayer` error: rebuilds are now
  serialised and the owner replaces a failed engine, at most three per 30 s.
- Shared build edits outside the Studio modules: `settings.gradle.kts` includes
  the four modules, the root build declares the Android library and Kotlin
  plugins, and `:app` depends on `:studio`. The runtime-notice task now lists
  Maven components only (project modules have no POM); it is wired to every
  variant and its debug output lists the new Compose, serialization and Media3
  libraries. The `packageAlpha` source manifest now includes `studio*/src/**`
  and `studio*/build.gradle.kts`.
- Checked on the final source, API 36 emulator only: 1,049 JVM tests (domain 218,
  data 108, media 135, studio 588), 20/20 media-engine, 5/5 data-service and
  34/34 UI instrumented tests, seven clean swipe-then-Undo runs on a heavy clip,
  and a deliberately unreadable source (one failure, three bounded engine swaps,
  no crash, recovery on the next edit).
- **Open or deferred, not passed:** API 26-35, physical devices, TalkBack, 200%
  text, HDR, 4K/H.265, hour-scale and stress runs, release minification, a
  `packageAlpha`/release build with the Studio sources, the on-device Audio,
  Export and Text flows, and a re-run of `LayeredCompositionSpikeTest` (one
  export assertion plus six logging probes; the production export test covers
  the same claim and did run). The rapid-edit instrumented test checks the end
  state only. Frame-rate chips do not show the effective rate, and a panel on a
  short phone crowds the preview.
- **Policy change to confirm:** Studio declares `RECORD_AUDIO` and an optional
  microphone feature for the explicit Record voice action, requested only after
  an in-app rationale (F36 is Partial in Studio only; the legacy editor has no
  recorder). The merged manifest differs from earlier qualification builds, so
  that evidence is not transferred. Signing, release approval and CI remain open
  and non-blocking.

## M5 idempotent gallery-copy delivery (2026-11-05; bounded F73 delivered)

The user approved idempotent copying of a verified completed MP4: preserve the
SAF original, never overwrite another file, and reuse the verified gallery result
for repeated Save on the same export. Core/UI implementation now includes
service-owned durable pending MediaStore rows, exact descriptor/hash readback,
publication reconciliation and explicit interruption/cleanup. Insert-to-journal
recovery uses an exact owned operation token, never broad row deletion.

- Host8/8 and debug pair assembly pass. API36 transport/widgets30/31 and the
  corrected MIME fixture1/1 remain distinct cohorts on an unchanged app.
- Added same-name/different-job collision1/1: fresh second row/name, unchanged
  first row/full SHA and idempotent repeat-save reuse.
- Pending catalog size0 no longer substitutes for or defeats mandatory exact
  descriptor stat/full bounded read/SHA verification. Wrong actual bytes reject.
- Final actual UI/export/copy/query/decode/recreation/idempotency1/1 passes
  API36 in19.501s: six video frames/9,600 PCM frames, exact completed/gallery
  hash, one saved row/operation across repeated Save and real recreation,
  unchanged originals/journals and released worker/service ownership.
- Earlier competing-run and exclusive harness hangs remain retained. JVM
  captures localized the latter to ActivityScenario's idle barrier; bounded
  actual lifecycle observation fixes only this test, leaving the app unchanged.
- [Exact evidence/gates](architecture.md#m5-idempotent-gallery-copy-delivery-2026-11-05-bounded-f73).
  Real process-death, physical/API29/provider/performance, full F73/M5 and
  signing/release/CI are not newly passed.

## M5 completed-output sharing (2026-11-04; bounded F73 delivered)

- Added exact completed-MP4 sharing, service-owned completion receipts,
  read-only URI/hash/current-job preflight and a grouped accessible delivery
  tray. No project-source URI/private path/excess grant is shared.
- Job5 protects exact `.v4`; separate Atomic delivery schema1 stores
  READY/CHOOSER_OPENED/UNAVAILABLE without edit-graph changes. No automatic
  relaunch; chooser opened is not remote delivery, and cancel leaves export
  COMPLETE. Older receipt-free jobs are not retroactively called verified.
- Coherent host12/12/debug pair/API36 focused34/34 pass in64.155s. Actual
  six-frame/9,600-sample service output has exact receipt SHA and decoded
  timing; one intercepted chooser has exact URI/MIME/ClipData/READ-only
  flags, cancel/no-relaunch behavior and unchanged source/output hashes.
- [Exact evidence/limits](architecture.md#m5-verified-completed-output-sharing-2026-11-04-bounded-f73).
  Receiver OS grants, API29/physical, MediaStore/gallery, full F73/M5 and
  release/CI remain open. Gallery copy/duplicate policy is a separate package.

## Combined compositor continuation (2026-11-04; bounded M4 reference delivered)

- Implemented the user-approved three-video-role/one-encoder combined fixed
  dissolve plus independent PiP/four-audio profile. Same original B retains
  distinct base/PiP clocks; existing4-media/3-PNG/byte/duration caps remain.
- Record21/content13/exact `.v20`, full metadata-safe approval11 and typed
  layered reviews; journal12/workspace4/job4 unchanged. Transition removal
  retains multiclip PiP/audio; legacy two-input shader/profile remains isolated.
- Initial host32/33, affected shader10/10, initial data/widget/current-reader15,
  later metadata6 and final affected alias+actualUI/service2/2 are distinct
  cohorts, not one invented complete-suite pass. Actual failures/corrections
  remain visible; only affected selectors reran.
- Final true Review/timeline frame18 shows A700000/base-B200000/PiP-B500000us.
  Complete history/recreation/removal and service output verify51 video frames/
  81,600 PCM samples, scene2/3<=8, ink0/2<=14, exact PCM hash, four-audio
  gains<=0.264dB/0.5dB and base/PiP<=50ms A/V. Native decoder peak3/encoder1
  and original hashes/released ownership pass.
- [Exact evidence/limits](architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference).
  Full features/M4 remain partial; locks, long/physical/API29 and release gates
  are not newly passed. Independent dependency-ready M5 work may proceed.

## Four-audio continuation (2026-11-04; bounded F35 delivered)

- Implemented the user-selected **base + optional PiP + two imported tracks**.
  PiP defaults muted; both imported slots keep independent IDs/source ranges/
  placement/gain/fades. Existing visuals/base defaults/other slot remain intact.
- Shared full-mix PCM/Listen/service pipeline, record20/content12/exact `.v19`,
  journal12/exact `.v11` with immutable slot-bound picker, approval10/native
  proof2 and declared workspace4. Job4 and two-video-decoder bounds remain.
- Host24/24 and debug pair pass. Original device28 has27 passes including
  the actual four-lane workflow and1 unpublished-fixture failure. Only that
  corrected fixture reruns1/1; production APK stays identical. Both test/source
  generations are retained; no fabricated final28 or broad regression claim.
- Actual controls/picker/raw recovery/Listen/history/service output independently
  verifies51 frames/81,600 samples, scene3/ink2 against8/14, exact PCM hash,
  all four lane carriers (eight channel checks)<=0.264dB/0.5dB, base/PiP A/V
  within50ms and unchanged originals/released ownership.
- [Exact evidence/limits](architecture.md#four-audio-reference-profile-2026-11-04-bounded-f35).
  Full M4 remains partial: combined dissolve/PiP, locks, ten-minute/physical/
  second-API and release qualification are not newly passed.

## Production PiP-first continuation (2026-11-04; bounded F02 delivered)

- Implemented the user-approved one NORMAL base plus one silent independent
  upright720p30 overlay, with source handles/placement/box/opacity and unchanged
  duration. Existing base picture/sound/music/three PNGs/caption/title remain.
  Two native video decoders/one encoder, no simultaneous dissolve.
- Record19/content11 preserves exact `.v18`; journal11 protects `.v10` and
  request-bound URI grants. Approval9 is full-graph/offline-safe; job4 remains
  service-owned with shared checked transfer/cleanup and all-source accounting.
- Initial host29/30 plus affected fixture1/1, mapping10/10, device metadata22,
  actual accessibility/recreation/history regressions and final complete
  UI/service1/1 retain distinct generations. No repeated broad qualification.
- Fixed real readiness/restoration, source-clock and history-routing issues.
  Final actual UI/service passes190.676s: all51 video frames/81,600 PCM samples,
  review/timeline scene2/ink1, export scene3/ink2, independent PCM hash, gain
  <=0.080dB/0.5dB gate, unchanged50ms A/V, silent overlay and original hashes.
- [Exact evidence/limits](architecture.md#production-pip-first-video-overlay-2026-11-04-bounded-f02).
  Full M4 remains partial: no combined dissolve/PiP, overlay sound/four-audio,
  locks, physical/long-media/second-API or release qualification.

## Production fixed cross-dissolve (2026-11-04; bounded F08 delivered)

- Added stable reviewed Add/Remove, exact Undo/Redo/recreation, record18/content10
  with exact `.v17`, full native approval8 and service-owned RENDER dispatch.
  One0.2s/six-frame visual seam uses original handles; duration/global clocks
  stay fixed and source audio keeps its hard cut. Unsupported graphs reject.
- Existing picture/color, three PNGs, captions/title and music remain intact.
  Review and global timeline show genuine native mixed pixels and both source
  clocks; no single-source label or hard-cut preview fallback.
- Initial host14 and device data/widget14 pass. Actual UI found a real callback
  wiring bug, then an incorrect fixture control assertion. Affected callback
  regression passes; final corrected actual UI/service1/1 passes208.154s.
  Distinct generations are retained, not totalled as a clean final15.
- Independent51-frame/81,600-sample proof: review/timeline scene2/ink0,
  export scene3/ink2, exact prepared/independent PCM hash, gain<=0.080dB/
  0.5dB gate, unchanged50ms A/V, original hashes/resources protected.
- [Exact evidence and limits](architecture.md#production-fixed-cross-dissolve-2026-11-04-bounded-f08).
  Full F08/M4 is partial: fixed upright720p30/NORMAL/two-original profile only;
  live PiP/four-audio, arbitrary durations and physical qualification remain.

| Gate | Actual status |
|---|---|
| Current bounded debug UI/service workflow | Passed on the final APK pair linked above; earlier host/metadata runs retain their own generation |
| Broad/API29/long-media regression | Explicitly deferred; not rerun or newly passed |
| Physical/provider/performance qualification | Unverified; reference devices/providers still required |
| Release-signing/clean release provenance/approvals | Open, owner-dependent and non-blocking for debug work |
| Hosted CI | Deferred by user direction |
| Further dependency-ready internal editing | May continue without claiming N5 or full M4 complete |

## Native dissolve existing editing graph (2026-11-04; prerequisite verified)

- Native rendering now includes current clip picture/color, canvas, three PNGs,
  captions/title and source/music gain/mute/fades without dropping graph data.
  The restricted upright720p30, two-original, NORMAL profile is unchanged.
- Initial combined host35 and corrected affected GL9 are separate runs;
  final persisted XML is9, not a manufactured final36. Debug pair builds.
  Complete native graph1/1 and affected legacy shared-recipe1/1 pass on API36.
- Independent51-frame/81,600-sample proof: preview/export scene2/3<=8,
  ink0/2<=14, matching PCM SHA, gain<=0.5dB, unchanged50ms A/V gate,
  original hashes and released ownership. Two initial native failures and
  their actual fixes remain visible in the evidence.
- [Exact generation/limits](architecture.md#native-dissolve-existing-editing-graph-2026-11-04-verified-prerequisite).
  Automatically integrating the durable fixed0.2s node, complete approval,
  foreground-service dispatch and reviewed inspector next. That production
  package is active, not yet verified; full F08/M4 and release gates stay open.

## Native dissolve source-audio hard cuts (2026-11-04; unexposed)

- Added explicit qualified AAC48mono/stereo hard-cut audio proof/preparation,
  preserving exact baseline source ranges and real samples; no audio handles/
  crossfade or virtual graph edits. Silent constructor retains its old guard.
- Audio stages precede/follow video/GL rather than overlapping native budgets.
  Corrected the new driver's missing production-equivalent measured priming
  normalization;64ms tail/50ms AV/complete-coverage gates remain unchanged.
- Final host28/28 and API36 mono/stereo2/2 pass after initial0/2 and a corrected
  oracle-mode fixture. Each verifies51 frames/five mixtures RGB2/8, exact
  independent PCM hash/all81,600 samples and all AV markers<=50ms.
  Peak total decoders2/encoders1, audio stages1 each; resources/originals safe.
- [Exact evidence](architecture.md#native-dissolve-source-audio-hard-cuts-2026-11-04-unexposed-capability).
  Automatically integrating existing picture/PNG/title/caption/music primitives
  before transition UI/service exposure; no full M4/release/physical pass.

## Approved native dissolve prototype (2026-11-04; silent-video capability)

- Implemented the explicitly approved MediaCodec/OpenGL adapter spike without
  changing production Media3 rendering/dependencies/schemas/UI. Fixed silent,
  neutral720p30 two-source/monotone-input profile rejects unsupported graphs.
- Same GPU shader/mapping handles actual standalone preview and export in
  linear BT.709, with two exact-PTS reusable decoders, one encoder and checked
  resource/lease/source ownership.
- Host22/22, debug/test builds and corrected API36 native1/1 pass. A test-cache
  canonical-path correction preserves the strict fresh/alias guard.
  All51 decoded frames/1.7s and five genuine mixtures pass; preview/export RGB
  error2/8, packet PTS<=1us, decoder peak2/encoder1 and all native pins/resources
  closed. Original hashes, nonempty output and cancellation guards hold.
- [Exact evidence/limits](architecture.md#approved-native-dissolve-prototype-silent-video-proof-2026-11-04).
  Automatically integrating existing source-audio hard cuts next. This is not
  a production transition, service approval, overlay/audio or full M4 pass.

## Earlier cross-dissolve prerequisite (2026-11-04; Media3 capability blocked)

- Implemented exact fixed-six-frame source-handle mapping and independent
  streaming oracle for the approved visual-only, unchanged-duration profile.
  Host8/8 and debug/test APK assembly pass; no transition UI/schema/job added.
- Pinned Media3 public paths composite encoded SDR RGB, not the frozen
  linear-light oracle; the wrapped processor factory is rejected. Public
  prewarming controls also cannot guarantee the strict two-decoder bound.
  No oracle weakening, private-API workaround or fake preview fallback.
- [Exact API/hash evidence](architecture.md#cross-dissolve-prerequisite-blocked-native-capability-2026-11-04).
  Native preview/export/resource proof is blocked/unverified, not a device pass.
  This is a genuine rendering-architecture decision, unrelated to N5/signing/CI.
- The user subsequently approved native compositor/resource-control work; the
  silent capability proof is recorded above. Full F08/two-video M4/M5 remain
  incomplete, and the original public Media3 limitations were not hidden.

## Manual cue Split/touching Merge (2026-11-04; bounded F31)

- Added explicit caret+project-time Split with Android ICU grapheme validation
  and touching-only Merge with an explicit newline. Stable cue IDs, shared
  style, exact whole-ledger history/raw recovery and original media remain.
- Uses existing native review/Apply and CaptionChange; no schema/dependency or
  new render interpretation. Invalid caret/time/gap/cap operations reject.
- Host11/11 after a caret-only fixture correction; initial native4/5 plus
  corrected widget1/1 retain distinct test generations. Actual UI proves
  combining-text split at200000us, exact recreation/Undo/Redo, touching newline
  merge and unchanged graph/source hash after native candidate reviews.
- [Exact evidence](architecture.md#manual-cue-split-and-touching-merge-2026-11-04-bounded-f31).
  Full F31/M4 and remaining visual/audio compositor features remain partial;
  no automatic timing or release/physical qualification.

## Plain-text SRT/WebVTT and durable sidecars (2026-11-04; bounded M4)

- Added approved bounded UTF8/BOM plain subtitle import with blocking line/cue
  diagnostics and explicit ledger replacement, retaining style/stable cue IDs.
  Separate SRT/VTT export reports style loss and nearest-ms/ties-up rounding;
  collapsed cues reject and project times stay exact.
- Journal10 protects `.v9`; SIDECAR job4 protects `.v3`. Existing service owns
  immutable text/hash approvals, fresh/alias checks, cancellation, sync/readback
  and cleanup, without decoding missing video/audio/fonts.
- Host24/24 passed. Split native evidence covers journal5, service11, widget1
  and actual UI1: initial process-crash/9-of18, corrected12-of13, and remaining
  alias1/1 are not relabelled as a clean full run. Android ICU syntax and
  test-only OS-grant/JUnit/tree-ancestry issues were corrected; owned failed
  fixture metadata was recovered with preserved exact copies, not discarded.
- Actual SRT picker/replacement/recovery/Undo/Redo/background-service output
  proves exact bytes/hash,101/201ms sidecar rounding from100500/200500us project
  times, style retention and unchanged video/subtitle originals.
- [Exact evidence and format limits](architecture.md#plain-text-srtwebvtt-exchange-and-durable-sidecars-2026-11-04-bounded-m4).
  Automatically advancing to manual cue Split/touching-only newline Merge.
  No rich markup, automatic timing, full M4 or release/physical qualification.

## Manual caption ledger and burn-in (2026-11-04; first bounded M4 slice)

- Implemented the explicitly approved32-cue manual ledger, text/style/time
  editing and native burn-in. Non-overlap,256UTF16units/cue4096total, one shared
  style and video/PNG/caption/title stacking stay explicit. No speech/auto timing.
- Record17/exact `.v16`, content9 and approval7 bind complete cues/history and
  per-cue font/layout/raster proof. All earlier commands preserve captions and
  reject invalid shortening; raw IME/timing/revision/IDs remain separate Bundle
  state. Rendering owns one active caption plus existing title, not32 rasters.
- Fixed independent caption validation and the typed replacement rejection
  switch. Exact cue boundaries now consistently sample canonical global CFR
  frame starts rather than NORMAL source phase within1us.
- Final host12/12 and focused renderer/UI2/2 pass. Initial native8/10 and earlier
  host11/12 remain recorded; the native seek-stall cause is not closed by retry.
  Actual service output independently verifies all12 frames, cue1 frames3–5,
  cue2 frames9–11, gaps, exact Unicode/history and unchanged original hashes.
- [Exact evidence and limits](architecture.md#manual-caption-cue-ledger-and-burn-in-2026-11-04-first-bounded-m4-slice).
  Full F28/F31/M4 and release/physical qualification remain partial. Next is
  bounded SRT/WebVTT exchange after its precision/markup contract is confirmed.

## Bounded graphical timeline (2026-11-04; focused debug delivery)

- Added project ruler/source-labelled clips, native-verified global scrubbing,
  anchored zoom/pan, virtual accessibility nodes and numeric Go; retained
  existing clip-list/frame-step alternatives. No schema/dependency change.
- Durable cross-clip navigation preserves content/history/cursor/redo; viewport
  and proposed seek stay ephemeral, exact shown time needs a native receipt.
- Host7/7 and actual HALF-speed touch/native-barcode/zoom/recreation1/1 pass.
  Initial widget6/6 failed from one shared inadmissible synthetic retime fixture;
  corrected widget-only6/6 passed on unchanged app/test-only supplement.
  Nullable test-node compilation was also corrected. Split evidence stays exact.
- [Native frame/history proof and limits](architecture.md#bounded-graphical-timeline-2026-11-04-focused-debug-delivery).
  No thumbnails/waveform caches, moving-preview parity, full-feature or physical
  responsiveness claims. Next M4 manual-caption contract needs explicit overlap/
  layering/resource scope before a new render node is introduced.

## Compatible Merge with next (2026-11-04; focused debug delivery)

- Added reviewed merge for same-source, source-contiguous NORMAL clips with
  identical picture/sound. Left ID survives; duration, following starts and
  global overlay times stay exact. Retimed/incompatible/last clips reject.
- Record16 protects `.v15`; complete native candidate/source proof, exact
  receipt/history/selection and submitted Bundle recovery remain intact.
  Content8/approval6/journal9 unchanged.
- One frozen debug generation passes host8/8 and API36 core6/widget5/UI1 =
  12/12. Actual service output independently verifies nine frames/300ms,
  source ordinals0–5,15–17 and14,400 mono samples, with unchanged originals.
- [Exact evidence](architecture.md#compatible-merge-with-next-2026-11-04-focused-debug-delivery).
  Automatically advancing to graphical ruler/scrub/anchored zoom. Full F01/
  F03/M2/M3 and later phases remain partial; no release campaign.

## Second-video append (2026-11-04; focused debug delivery)

- Added request-bound SAF append of one second qualified local video. Existing
  source/clip/global-overlay settings stay exact; new full-source NORMAL clip
  is reviewed/selected. Existing two-source/profile caps remain, with explicit
  unsupported-input errors and no silent trim/resample/quality fallback.
- Record15/exact `.v14`, journal9/exact `.v8` preserve source/clip/request IDs,
  pending URI/grant ownership, atomic retry and shared/history references.
  Complete native review/source reproof and exact Undo/Redo remain service-safe.
- Host8/8, initial core/journal/widget13/13 and corrected actual picker/
  recreate/Undo/Redo/service1/1 pass. Initial native14-case run remains13/14;
  test-only pre-grant hashing and overexpensive full-bitmap oracle were fixed
  without extending deadlines or weakening pixel/timing assertions.
- Independent streaming decode checks36 frames/1.2s, seam6,90-degree appended
  source orientation/Fit bars and unchanged original hashes.
- [Exact evidence](architecture.md#second-video-append-2026-11-04-focused-debug-delivery).
  Automatically advancing to exact compatible NORMAL merge. Full M2/M3/later
  phases remain incomplete; no physical/release campaign.

## Selected source drag trim (2026-11-04; focused debug delivery)

- Implemented explicitly approved selected source handles, gap-free duration
  changes and fixed global overlay clocks with out-of-bounds rejection.
  Gestures snap to accepted source PTS/admitted retime boundaries; numbers are
  secondary, raw invalid input retained, summaries one decimal.
- Record14/exact `.v13` migration, complete native review/source reproof and
  exact history/retry preserve selected identity/settings/speed and originals.
- Host8/8, initial core/widget7/7 and final actual drag/raw-recreation/
  Undo/Redo/service1/1 pass on explicit generations. Independent output has12
  source-identified frames/400ms and19,200 mono frames. Fixed legal overlays
  and original hashes remain unchanged.
- Fixed compilation/entry-handler wiring discovered by targeted validation;
  corrected a disabled-input recovery fixture. Earlier failures are retained,
  not a manufactured clean full run.
- [Exact evidence](architecture.md#selected-source-drag-trim-2026-11-04-focused-debug-delivery).
  Automatically advancing to second qualified video append within existing caps.
  Full F01/M2/M3/later phases remain incomplete; no release campaign.

## Reviewed segment duplication (2026-11-04; focused debug delivery)

- Added selected Duplicate with one stable new clip ID, exact copied source
  range/speed/sound/picture, shared original source and gap-free downstream
  placement. Global overlays/music/title are not duplicated or moved.
- Record13 preserves exact `.v12`; content8/journal8/approval6 unchanged.
  Complete native review, receipt-first retry and submitted Bundle recovery
  retain exact Undo/Redo/selection without allocating a second copy.
- One frozen debug generation passes host11/11 and API36 core8/widget5/UI1 =
  14/14. Independent actual-service output verifies18 frames/600ms and28,800
  mono frames, exact repeated HALF source ordinals and unchanged originals.
- [Exact evidence](architecture.md#reviewed-segment-duplication-2026-11-04-focused-debug-delivery).
  Next: selected-source trim with explicit ripple/overlay semantics. Full
  F01/M2/M3 and later phases remain incomplete; no release campaign.

## Reviewed segment reordering (2026-11-04; focused debug delivery)

- Added Move earlier/later with exact reviewed order, gap-free starts and
  unchanged total duration, selected identity, source ranges/settings and
  global overlay times. Record12 preserves exact `.v11`; other schemas stay.
- Host11/11 after a JSON-stub fixture correction; initial native13/14 plus
  corrected review-fixture1/1 on unchanged app/test-only supplement remain
  explicit split evidence. Actual UI/service output verifies12 source-identified
  frames/400ms and19,200 mono samples, Undo/Redo/recreation and original hashes.
- [Exact evidence/fixture limitations](architecture.md#reviewed-segment-reordering-2026-11-04-focused-debug-delivery).
  Automatically advancing to selected Duplicate; no broad/physical/N5 campaign
  or full F01/M2 completion is claimed.

## Reviewed Close gap deletion (2026-11-04; focused debug delivery)

- Implemented the explicitly approved selected deletion policy: close gap,
  retain fixed global overlay times/reject out-of-bounds intervals, select
  right/previous survivor and reject final-clip deletion.
- Reversible typed Delete, record11/exact `.v10` preservation and complete
  native review/atomic retry retain survivors, source catalog/grants and exact
  history selection. Content8/journal8/approval6 are unchanged.
- One frozen debug generation passes host16/16 and API36 core10/widget5/UI1 =
  16/16. Independent actual-service output has six frames/200ms, exact survivor
  source ordinals and9,600 mono samples; legal fixed overlays and original
  hashes remain unchanged. No broad/dual-API/physical or release campaign.
- [Exact evidence](architecture.md#reviewed-close-gap-deletion-2026-11-04-focused-debug-delivery).
  Automatically advancing to reviewed Move earlier/later. Keep-gap/general
  trim and full F01/M2/M3/N5 completion remain unclaimed.

## Project music on sequences (2026-11-04; focused debug delivery)

- Automatic follow-up exposes the existing one global music editor on complete
  sequential/retimed graphs. Music-only review prevents selected-source changes;
  existing SAF request/grant recovery, trim/placement/gain/fades, native still,
  clipping/Listen, atomic history and service export are reused.
- Host5/5, initial core/widget7/7 and corrected actual picker/UI/export1/1 passed.
  Final output verifies12 video/19,200 stereo frames/400ms, complete independent
  PCM hash,<=0.038127dB source/0.058568dB music errors and unchanged original
  hashes/full selected graph. Initial fixture-readiness failure remains retained.
- [Exact evidence](architecture.md#project-music-on-sequences-2026-11-04-focused-debug-delivery).
  No new schema/dependency or broad/physical/release qualification.
- Its selected-deletion follow-up was explicitly approved and delivered above.
  Full phases remain incomplete.

## Project title on sequences (2026-11-04; focused debug delivery)

- Automatic follow-up exposes the existing one manual project-clock title on
  multi-clip/retimed graphs, preserving source sound, picture, PNG/music and
  selected identity. Reuses title/IME controls, native-still Apply, atomic
  history, explicit canvas consent and exact retry; no new schema/dependency.
- Host6/6, initial core/widget7/7 and final actual UI/service proof1/1 pass on
  distinct generations. The400ms output verifies12 frames and title visibility
  exactly on middle frames3–8, combining-text/raw recovery and original hashes.
- Fixed a real restored segment-preview/export-approval ownership race found by
  that workflow; the panel now remains paused while COPY/RENDER review is held.
  Earlier fixture/failed results remain retained, not relabelled clean.
- [Exact evidence](architecture.md#project-title-on-sequences-2026-11-04-focused-debug-delivery).
  Automatically advancing to project music access on complete sequences.
  Full F25/M3/N5/release remain partial; no broad/physical campaign.

## Selected-segment source sound (2026-11-04; focused debug delivery)

- Added selected-only source On/Muted and-60..+12dB gain on sequential/retimed
  projects, with sliders/radios, secondary exact gain, raw recreation, atomic
  Undo/Redo, full-graph mix review and real audio-over-still Listen.
- Existing music, neighbours, video/title/PNG/canvas and clocks are preserved.
  Existing clipping blocks Listen/export, not warned metadata saves.
  No new schema/dependency or broad audio engine change.
- Host12/12, initial native core/widget10/10 and final actual UI/audition/
  service-output1/1 passed on explicitly distinct test generations. The400ms
  output has12 verified video frames and19,200 stereo frames, independent exact
  prepared-PCM hash, <=0.038127dB source/0.058568dB music gain errors and unchanged
  original hashes. Initial preview failure remains visible; two test-fixture
  defects were corrected without weakening gates.
- [Exact evidence and limits](architecture.md#selected-segment-source-sound-2026-11-04-focused-debug-delivery).
  Automatically advancing to project-title access on multi-segment graphs under
  the user's continuation instruction. Full M3/N5/release remain incomplete.

## Selected-segment picture controls (2026-11-04; focused debug delivery)

- Added selected-only crop, rotation/mirrors, Fit/Fill, position/scale and
  exposure/contrast/saturation on complete sequential/retimed projects.
  Other clips, timing, audio, PNG layers, title/music and an existing canvas
  remain intact. Missing-canvas adoption requires the user-approved existing
  confirmation and is reversible with the picture in one Undo.
- Reused existing models/rendering/codecs; no schema/dependency change.
  Revision/selection/operation-bound review, native selected-interval preview,
  complete-candidate source checks and receipt-first retry protect Apply.
  Grouped controls, centered preview, secondary numbers, one-decimal summaries
  and safe-area/IME insets retain the existing Views design.
- Fixed restored raw-input validation getting stuck without source geometry.
  The original raw draft and operation remain separate from accepted content.
- Final generation: targeted host15/15, debug/test APK build and actual
  UI/recreate/Undo/Redo/background-service-export1/1 passed. Independent decoding
  checks12 frames/400ms, selected middle frames3–8, native preview/output color
  patches, untouched neighbours and unchanged video/PNG hashes.
- Initial focused native run8/10 and narrower reruns remain generation-linked:
  no clean final core/widget sweep is invented. Final window capture preceded
  native image draw; native bitmap/output checks, not that screenshot, are the
  pixel evidence. Broad/dual-API/physical/release checks remain unrun/deferred.
- [Exact scope and evidence](architecture.md#selected-segment-picture-controls-2026-11-04-focused-debug-delivery).
  Next: selected-segment source mute/gain, leaving global music/overlays alone.
  Full F04/F19/M3 and N5 remain partial; release/CI do not block development.

## Local PNG graphic overlays (2026-11-03; focused debug delivery)

- Implemented the approved three-layer static-PNG slice: local import with
  rights confirmation, placement/size/opacity/quarter-turn rotation, project
  timing, show/hide, ordering, delete, undo/reopen and rendered service export.
  Video is below graphics; the existing title stays on top.
- Record10/content8/journal8 and approval6 retain protected migration copies,
  complete graph fingerprints and shared/historical/active-job source grants.
  Hidden or transparent graphics remain selectable and referenced.
- Focused checks cover25 distinct host cases across targeted runs; native
  render/storage/journal8/8 and corrected actual-control UI/export1/1 passed.
  The latest debug build's UI repeat was interrupted by emulator/ADB loss,
  so that repeat is **unverified**, not passed. No broad/dual-API campaign.
- [Scope and exact limitations](architecture.md#local-png-graphic-overlays-2026-11-03-focused-debug-delivery)
  and evidence are under `app/build/reports/graphics-overlays/`. Full layer,
  sticker and blend features remain partial. Its selected-segment picture
  follow-up is delivered above, without a broad hardening campaign.

## Selected-segment constant speed (2026-11-03; bounded debug subset)

- Next bounded package: selected-segment 0.5x / 1x / 2x, not curves,
  reverse, optical-flow interpolation, stickers or a full layer graph.
- The user explicitly approved closing the sequence after duration changes
  (following clips move gap-free), source audio following speed with natural
  pitch shift, and title/music retaining their existing project-clock times.
- Reject title/music outside a shortened project, unsupported frame alignment
  and existing duration/resource-cap violations; do not silently trim, retime,
  round timing, drop sound or widen the profile.
- Delivered canonical speed mappings, reversible gap-free changes, record9/
  content7/journal7 recovery, approval5 and shared native hold/drop/PCM timing.
  Views use grouped actions, radio choices and one-decimal duration review.
- Scoped speed fixtures pass on API29/36: exact48/30/21-frame middle-segment
  mappings,102-frame HALF/Split,115200/57600/28800 stereo PCM frames,
  maximum34ms A/V and0.096225dB gain error. Actual UI export independently
  verifies60 frames/96000 mono samples. One real cold cycle and eight native
  configuration captures per API preserve accepted/pending data and originals.
- Host203/203, debug builds and lint0 errors/90 warnings pass. **Broader
  selections are not clean:** API29 96/97 has one legacy stereo Muxer error;
  API36 93/94 has a NORMAL rotation270 duplicate frame. Predeclared focused
  controls pass unchanged, but neither failure is closed or relabeled passing.
- [Exact evidence and limitations](architecture.md#selected-segment-constant-speed-2026-11-03-bounded-debug-subset)
  are in `app/build/reports/segment-speed/final/`. Next is bounded normal-path
  native frame/stereo stability before graphics/layers, not more speed features,
  another N5 pass or a full M3 completion claim. Signing/release/CI stay separate.

## Selected-segment navigation and Split (2026-11-03)

- Implemented the user-selected next package: durable clip selection, actual
  paused-frame navigation, reviewed duration-preserving Split, undo/redo,
  pending raw-draft recovery and whole-graph service export.
- Record8/content6 and journal6 preserve exact previous-format copies.
  Selection is durable navigation, not an undo entry or implicit redo reset.
  Speed, local graphics and general visual layers remain separate packages.
- Acceptance found a genuine first-interior-split native preview stall;
  shared source-contiguous video normalization repairs the artificial native
  period boundary without changing persisted clips or edit timing.
- Bounded debug subset verified: host178/178, native78/78 on each API29/36
  using the same primary APK pair, builds and current lint0 errors/88 warnings.
  Final test-only visual supplement passes eight actual light/dark, 100/200%,
  portrait/landscape configurations per API; earlier failures remain separate.
- Both APIs independently verify all51 paused/export frames, exact first-frame
  split identities/timestamps and UI-authored M3 output:51 video frames,
  81,600 stereo PCM frames,45 title-visible frames, six markers/eight gain-fade
  windows, maximum42ms common A/V and0.272687dB codec gain/fade error.
- One actual force-stop per API preserves exact acknowledged/navigation/raw
  proposal state and originals. This is not ten-cycle/N5 qualification.
  Compact one-decimal summaries, secondary exact details, centered video,
  48dp targets and scroll reachability have native capture evidence.
- [Exact scope and APK/source provenance](architecture.md#selected-segment-navigation-and-split-2026-11-03)
  are retained under `app/build/reports/selected-segments/final/`.
- After this package is verified, prefer one reviewed selected-segment speed
  slice, then local graphics/layers, per the user's editing reprioritization.
  Ratios, downstream timing, audio pitch and overlay/layer ownership must be
  decided explicitly. Resource fault qualification remains open, not forgotten.

## Staged M3: resource-envelope hardening (2026-11-02)

- Added native planning/session admission, acknowledged ownership/release
  accounting, actual high-water counters, scoped service tracing and partial
  output-copy cancellation checks. Caps, clocks, schemas and UI stay unchanged.
- Two full ten-second stereo sources, ten clips and 9.984-second music now
  produce independently verified 300-frame/480,000-stereo-PCM output. All nine
  cuts, 42 markers, 43 gain/fade windows, originals and cleanup pass.
- Current host158/158, debug builds and lint (0 errors / 88 warnings) pass.
  API29 final14/14 is clean; API36's same14 distinct cases are covered across
  retained focused runs after test-only provider/oracle corrections. Its final
  maximum case1/1 passes; original failed runs are not relabeled clean.
- Maximum common A/V offset is 42,001 us and gain/fade error <=0.090534 dB.
  Peak tracked PCM is <=7,715,840 B against 7,811,072 B. Per-source16-MiB+1
  and aggregate28-MiB+1 inputs reject before PCM/output. Actual PCM/ENCODE
  service cancellation settles resources/pins and removes owned output/workspace.
- [Exact resource/evidence scope](architecture.md#staged-m3-resource-envelope-hardening-2026-11-02)
  remains bounded: low-entropy fixtures do not qualify near-cap encoded output,
  every byte-cap combination, physical performance or longer sources.
- Next: partial-output-copy and uncertain-release fault-path qualification.
  No M4/profile expansion, release/signing, commit or CI is implied.

## Staged M3: offline UI-to-service vertical slice (2026-11-02)

- Closed the missing integrated user-flow proof using a Views/workflow engineer,
  an independent media-oracle engineer and the integration/QA coordinator.
  Actual controls/activity results now perform import, trim, manual picture/
  exposure/contrast, title, source/music edits, save/reopen, real export review
  and background foreground-service completion in airplane mode.
- Added only `EditorOfflineWorkflowTest.kt` and `M3OfflineWorkflowOracle.kt`;
  no production code, dependency, schema, permission or profile changed.
  All 235 previous app/build/test source inputs matched before this package.
- Final same-pair workflow passes **1/1 on each API29/36**; debug builds/lint
  pass with **0 errors / 87 warnings**. Exact graph/IDs/revision/history 5,
  18 UI stages, six offline checkpoints, 51 decoded frames, 81,600 stereo PCM
  frames, geometry/color/title visibility, source/music timing/gain/fades,
  original hashes and scoped cleanup are verified.
- Maximum placement error is 0 us, common A/V offset 42 ms and gain/fade
  codec error 0.272687 dB. Failed fixture-grant ordering and nominal-duration
  oracle attempts remain retained; the final runs are clean.
- Evidence is in `app/build/reports/m3-offline-flow/final/`; see
  [architecture](architecture.md#staged-m3-offline-ui-to-service-workflow-2026-11-02).
  The original manual text/audio vertical slice is proved **only within the
  existing bounded M3 profile**, not a whole-F01/F25/F35/M3 or release claim.
- Next: resource-envelope hardening at current limits. Whole sources/project
  remain <=10 seconds; physical/provider/performance, release/signing and CI
  gates are unchanged and do not block that internal work.

## Staged M3: source sound and one local music track (2026-11-02)

- Implemented the bounded F35 source mute/gain and one local music track,
  using a media/storage engineer, Views engineer and integration/QA coordinator.
  Skills actually used include F01/F03/F35/F64/F65/F68/F69/F70/F74.
- Includes stable music mappings, trim/placement/gain/linear fades, clipping
  warnings, shared bounded PCM preparation, native audio-over-still Listen,
  schema7/content6/approval4 and request-bound journal5 recovery. It does not
  add recording, a library, resampling, ducking, normalization or M4 layers.
- The bounded debug subset is verified under `app/build/reports/m3-music/final/`:
  host152/152, debug builds/lint (0 errors / 87 warnings), strict mixed
  51-frame/81,600-PCM-frame output, seven markers and eight gain/fade windows.
  Maximum common A/V offset is 42 ms and codec gain/fade error 0.272484 dB.
- API36's first full selection is 189/190 plus corrected journal-fixture
  supplement1/1; API29 is 188/190 plus corrected write-denial/oracle-memory
  supplement2/2. Final changed cases also pass2/2 on API36. The application
  APK is unchanged across test-only corrections; full runs are not called clean.
- Five actual native capture cases cover centered video, title/music,
  light/dark, 200% text and a real landscape window. One actual force-stop
  music cycle per API preserves exact acknowledged/pending data and originals;
  this is not ten-cycle N5 requalification.
- Whole sources and project are each limited to ten seconds; music is
  qualified 48-kHz AAC-LC M4A only. Physical audio routes/performance and the
  maximum/long-source envelope remain unverified. Full F35/M3 remains partial;
  next is bounded offline end-to-end user-flow/resource hardening, not M4.
- Earlier failed diagnostic runs remain separate; no N5 requalification,
  release build/signing, publication or CI is being performed. Exact current
  contracts and evidence are in [architecture](architecture.md#staged-m3-source-sound-and-one-local-music-track-2026-11-02).

## Staged M3: one static manual title (2026-11-02)

- Implemented the next unfinished F25 slice with a media/storage engineer, Views
  engineer and integration/QA coordinator using F25/F01/F03/F04/F64/F69/F70/F71/F74.
  M1/N5 release work, signing and CI were skipped; only local debug development
  and relevant verification are in scope.
- One user-written timed title has basic system-font styling/alignment/geometry,
  shared native Unicode/BiDi shaping and actual rendered preview/export. No title
  animation, imported fonts, generated text, subtitles or music is included.
- Schema-6 atomic title commands preserve `.v5` originals, history and retries.
  Native font/layout/raster proof binds render approvals and service execution;
  COPY cannot silently drop titles. Legacy canvas adoption requires explicit review.
- Compact controls preserve one-decimal trim summaries, exact microseconds and
  raw IME recovery. Primary font review is concise; full technical details are
  secondary, with missing-glyph/overflow blockers still visible.
- **Bounded debug package verified:** 126 units, debug builds/lint (0 errors /
  77 warnings), API36 123/123 and four native title captures pass. API29's identical
  run passed 122/123; its one synthetic fixture-encoder setup timeout passed on
  unchanged isolated retry (1/1), not relabeled as a clean full suite. All 209
  input hashes match the retained APK generation. Five focused API29 IME recovery
  cycles pass after fixing actual VideoView focus theft.
- A separately recorded test-only supplement passes 1/1 on each API with the
  **same application APK**, verifying titles plus original mono/stereo AAC,
  all 51 A/B/A video frames and channel markers within 50 ms. Its new harness
  hashes/source manifest are separate; the primary totals are not called 124.
  No music-track feature was added.
- The user explicitly approved strict native/pre-encoder alpha and decoded
  opaque-color gates plus decoded half-coverage shape/bounds within one pixel per
  axis. Original failed lossy-AA RGB remains quality evidence; bitrate/profile
  and rendering were not changed to force that measurement to pass.
  Full F25 and M3 remain partial.
  See [title architecture/evidence](architecture.md#staged-m3-static-manual-titles-2026-11-02).
- Next dependency-ready work: one local music track,
  not release qualification or roadmap M4.

## Staged M3: visual editing and primary trim rail (2026-11-02)

- Implemented the user-approved F04/F05/basic F19 package: reversible crop,
  right-angle rotation/mirrors/Fit/Fill/scale/position, three common canvases,
  named solid backgrounds and deterministic exposure/contrast/saturation with
  reset/ephemeral Compare. No title/music/M4 feature is included.
- The actual Views editor has a compact heading, centered stage, primary draggable
  Start/End rail, secondary exact-time/coordinate panels and durable undo/redo.
  Raw playback is approximate; composed visual preview is a truthful single-frame
  render, not realtime playback.
- Schema-5 protected migrations and atomic visual transactions preserve graph,
  history, sources and recovery bytes. Visual source replacements require reviewed
  geometry and revalidated proof before saving. COPY cannot ignore visual nodes;
  immutable RENDER execution remains owned by the durable foreground service.
- Two engineers owned media/storage and UI in parallel, with the coordinator
  integrating/exporting/testing. Skills: F01/F03/F04/F05/F19/F64/F65/F69/F70/F71/F74.
- Frozen media/editor baseline passes **102 units**, **186/186 selected checks
  on each API 29/36**, debug application/test assembly and lint (**0 errors /
  66 warnings**). Five matching native captures pass portrait/actual-landscape,
  light/dark and 100%/200% text. All 182 source/build inputs match; evidence is
  retained under `app/build/reports/m3-visual-editing/verified-media-editor/`.
- The user's subsequent presentation refinements are verified as a separate
  UI-only generation: one-decimal trim summaries, adaptive grouped actions,
  Fit/Fill and aspect-ratio radios, background/rotation dropdowns. **104 units,
  53/53 focused tests per API 29/36, five actual native capture cases**, debug
  builds and lint (**0 errors / 69 warnings**) pass with 185 frozen inputs.
  Saved microseconds and media contracts do not change. Evidence is under
  `app/build/reports/m3-friendly-controls/final/`; these focused results do not
  borrow the media baseline's full selection totals.
- Evidence and precise limits are in [architecture](architecture.md#staged-m3-visual-package-2026-11-02).
  Existing N5/renderer archives remain historical. Next, after these technical
  gates pass: one bounded static manual-title package; music is a later package.
  Full M3, physical/long-performance and release gates remain open.

## M2 renderer-feasibility checkpoint (2026-11-01)

**Historical checkpoint:** its AAC/preview failures below are superseded by the subsequent renderer-prerequisite package. Its archived APK results remain unchanged.

- A media engineer and lifecycle/data engineer implemented the approved Media3 1.11.1 adapter, immutable source/sequence approvals, private capped snapshots, shared composition and durable COPY/RENDER job dispatch. The coordinator integrated independent media/provider tests and reviewed measured failures. Skills: F01/F03/F64/F65/F68/F69/F70/F71/F74.
- The narrow experimental profile is upright 1280x720/30 CFR SDR AVC Baseline Level 3.1, target 4 Mbit/s, at most two sources/ten clips/ten seconds. It rejects off-grid/incompatible sequences without changing project microseconds. No timeline or rendering controls are exposed.
- **Verified subset:** API 36 independently decoded the exact 51-frame non-IDR A/B/A sequence, all four source orientations, and all 51 actual paused-seek preview images/timestamps. Real foreground-service/backgrounding and interrupted-but-live source-pin tests passed. API 29 independently verified rendered video/orientations and service execution, but its paused preview did not present required frame 1.
- **Actual final checks:** 77 host units passed; debug assembly/lint passed with 0 errors / 60 warnings. The explicitly gated selection passed **111/111 on API 36**; the same selection on API 29 passed **110/111**, with the preview failure retained. These counts include 77 existing one-clip/recovery/export/branding regressions and 34 M2 tests. They are not full N5 or full M2 qualification.
- **AAC remains unqualified:** a separate unchanged 50 ms oracle failed at **52,041 us** on API 36. Stereo was not reached after the mono failure. Normal editor approval and service renderer execution reject AAC before destination access; only an explicit debug qualification path can exercise it. No guessed delay correction or weakened timing gate was accepted.
- Matching development APKs, source identities, XML and media ledgers are retained in `app/build/reports/m2-render-feasibility/final/`; rejected earlier experiments remain separate. These are not the frozen N5 alpha APKs or a refreshed release candidate.
- **Next bounded package:** native AAC encode/decode/PTS/priming ledger and faithful API-29 paused-frame presentation. Complete those technical gates before exposing multi-clip UI. Signing/release/CI do not block that work.

## Staged M3: renderer prerequisites (2026-11-01)

- Two implementation engineers explicitly invoked F03/F69/F70/F74 for preview and F01/F35/F70/F74 for AAC. The coordinator owned shared factory/service integration, serial builds/devices and final evidence. M3 visual/title/music planning used the corresponding F04/F19/F25/F35 scope.
- Shared preview/export video-processor admission now enforces one pending native input. This fixes the API-29 paused seek/flush stall and prevents graph input from bypassing decoder-only backpressure. Detailed preview logging is opt-in; failure diagnostics retain 48 entries capped at 1,024 characters.
- Native mono/stereo impulse ledgers measured 2,048-sample priming for the qualified AAC encoders. Two bounded private PCM blocks provide exact 1,024-frame native framing, preserving real PCM and its logical clock; after-end encoder padding is explicitly limited to 1,023 framing samples plus 2,048 drain samples.
- Canonical MP4 `mdhd`/`tkhd`/`elst` validation distinguishes raw media and presentation clocks. API-29 raw decoder timestamps and consumed priming are retained as evidence, then interpreted through the parsed edit without double trimming or changing the 50 ms oracle.
- Normal internal AAC approval/execution is enabled for the qualified subset; unknown encoders remain explicit failures. A real foreground stereo export passes backgrounding, independent frame/channel/A/V decoding, source hashes and durable cleanup.
- **Final verification:** 77 host units; **123/123 selected Android tests on each API 29/36**, zero failures/errors/skips; debug build/lint passed, **0 errors / 60 warnings**. This selection includes AAC qualification, six clock cases, four preview contract cases, actual service tests and existing one-clip/recovery/grant/branding regressions. No failing case is excluded from it.
- Matching APKs, all current app/build source hashes and per-test clock logs are retained in `app/build/reports/m3-render-prerequisites/final/`. Earlier experiments and N5/M2 archives remain separate. Exact checks are in [architecture](architecture.md#staged-m3-renderer-prerequisite-verification-2026-11-01).
- **Boundary:** this completes the first renderer-prerequisite package, not M3. No transform/canvas/color/title/music UI or full M3 vertical slice is delivered. Next is one reviewed M3 visual package (F04/F05/basic F19), followed by manual titles and one local music track. Physical, long-render/full-envelope and release checks remain unverified/non-blocking as applicable.

## Current N5 engineering requalification (2026-10-30)

- Used one frozen alpha application/test pair across **64 units, full 106/106 per API 29/36, four verified dark/200% checks per API, ten real process-kill cycles per API and guarded 4 MiB real ENOSPC per API**. All reported suites have zero failures/errors/skips.
- Both debug/release builds and lint passed; each lint report is **0 errors / 53 warnings**. Every API decoded 18,000 video frames / 28,125 AAC buffers in the ten-minute reference, with maximum **42.729 ms** A/V offset.
- Fresh strict-offline corpus checks passed with unchanged source hashes: API 36 exported seven cases; API 29 exported six and safely rejected only its muxer-generated missing-duration single-frame fixture. Broader physical/provider support is not inferred.
- The recovery engineer verified unchanged APK hashes and all **131 frozen runtime/build/harness/license inputs** before/after each gate, actual ENOSPC, preserved drafts/sources, output cleanup, saving recovery, volume removal and adb-root restoration.
- Reports and actual qualification APKs are retained under `app/build/reports/n5-schema4-alpha01/`. Old flat host reports and all earlier qualification generations were preserved. Current unsigned candidate/source/document/notice proof is separate.
- Both test helpers were stopped and only their task-owned API-29/API-36 AVDs deleted. No application/test/harness source fix, commit, credential generation, release signing or publishing occurred.
- **Local requalification gaps identified by the earlier audit are closed.** Remaining N5 work is physical/provider/performance, approved signing/certificate/update proof, clean authorized release provenance and external clearance; see [current qualification](alpha-qualification.md#current-schema-4-alpha-engineering-qualification-2026-10-30).

## M2 command-transaction subset (2026-10-30)

- Added a deterministic, duration-preserving split with exact undo/redo and stable clip selection. Left IDs are retained, right IDs allocated once, and downstream positions remain unchanged.
- Schema 4 stores graph, monotonic revision, bounded history/cursor/selection and typed retry receipt in one AtomicFile; snapshots/approvals retain the schema-3 content codec. Existing v1/v2/v3 project bytes are preserved before changed migration saves.
- The user approved 100 retained entries and an 8 MiB UTF-8 state limit, explicit rejection without pruning, and a headless history-reset API. These are behavior/storage bounds, not a physical-device performance claim.
- Existing one-clip trim/relink now use reversible revision-checked transactions. Retained undo/redo sources keep grants. Stale input remains unaccepted across recreation; an old approval cannot revive when undo restores the same graph.
- Implemented by parallel command-model and transaction-recovery agents using F01/F03 and F64/F65, with parent-owned application integration, F70 approval guards and combined verification.
- No multi-clip trim/ripple/gap semantics, timeline/undo UI, renderer dependency or release approval is introduced. Exact checks and limitations are recorded in [architecture](architecture.md).
- Final verification: **64 unit tests; 100 focused Android tests on each of API 29 and API 36; zero failures/errors/skips; debug lint 0 errors / 53 warnings**. Matching APKs, per-API XML/protobuf and all 120 app-source hashes are persisted under `app/build/reports/command-transactions/`. The rejected initial seven-fixture-failure run is retained separately, not counted as passing evidence.
- Next: reviewed shared preview/export renderer feasibility and compatibility proof before multi-clip UI; generalized duration-changing trim/ripple/gap behavior still needs its own approved policy.

## M2 data-foundation subset (2026-10-30)

- Added schema-3 source/clip/sequence snapshots with stable UUIDs, exact 1:1 source/project microsecond mappings, end-exclusive ranges, overflow checks and validated contiguous ordering.
- Schemas 1/2 retain project identity, timestamps and trim precision; repeated reads derive identical node IDs without touching the old file. Changed saves preserve byte-exact `.v1`/`.v2` migration copies before replacement and refuse conflicting recovery copies.
- Preserved AtomicFile sync/readback and explicit failed saves. All sequence/recovery sources participate in shared/uncertain grant accounting and metadata-only deletion.
- Existing one-clip import, trim, relink, reopen, preview and service-owned export use the same graph. Multi-clip drafts are kept intact but cannot enter single-clip tools, approvals or export.
- Scope stops before commands/undo, timeline, gaps/ripple policy and renderer selection. No rendering dependency, permission, signing or distribution change.
- Final validation: **27 unit tests, 85 focused Android tests on each of API 29 and API 36, zero failures/errors/skips; debug lint 0 errors / 53 warnings**. Exact matching APK hashes, per-API XML/protobuf and app-source hashes are persisted separately from the older N5 archives. Details and limits are in [architecture](architecture.md#sequence-foundation-verification-2026-10-30).
- The next bounded transaction package identified at this checkpoint is delivered in the later command subset above; this 27/85 evidence remains tied to its original schema-3 APKs.

## Already present

- Single-video import and playback preview.
- Non-destructive numeric trim ranges.
- Explicit project save/list/reopen.
- MP4 sample-copy export with source audio.

## Added in M1 / N1

- Verified the existing toolchain; pinned Build Tools 36.0.0.
- Verified the Gradle wrapper JAR and added distribution checksum validation.
- Added CI for unit tests, debug APK assembly, and lint, with commit-linked logs, reports, APK, and checksum.
- Fixed exporter sample-flag conversion; reject encrypted, partial-frame, and unknown samples explicitly.
- Added five regression tests; removed silent default Android API values in unit tests.
- Updated build instructions and verification evidence.

## Added in M1 / N2

- Autosave valid trim edits before showing "saved"; retain invalid/failed-save input.
- Validate project schemas and preserve version-1 originals during migration.
- Show unreadable/newer projects, with retry and byte-exact original-file copy.
- Restore the editor and pending document picker across recreation.
- Keep export ownership across rotation; record interrupted jobs after owner/process loss.
- Keep an explicit recovery copy when resetting a corrupt editor journal.
- Give trim fields distinct accessible labels and preserve microsecond timing.

## Added in M1 / N3

- Check saved read grants and real video metadata without blocking the UI.
- Keep missing/revoked-source drafts editable; block export until source access is valid.
- Relink within the same project, with explicit source/trim confirmation.
- Preserve fitting trims; confirm end-clamping or full-range reset for shorter replacements.
- Restore pending replacement confirmation across recreation/reopen.
- Delete project metadata/migration copies, never original media.
- Release only unused read grants; retain shared or uncertain references.

## M1/N5 qualification baseline (before schema 3)

Both APIs passed the revised full suite and host gates on the same frozen application/test APKs. Six positive-export cases include a two-frame 80 ms clip; a seventh exports a 40 ms frame on API 36 and explicitly rejects API 29's muxer-generated missing-duration fixture. General API 29 single-frame support remains unqualified.

- **20 unit tests and all 77 device tests on each of API 29 and API 36 passed**, with zero failures/errors/skips.
- Each API passed **ten real forced-process-death recovery cycles** on the same frozen APKs as its full suite.
- Both APIs decoded all ten-minute A/V markers: maximum offset **42.729 ms**, below 50 ms.
- Both APIs passed guarded 4 MiB real ENOSPC; drafts/sources survived, failed output was removed and the volume/root state was restored.
- Six positive-export cases passed strict offline checks on both APIs; the seventh exported on API 36 and was safely rejected for fixture-specific missing duration on API 29. Media coverage is partially closed, not physical/provider or full UI/service qualification.
- Debug/release **lint: 0 errors / 53 warnings each**; unsigned candidate identity, checksums and all 125 source inputs verified.
- Four Corto tests also passed in dark mode at 200% text; light/dark project screens and large-text scrolling visually checked.
- Real foreground-service exports continue after backgrounding; cancellation, cleanup refusal and five successive jobs tested.
- Small generated H.264/AAC mono/stereo outputs independently extracted/decoded; effective-range preview and unchanged source hashes checked.
- Existing storage, autosave, relinking, recreation and real export-picker cancellation tests still pass.
- The grant fix also passed 31 targeted job/editor/grant tests. Separate-context engineering review is complete, not external public-release approval.
- Whole-device/provider storage failures, broader corpus and physical-device qualification remain open.
- CI is deferred; no additional CI work in N2-N5 or Corto branding.

## Added in M1 / N4

- Review and confirm requested/effective sync-sample bounds before selecting output.
- Preview the effective range, explicitly labelled approximate Android playback.
- Validate a narrow Baseline H.264 SDR/CFR + optional AAC-LC envelope; reject unsupported inputs.
- Copy complete GOPs with common audio/video timestamps and bounded memory.
- Detect stale approved content and protect original/aliased source destinations.
- Persist approved jobs, state and destination history; reject overlaps and destination reuse.
- Run exports in a foreground service across rotation/backgrounding, with cancellation and optional notifications.
- Recover unfinished jobs as interrupted; restart only into fresh output documents.
- Verify output cleanup or report its exact URI when deletion is refused/unverifiable.

## Added: Corto identity and design (B1-B4)

- Applied the supplied asset-kit instructions and recorded the [design plan](corto-design-plan.md).
- Renamed the visible app Corto; kept the package/data identity so drafts and permissions stay intact.
- Added supplied launcher icons, splash, logos, contextual mascots and export-notification branding.
- Applied Material 3 light/dark colors, Nunito headings and Nunito Sans controls/body text.
- Styled project cards, outlined trim fields and dialogs; added system/keyboard insets and large-text scrolling.
- Bundled both complete offline font licenses and exposed them in About Corto.
- Preserved storage, recovery, preview and foreground export behavior; no new editing tools or network access.

## Added in M1 / N5 (local qualification and packaging)

- Added a reusable host-driven cold-process test; confirmed acknowledged edits, unchanged sources and interrupted service jobs after actual Android force-stop.
- Qualified the existing suite on API 29 and API 36; fixed grant synchronization and platform-dependent storage-failure test fixtures.
- Fixed preview completion at source EOF when Android reports a stale playback position; added accessible preview status and a regression test.
- Added ten-minute decoded flash/tone A/V checks and a bounded 4 MiB real-ENOSPC harness.
- Fixed silent muxer write failures with output sync and compressed-sample/timing read-back before completion.
- Serialized atomic metadata readers/writers across instances; added concurrency and nonzero-GOP/AAC-origin regressions.
- Added six full-resolution/rotation/short-clip provider cases with saved-trim/reopen, unchanged compressed samples and explicit airplane-mode checks.
- Fixed destination-grant accumulation found by a separate-context review: durable permission ownership, worker/recovery cleanup, preserved source access and explicit cleanup retry.
- Added offline notices for all 64 resolved runtime modules, including upstream notice texts and both font licenses.
- Added `0.2.0-alpha01` candidate packaging, APK/source checksums, Git provenance, release notes and a [qualification report](alpha-qualification.md).
- External signing is optional and fail-closed; no key was generated or credentials committed. The current release candidate is **unsigned and not installable**.

## Still open

- **N2 qualification:** broader interruption/storage checks.
- **N3 qualification:** broader provider/device corpus.
- **N4 qualification:** broad media/provider/device corpus.
- **N5 in progress:** local current-alpha requalification is closed; physical/provider/performance, approved signing/certificate/update checks, clean commit-linked release provenance and external clearance remain owner-gated. Do not rerun already matching local evidence just because those release gates remain open.
- **N6:** optional project-list polish.
- **M2:** durable sequence and bounded headless split/undo/redo foundations delivered; timeline UI and shared renderer remain unimplemented/unqualified.
- **M3-M5:** not started.

**M1 is in progress, not complete.** No signed `0.2.0` alpha or public release yet.

Details: [roadmap](release-roadmap.md) and [verification record](architecture.md).
