# Roadmap completion

Updated: 2026-11-03. Development version: `0.1.0`; internal candidate: `0.2.0-alpha01`.

## Completion boundary and next phase

The **current schema-4 alpha engineering checks are verified**, not a signed alpha or public-release approval. A coherent `0.2.0-alpha01` generation passed 64 units, all 106 tests per API, real recovery/storage and current media/offline checks. Unsigned candidate provenance is recorded separately from those installed debug APKs. The old 20/77/125-input evidence remains historical. Public N5/M1 physical and external release gates remain open.

**Engineering track: staged delivery toward M3.** The user approved bounded stages, beginning with shared renderer prerequisites. Remaining M1 distribution work, signing, release approval and CI are non-blocking. Technical fidelity, data-safety and dependency decisions still gate consumers; do not repeat completed N5 solely because release gates remain open.

**Separate release track:** physical low-memory/midrange workflows, broader provider/storage/performance checks, approved signing/update proof, clean release provenance and legal/policy clearance remain open. No release gate is waived.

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
