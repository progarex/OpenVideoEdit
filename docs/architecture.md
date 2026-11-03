# Architecture, build, and validation

## Current implementation (M1 reliability, bounded M2 renderer and staged M3 visuals/titles/audio)

### Selected-segment navigation and Split (2026-11-03)

The user prioritized selected-segment editing before speed and local graphics.
This package exposes only durable segment selection, frame stepping, reviewed
duration-preserving Split, undo/redo and whole-graph rendered export. Speed,
stickers and general simultaneous visual layers are not implemented.

- Record8/content6 separates durable navigation from content history.
  `SelectClip` increments the revision/receipt but does not change content
  timestamps, insert history, move its cursor or prune redo. Undo/redo restore
  the edit entry's selection. Earlier record decoders remain strict and changed
  writes preserve exact `.v7` bytes.
- Journal6 preserves pending Split raw text, expected revision, selected clip,
  operation ID and allocated right ID. Invalid/blank input remains recoverable;
  changed schema5 writes preserve exact `.v5` journal bytes. Saved-model but
  failed-journal acknowledgement is explicit and exact retry reconciles the
  accepted receipt before source/native revalidation.
- Split retains the left ID, selects the new right ID and preserves duration,
  downstream placement, picture/audio values and project-clock title/music.
  Native frame-grid reproof and full candidate admission precede acceptance;
  endpoints, stale revisions, unsupported candidates and clip11 reject.
- The Views panel routes multi-clip projects before legacy one-clip getters.
  A generation/revision/selection-bound actual paused image gates Split.
  Pending drafts require explicit discard before navigation/history/back.
  Unsupported multi-clip inspectors/trim/relink stay hidden, not fake-enabled.
  COPY cannot silently flatten a multi-clip graph.
- Acceptance exposed a real Media3 seek/EOS stall at a first interior
  33,333-us split. The shared composition adapter now coalesces only adjacent,
  source-contiguous spans with identical effective picture settings into one
  native video item. Saved clips, identities, frame schedules, fingerprints
  and independently evaluated audio remain separate and unchanged. Different
  sources, discontinuities and picture settings remain native boundaries.
  This is shared preview/export normalization, not rounded edit timing or an
  encoded-export preview fallback.

Primary summaries use one-decimal seconds, with admitted frame counts keeping
a one-frame / 0.0-second segment distinguishable. Integer microseconds, raw
input and full review details remain secondary, not lost or rounded in storage.
The centered image and grouped actions retain the existing design. A stale
progress label is cleared only when it is still the exact transient label;
errors are not hidden.

**Bounded debug subset verified.** Evidence and machine-readable provenance
are under `app/build/reports/selected-segments/final/`.

| Current check | API29 | API36 |
|---|---:|---:|
| Selected native storage/frame/UI/audio/service cases, same primary pair | 78/78 | 78/78 |
| First-interior-split actual paused frames / decoded export frames | 51 / 51 | 51 / 51 |
| Source identities / maximum native PTS error | A frames 3..53 / 0 us | A frames 3..53 / 0 us |
| Actual UI-authored split/M3 service output frames / stereo PCM frames | 51 / 81,600 | 51 / 81,600 |
| Title-visible frames / A/V markers / gain-fade windows | 45 / 6 / 8 | 45 / 6 / 8 |
| Maximum common A/V offset / codec gain-fade error | 42,000 us / 0.272687 dB | 42,000 us / 0.272687 dB |
| Actual process force-stop navigation/pending-draft cycles | 1 | 1 |
| Distinct final native visual configurations, corrected test-only supplement | 8/8 | 8/8 |

Host tests pass **178/178**, with zero failures/errors/skips; debug application/
test builds and current debug lint pass (**0 errors / 88 warnings**).
`SegmentBackendRecoveryTest` includes a loop over original project versions
1..7 into record8, exact recovery copies and unchanged content6. Native
write-denial, corrupt/newer data, navigation/history/redo and accepted-retry
tests remain explicit. Actual force-stops preserve exact record/journal bytes,
revision2/history1/cursor1, selection, raw `"-"` and operation/right IDs, plus
source hashes. These are one-cycle checks, not ten-cycle N5 requalification.

The analytic split is project33333/source133333 us within source
`[100000,1800000)`: one left frame and fifty right frames, duration1.7 seconds.
The UI proof uses actual import/M3 authoring, Split, navigation/history/reopen,
reviewed destination and foreground-service output. Its independent oracle
checks every frame, seam, geometry/color/title, complete audio clock,
gain/fades, original hashes and checked workspace/output cleanup. Existing
A/B/A, orientations, mono/stereo clocks, source-alias and multi-source service
pin regressions are in the same 78-case selection.

The application SHA-256 is
`3A74B2615EEF48BB5EF89BB92E063286FC218048731661935BF09158934B25A7`;
the primary test APK is
`5476C8555D4A2CCDEE9C72E042393CC0FC965259BC7197855EA810B49B5A812E`.
Both 78-case runs and real cold cycles use that same pair. The final visual
supplement uses unchanged application bytes and test APK
`AC05422D709EC5D44C696A7782281B3D908A3098E5C53E3847E05387F978E168`.
Only two Android-test files differ from the 265-input primary manifest.
Earlier failed native/capture generations remain retained, not relabeled clean.

Visual capture checks real resource bits, window orientation, system font
scales1.0/2.0, centered native images, >=48dp targets, nonoverlap, unclipped
text and scroll reachability. AppCompat night/orientation enforcement is
**test harness setup**, not a product theme switch or physical/system-night
qualification. The harness was corrected for padded viewport scrolling and
stale delegate configuration across the import pause/resume; it no longer
mistakes requested dark for actual light. Native PNGs and before/after
configuration/bounds ledgers are retained.

| Gate track | Status |
|---|---|
| Current debug package engineering | Passed only for the checks above |
| Physical/provider/thermal/sustained performance | Unverified; owner/device qualification remains separate |
| Signing, clean release provenance, external approval, hosted CI | Deferred/non-blocking; no release authorization inferred |
| Next internal engineering | One reviewed selected-segment speed slice, then local graphics/layers |

Speed ratios, downstream timing, audio pitch and overlay/layer ownership still
need explicit contracts. One existing project-clock title is not segment text
anchoring or multiple editable layers. No whole-F01/F03/F25/F35/M3, maximum
resource-envelope refresh or N5 release claim follows. No commit, release
signing, publishing, deployment or CI was performed.

### Staged M3 resource-envelope hardening (2026-11-02)

This package hardens and measures the **existing** accepted profile. It does
not expand source/project duration, codecs, channels, layers or schemas, add
caches/proxies, or claim physical-device performance.

- Planning now participates in native session admission. Validated nested
  ownership supports export/audition/preview reproof without self-deadlock;
  competing work is rejected explicitly. Title/engine work stays inside its
  admitted lifetime.
- `SequenceRenderTrace` supplies immutable current/high-water counters and
  optional callbacks outside locks, without retained event history or user
  text. A single scoped job attachment can observe the real service worker
  after durable submission and before foreground-service start.
- Resource counters describe acknowledged application ownership: session,
  original descriptors, decoder/extractor, engine owner, audition track/input,
  workspace file and destination descriptor. PCM payload is not GC reclamation;
  sampled heap/PSS is not opaque driver memory or a physical-device budget.
  `workspacePinned` means the actual render-session pin. Source-grant leases
  are checked independently through production source-usage accounting.
- Per-source/aggregate admission rejects oversized inputs before PCM/output
  work. Source snapshots, workspace/stage/output and processing-block counters
  record actual allocation/write/stat checkpoints, not only proposed sizes.
- Decoder/owner shutdown and audition Close retain uncertain ownership rather
  than releasing pins/session early. Audition cleanup covers acquisition
  failures and acknowledges owner-thread settlement. Destination-copy loops
  now observe cancellation between partial writes.

The stress graph uses two full ten-second **stereo** video assets, ten
alternating one-second clips (A `[100000,1100000)`, B `[200000,1200000)`),
and 9.984-second stereo music placed at 16000 us. Music is AAC-block-aligned
at 479,232 input frames and uses distinguishable 2350/3125-Hz carriers.
Source gains are -6/-9 dB, music -12 dB with 600-ms fades. Whole video duration
is authoritative; its genuine AAC tail is checked separately, not replaced
with a guessed source duration.

**Current-generation checks:** 158/158 host tests, debug builds and lint pass
(0 errors / 88 warnings). API29's final selection passes **14/14 clean**:
four admission tests, three envelope tests, six existing native audio/audition
regressions and the actual offline UI-to-service workflow. API36 covers those
same 14 distinct cases in retained focused runs; its initial 5/7 and subsequent
oracle failure are not relabeled clean. The final corrected maximum case
passes 1/1 on the same final application/test pair used for API29.

| Measured stress result | API29 | API36 |
|---|---:|---:|
| Independently decoded frames / cuts | 300 / 9 | 300 / 9 |
| Complete stereo project PCM frames | 480,000 | 480,000 |
| Markers / gain-fade windows | 42 / 43 | 42 / 43 |
| Maximum placement / common A/V offset | 0 / 42,001 us | 0 / 42,001 us |
| Maximum codec gain/fade error | <=0.090534 dB | <=0.090534 dB |
| Peak tracked PCM payload | 7,711,744 B | 7,715,840 B |
| Maximum processing block | 4,096 frames | 4,096 frames |
| Peak source snapshots | 953,621 B | 954,338 B |
| Peak workspace / encoded stage | 3,374,255 / 500,393 B | 3,374,972 / 500,393 B |
| Destination bytes written | 429,884 B | 420,228 B |
| Sampled peak app Java heap / PSS | 18,078,976 B / 77,586 KiB | 19,495,504 B / 89,166 KiB |
| Live resources after completion / session pin | 0 / false | 0 / false |

The PCM ceiling **7,811,072 B**, 4096-frame block, 64-MiB workspace and
32-MiB stage/output bounds are asserted. Separate bounded padded-file tests
reject **16 MiB + 1 B** per source and **28 MiB + 1 B** aggregate before PCM
or destination work. The low-entropy fixture does not approach the stage/output
byte ceilings; this is not full-entropy or every-cap-combination qualification.
The numerical gates stay at PTS <=1 us, placement <=33,334 us, common A/V
<=50,000 us and gain/fades <=0.5 dB. Original hashes and verified cleanup pass.

Cancellation is exercised against actual service-owned **PCM and ENCODE**
work. Terminal CANCELLED (never COMPLETE), settled worker, zero tracked
resources, unpinned session, removed owned workspace/output and independently
released source-use leases are checked. Forced native/descriptor release
failure, shutdown refusal/interrupted join, cancellation during partial
OUTPUT_COPY, actual stage/workspace exhaustion/ENOSPC and provider deletion
refusal remain unverified fault paths, not passed gates.

Evidence and exact APK/source/document hashes are under
`app/build/reports/m3-resource-envelope/final/`. Earlier failures are retained:
a test used an incorrect provider authority, and its first A/V oracle added
nearest-video-frame quantization to a subframe event. The corrected oracle
uses actual decoded video PTS plus the fixture's predetermined subframe offset;
it retains raw anchor/old distance, counts the source AAC delay, and changes no
fixture, codec clock or threshold.

Physical audio routes/audibility, thermal/sustained throughput, broader
providers and larger/longer profiles remain unverified. No release/signing,
commit, publication, deployment or CI was performed. Next is bounded resource
failure-path qualification (partial output copy and uncertain release), not an
automatic M4/profile expansion.

### Staged M3 offline UI-to-service workflow (2026-11-02)

The missing next piece was successful **UI-driven integration**, not another
renderer, schema, title or mixer implementation. Earlier editor tests seeded
accepted projects and earlier combined media tests constructed graphs directly.
`EditorOfflineWorkflowTest` now drives the actual controls and activity-result
boundaries; `M3OfflineWorkflowOracle` independently checks the completed output.
No application code, dependency, permission, schema or profile changed.

- A fresh offline debug install/start imports a local video through the actual
  `ACTION_OPEN_DOCUMENT` launch/result, obtains durable access, accepts two trim
  edits, then applies manual picture settings, a static authored title and
  source/music settings through their real review/Apply controls.
- The fixed graph is one clip `[100000,1800000)` us; portrait 720x1280/FIT;
  crop `(.02,.02,.98,.98)`, 90-degree rotation, mirror-X, scale `.8`, position
  `(.05,-.025)`, exposure `.5 EV`, contrast `.75`, neutral saturation `1`.
  Grayscale fixtures prove exposure/contrast, not nonneutral saturation.
  White regular CENTER `"HH"` uses box `(.1,.1,.35,.15)`, size `.06` and
  interval `[100000,1600000)`. Source gain is -6 dB; music `[0,1350000)` is
  placed at 350000 us with -6 dB gain and 600000/300000-us fades.
- Back-to-projects/reopen preserves exact accepted bytes, graph/IDs, revision
  5, five history entries/cursor 5 and a current-revision actual native frame.
  Read-only state inspection does not seed a graph or mutate selection.
- The visible export control opens real RENDER review/confirmation and
  `ACTION_CREATE_DOCUMENT`. A fresh fixture-provider destination is returned
  to that actual launch. The durable foreground service is observed, the
  editor is backgrounded while it owns the job, and terminal COMPLETE,
  immutable graph/approval equality and workspace/grant cleanup are checked.
- Six checkpoints assert actual airplane mode and no default/connected
  network. The test records 18 UI stages, real OS grants and unchanged original
  SHA-256 values. This qualifies the supplied local fixture providers, not
  every Android document picker/provider or physical audio route.
- The independent reference retains only hashes/scalars between preparation
  and production work. It uses closed-form geometry, decoded source facts,
  fixed pixel probes and fresh AAC extractors including negative preroll.
  No post-output alignment search, silence padding or tolerance relaxation
  substitutes for the expected graph.

**Final exact checks:** debug application/test assembly and lint pass
(0 errors / 87 warnings). The same final APK pair passes the one complete
workflow **1/1 on API29 and 1/1 on API36**, zero failures/errors/skips.
The existing 152-unit/190-case music evidence is retained against its own
generation, not relabeled as a newly rerun suite. All 235 prior source inputs
still match; the only application-source-tree additions are the two test files.

| Independent completed-output check | Actual result on each API |
|---|---|
| Video/profile/clock | 51 actual decoded identities/PTS; 720x1280 SDR AVC/AAC; 1,700,000-us output; PTS <=1 us |
| Picture interpretation | Fixed transformed edge brackets <=1 pixel; four adjusted corner probes and background within 8 RGB codes |
| Title interpretation | Visible on 45 frames, absent on six; opaque probe within 14 RGB / 10 Y codes; no new whole-glyph/cross-device-font claim |
| Audio completeness | Every one of 81,600 stereo project PCM frames covered, with no decoder shortfall filled |
| Source/music timing | Six distinguishable markers; maximum placement error 0 us; common A/V offset 42,000 us against one-frame / 50,000-us gates |
| Source/music gain/fades | Eight windows; maximum codec error 0.272687 dB, rounded upward, against 0.5 dB |
| Preservation/ownership | Exact reopen, approved graph, original hashes, actual service ownership/background completion and checked scoped cleanup pass |

Evidence, APK hashes, source/document manifests, XML/per-test logs and full
native JSON ledgers live under `app/build/reports/m3-offline-flow/final/`.
The application remains
`acd62dcf0cc2ba381ed2fa4180fffbb952ad0e5a93f1d93a7bc03274075bd6c2`.
Two failed harness generations remain separate: output fixture administration
initially preceded its real grant, and the oracle initially compared nominal
2,000,000-us music duration rather than its exact native declaration
(API29: 2,005,333 us; API36: 2,000,000 us). Required duration metadata and all
authored ranges/output counts remain strict; no fallback or encoder change
was introduced.

This closes the original manual text/audio **vertical-slice proof within the
bounded M3 profile**. Full feature rows, full-profile/max-source resource
qualification, longer sources, physical providers/routes/performance and
distribution remain separate. The next internal package is measured
resource-envelope hardening at the existing limits, not automatic M4 scope,
source-limit expansion, signing, release or CI.

### Staged M3 source sound and one local music track (2026-11-02)

The bounded F35 implementation adds per-clip source mute/gain and one
user-supplied music track. It does not add recording, a music library,
resampling, envelopes, ducking, normalization or a general multitrack editor.
Release/signing/CI remain separate and non-blocking for local development.

- `ClipAudio` uses integer milli-dB in `[-60000, 12000]`; amplitude is
  `10^(milliDb / 20000)`. `MusicTrack` has stable track/source identities,
  end-exclusive source trim, project placement, gain and linear-amplitude fades.
  Split copies clip audio while music remains on the project clock.
- The source catalogue includes music without treating it as video. Existing
  single-clip controls still require exactly one video source/clip, excluding
  only the known music source. Relink, trim and visual/title changes preserve
  audio or reject incompatible retained ranges; they do not silently clamp,
  drop music or adopt/resize a canvas.
- Record schema 7/content schema 6 preserve audio/history and exact `.v6`
  migration copies. Frozen older codecs reject audio-bearing content rather
  than stripping it. Audio review/commit is atomic, revision-bound and
  idempotent on exact operation retries; music removal can be metadata-only
  even when media is unavailable.
- Music input is seekable ISO M4A with exactly one unencrypted AAC-LC track,
  48 kHz mono/stereo. Other music formats/rates are rejected, not converted.
  Source audio remains subject to the qualified renderer profile.
- Shared bounded PCM analysis/preparation uses a global 48,000-frame/s clock,
  4,096-frame blocks and Double accumulation. Source counts are
  `ceil(sourceOut*48000/1000000) - ceil(sourceIn*48000/1000000)`, placed at
  `ceil(projectStart*48000/1000000)`; authored microseconds do not change.
  No decoder shortfall is padded as successful media. Nonzero fades require
  at least two effective samples and nonoverlapping effective ranges.
- Music-present output is stereo; mono duplicates at unity into L/R.
  Source-only changes preserve the qualified active channel layout.
  Explicit all-muted/no-music output has no audio track. Missing/unreadable
  media is never interpreted as mute or silence.
- Sample-peak analysis precedes PCM16 narrowing, with representable bounds
  `[-1, 32767/32768]`. Warned metadata may save, but clipping blocks Listen,
  render approval and service execution. No limiter, saturation or automatic
  normalization is used. This is sample-peak analysis, not a true-peak or
  loudness guarantee for lossy AAC.
- Audio-edited renders retain the ten-second/ten-clip/two-video-source bound
  plus one music source. **Each whole declared video/music source must also
  be at most ten seconds**, not merely its selected trim. Longer AAC assets
  are rejected even when small and only a short segment is selected.
  Other bounds are 16 MiB/source, 28 MiB aggregate snapshots,
  32 MiB output and 64 MiB workspace. The aggregate reduction applies only
  to the new audio-edited path. Audio-emitting edited sequences require total
  duration divisible by 125 microseconds (`AUDIO_CLOCK_PROFILE`); individual
  music endpoints remain authored microseconds. The owned PCM WAV stage is
  internal, not WAV import/export support.
- Required audible sources decode from source zero through EOS. The
  4,096-frame processing block does not bound total source storage: each
  decoder reserves 488,192 PCM16 frames (480,000 plus 8,192 allowance),
  976,384 bytes mono or 1,952,768 stereo plus array overhead, then copies the
  used PCM. Preparation may retain multiple source arrays. These are explicit
  engineering allocation/rejection limits, not maximum-envelope, long-source
  or physical low-memory performance qualification.
- Render approval 4 binds audio analysis/proof and complete source identity.
  COPY refusal covers audio edits. The foreground service still owns exports,
  all-source alias checks, live source pins, fresh destinations and verified
  owned-output cleanup.
- Editor journal 5 persists request-bound music picker context, known URI,
  offered flags and prior grant ownership **before** permission acquisition
  or probing. Null metadata is an explicit unfinished check. Stale callbacks
  cannot consume newer requests. Pending/live/history/recovery/job references
  protect grants; pre-existing grants are not owned by a failed selection.
- Views provide grouped sound cards, On/Muted radios, gain/placement/fade
  sliders, primary drag trim and optional exact numeric controls. Primary
  timing/peak summaries are presentation-only; exact values remain in details.
  Raw invalid drafts and exact action/revision/opID survive recreation.
- Listen uses the same prepared mix over a still, not moving A/V preview.
  Frame rendering and audition are serialized against the exclusive native
  render session. Focus loss/duck/noisy/background stop or pause without
  auto-resume; owned resources/pins persist until actual Close. After process
  death, the dedicated audition cache is reconciled before the next audition,
  not immediately on every cold start. Export workspaces are not swept.

**Bounded debug verification:** evidence is retained under
`app/build/reports/m3-music/final/`, with failed/intermediate generations kept
separately. This verifies the scheduled subset, not all F35, full M3 or N5.

| Executed check | Actual result |
|---|---|
| Host unit suite and debug assembly | 152/152; application/test APK builds pass |
| Debug lint | 0 errors / 87 warnings |
| API36 current-application regression selection | 189/190 initially; one stale journal-schema expectation corrected, preserving migration/mode/byte checks; corrected case 1/1 passes on a separately retained test harness |
| API29 identical 190-case selection | 188/190 initially; API29-specific write-failure fixture and oversized independent oracle corrected; exact two-case supplement 2/2 passes without changing the app or increasing its heap |
| Final-harness cross-API supplement | Real denied journal write plus strict mixed output pass 2/2 on API36 as well; original full runs are **not** relabeled clean |
| Independent mixed A/B/A/title output, each API | All 51 decoded video identities/PTS/title visibility and all 81,600 project PCM frames verified; duration 1,700,000 us; seven markers have maximum placement offset 0 us and common A/V offset 42,000 us against one-frame / 50,000-us gates |
| Encoded gain/fades, each API | Eight windows; maximum codec error 0.272484 dB (rounded upward) against the unchanged 0.5-dB limit; pre-encoder PCM SHA-256 matches the independent quantized oracle exactly |
| Other media/service checks | Mono/stereo source decode, clipping refusal, actual video-only all-muted output, foreground/background export, all-three-source aliases/live pins, fresh destinations and verified cleanup pass |
| Native Views captures | Two API36 captures plus three explicitly configured API29 captures: actual title/music frame at 133,333 us, light/100%, dark/200% clipping and actual 2340x1080 landscape/200%; night bits, orientation/window aspect, touch targets and actual bitmap are checked |
| Focused real process death | One actual force-stop cycle per API; new PID, exact acknowledged record/history/journal, unknown pending URI/flags/ownership and original hashes retained; owned PCM orphan cleanup preserves the export sentinel. This is not the N5 ten-cycle gate |
| Raw recovery | Native complete recovery Bundle measures 45,400 bytes before/after recreation on API36, below 64 KiB; exact action/revision/opID and other raw editor state are retained |

The current application SHA-256 is
`acd62dcf0cc2ba381ed2fa4180fffbb952ad0e5a93f1d93a7bc03274075bd6c2`
(`0.1.0`, code 1, debug). Test-only harness generations, APK hashes, source
inputs, class selector, XML/per-test logs and numerical ledgers are retained
separately; the 189/190 and 188/190 full-run APKs are not overwritten or silently
combined into a clean-run claim.

Diagnostic corrections are explicit: the first independent AAC oracle sought
past negative preroll and then applied decoder delay again; fresh separate
extractors restore full coverage without encoder changes or silence padding.
An ambiguous 990-Hz fixture and a silent legacy-head precondition were replaced
with independently identifiable carrier/trim fixtures; original failures remain.
The oracle initially retained over 13 MiB of sample arrays on API29's actual
16-MiB growth limit. Lazy PCM16 views, a 326,400-byte quantized reference and
16-KiB streamed hashing remove co-residency with production, without raising
the heap or loosening numerical gates. True write denial now covers both
AtomicFile implementations instead of assuming `.new` exists on API29.

Capture labels are not proof: API29's system night mode is locked and its
settings-based rotation did not change the app window. Those earlier captures
remain light/portrait evidence. Harness-only `captureNight=light|dark` and
`captureOrientation=portrait|landscape` explicitly request and verify actual
app resources/window aspect, restoring test state afterward. No production
theme/orientation setting was added.

Physical audibility, headphone/Bluetooth/noisy-route qualification, low-memory/
thermal performance, the maximum source/profile envelope, long-source support
and ten-minute drift remain unverified. Emulator host audio is disabled.
Signing, release provenance/approvals and CI remain deferred/non-blocking; no
commit, release signing, publication or deployment was performed. Next is a
bounded M3 end-to-end offline user-flow/resource-hardening package, not an
automatic M4 or full-feature completion claim.

### Staged M3 static manual titles (2026-11-02)

The next local-development package adds **one optional static title on the
sequence/project clock**, not a generic layer stack, subtitle engine, animated
title pack or imported-font library. It follows the verified visual/compact-editor
packages below. M1/N5 release requalification, signing and CI are not prerequisites
and were not run as part of this package.

- `StaticTitle`, `TitleBox` and `TitleChange` preserve a stable UUID, exact text,
  end-exclusive Long microsecond interval, system sans-serif NORMAL/BOLD, opaque
  RGB, logical START/CENTER/END alignment, normalized box and font size. Font size
  is 0.02-0.12 of canvas height, independent of UI density/font scaling. One title
  is the explicit bound; rich spans and imported fonts are not represented.
- Title visibility samples `startUs <= scheduledProjectFrameUs < endUs`.
  Off-grid endpoints are preserved; an interval containing no scheduled output
  frame is rejected. Trim/relink cannot silently clamp or discard a title that
  no longer fits the sequence duration.
- Native `StaticLayout`/Canvas provides FIRSTSTRONG_LTR/root-locale shaping and
  one bounded bitmap shared by preview/export. Actual glyph ink, not only advance
  widths, must fit the authored box/canvas. Measured bearing padding fixes a
  mixed Hebrew/Latin END-alignment overhang without clipping, changing text,
  resizing fonts or enlarging the authored box. At most four layouts reuse bounded
  scratch. The 5% safe area is a warning, not automatic reframing.
- The title is composited after clip transforms/adjustments. sRGB coverage is
  explicitly unpremultiplied/linearized and blended in linear BT.709; adjustment
  Compare does not remove the title. No display-only View overlay or additional
  dependency substitutes for exported pixels.
- Native proof profile
  `static-title-v2-srgb-linear709-ink-padding-frame-start` binds title, canvas,
  platform family/style, SDK/build, line layout, bearing padding, ink bounds and
  canonical raster SHA-256. Actual fallback faces are explicitly **UNKNOWN**,
  not inferred from a family name. Known missing glyphs, unsupported required
  cluster verification and overflow block Apply/export while preserving raw text.
  Cross-device font identity is not promised.
- Schema-6 edit records/content schema 5 preserve authored title fields and
  complete history; changed schema-5 records retain exact `.v5` recovery bytes.
  Legacy content/approval codecs and fingerprints remain explicit/readable.
  Render approval 3 binds native proof; old title-proof versions remain readable
  but require fresh execution review. The service rerasterizes/rechecks proof
  before destination access. Editor/export journal envelopes are unchanged.
- `ProjectStore.reviewTitle` constructs an immutable candidate review;
  `commitTitle` revalidates and performs one atomic `SetTitle` history operation.
  Stale edits fail, failed saves retain the exact proposal, and identical operation
  retries reconcile before reproof without duplicate history. Initial title plus
  explicit default-landscape canvas adoption is atomic; deletion retains canvas
  and does not require readable source/font reproof.
- `requiresRenderedExport` extends COPY refusal through planner/inspection,
  approval, exporter and ViewModel review. Title-aware source replacement uses
  the reviewed render proof. Export ownership, source pins, fresh destinations
  and verified cleanup remain in the durable foreground service.
- The Views title card uses compact grids, radio choices, style/color dropdowns
  and secondary precision controls. Review shows an actual candidate frame;
  Apply requires its current revision/generation/operation marker. A concise
  font/layout summary keeps blockers visible; the complete technical receipt is
  secondary/default-collapsed. The existing one-decimal trim display is unchanged.
- Raw text is bounded to 16,384 UTF-16 units with whole-edit rejection, not silent
  truncation; accepted title text is bounded to 4,096 units. Text, UTF-16 selection,
  composing range and raw numeric drafts survive recreation/failure within a
  measured <64 KiB Parcel budget. Typing, blur and keyboard Done do not auto-save
  titles, and Apply remains blocked during active composition.

The existing three SDR canvases and render/workspace caps remain unchanged.
Title raster is at most 921,600 pixels/4 MiB, scratch at most 8 MiB, with owned
release and no per-frame reshaping. These are engineering limits, not physical
performance or realtime-preview promises.

**User-approved lossy-output qualification decision:** an API-29 faint edge
measured analytic RGB 51, native preview/pre-encoder RGB 50 with YUV
`59,128,128`, then decoded RGB 29 with YUV `41,128,128`. A neighbor redistributed
detail while opaque RGB stayed 115/116. This localizes spatial reconstruction
distortion after input, not a native gamma/premultiplication error; the ledger
does not identify encoder versus decoder exclusively. The user explicitly
approved strict analytic native/pre-encoder alpha and decoded opaque-color gates,
plus decoded fixed half-coverage bounds/bidirectional contours within one output
pixel per axis. No image alignment search, sample snapping, bitrate/profile
change or widened faint-edge RGB tolerance is permitted. The original failed
decoded-AA values remain codec-quality evidence, not relabeled passes. This
contract's executable verification passes; it does not promise exact lossy
antialias colors or universal device quality.

**Final debug verification:** 126 host tests and debug builds/lint pass
(0 errors / 77 warnings), with all 209 frozen source/build inputs matching.

| Executed check on the retained title generation | Exact result |
|---|---|
| Host unit suite | 126/126, zero failures/errors/skips; includes negative contour cases for 1 px versus 2 px displacement, missing strokes/holes and oversized bounds |
| API 36 title/regression selection | 123/123, zero failures/errors/skips |
| API 29 identical selection | 122/123; one synthetic video-fixture encoder timeout before app behavior, zero errors/skips |
| API 29 unchanged isolated retry of that exact case | 1/1 passed in 20.176 s on the same APK pair; all 123 distinct behavior cases are covered after retry, but the original full run is **not** relabeled clean |
| Focused API-29 composing/recreation verification | 5/5 identical cycles after the measured focus-boundary fix; original live-span assertions unchanged |
| Native API-36 title captures | 4/4: actual saved-title frame at project time 133,333 us inside `[100001, 4000000)`, portrait/landscape windows, light/100% and dark/200%, RTL/combining text and >=48dp controls |
| Separate title + original-source AAC supplement | 1/1 on each API 29/36; one test loops mono/stereo, independently checks all 51 A/B/A video frames/PTS, title visibility across seams, AAC duration/channels and all marker offsets <=50 ms |

The final selector covers the new layout/recovery/render/service/widget/editor
cases and relevant existing command, migration, sample-copy export, job lifecycle,
paused preview, branding and compact-editor regressions. Real foreground title
export is independently decoded through backgrounding and cancellation, retaining
source hashes and verified workspace/output cleanup. It is not a full N5 suite,
ten-minute rendered-A/V test or physical qualification.

The IME diagnostic traced correct Bundle/live restoration followed by asynchronous
raw VideoView attachment stealing focus and causing framework `finishComposingText`.
The stage now blocks descendant focus and clears constructor focus; native
controller attachment waits for explicit Play. No finish callback is suppressed,
no cached span substitutes for a live assertion, and no wait was extended.

Evidence: `app/build/reports/m3-static-titles/final/` retains APKs, source inputs,
unit/lint XML, exact `selector.txt`, per-API results, unchanged fixture retry,
native PNG/JSON captures, `summary.json` and the explicit `quality-decision.json`.
Rejected runs and diagnostic ledgers remain in `intermediate/`. An API-36 host
emulator process/transport exit interrupted an earlier run; its incomplete
31-case outcome remains infrastructure evidence, not an app pass. Prior visual,
UI and N5 totals are not transferred to changed title APKs.

The original-source audio supplement is **not a music-track feature**. It uses
the unchanged application APK with a separately hashed instrumentation APK that
adds one test to `StaticTitleRenderTest`. Its proof is under
`source-audio-supplement/`; primary/current source manifests and harness hashes
are recorded separately. The primary 123-test totals are not relabeled 124-test
runs. This short landscape reference does not establish ten-minute, all-profile
or physical A/V qualification.

Commands used:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --console=plain
$selector = (Get-Content 'app\build\reports\m3-static-titles\final\selector.txt' -Raw).Trim()
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$selector" --no-daemon --console=plain
```

Serial device runs used task-owned API-36 host GLES3 and API-29 SwiftShader GLES3
helpers. The failed fixture case was rerun unchanged with
`EditorTitleIntegrationTest#savedTitleRoutesTheEditorOnlyToTypedRenderedExportReview`.
Native capture used `EditorVisualControlsTest#captureGrantedOneClipEditor`,
`titleTextCase=static|rtl|combining`, `sourceTimeUs=133333` and an explicitly
verified window/theme/font configuration.

Next: one local music-track package.
M3 remains incomplete until its separately scheduled music/end-to-end slice;
physical, long-render, accessibility-operator and release gates remain explicit.

### Staged M3 visual package (2026-11-02)

This section supersedes earlier implementation descriptions where they say there
is no visual graph, schema-4 is the latest project record, or undo has no UI.
Historical test receipts below remain tied to their original APKs.

The approved package is F04/F05/basic F19 plus the necessary F01/F03 editor and
F64/F65 recovery/reference integration. It is not roadmap M4, a multi-track
timeline, or completed M3. Two engineers owned media/storage and Views/UI in
parallel; the coordinator owned frozen interfaces, export/relink integration,
serialized qualification and evidence. Matching project skills were explicitly
invoked. No new rendering dependency was introduced.

- `VisualState.kt`, `VisualGeometry.kt`, `VisualGlEffect.kt` and the shared
  composition retain reversible per-clip crop, independent mirrors, right-angle
  rotation, Fit/Fill, scale and translation. Metadata orientation applies once,
  before oriented-source crop; mirrors precede user rotation. Pixel-center math
  rejects subpixel crops and non-square pixels instead of guessing geometry.
  Scale is 0.1-4 and normalized translations are -1 through 1 canvas dimensions.
- Explicit canvases are 16:9 1280x720, 1:1 720x720 or 9:16 720x1280 with named
  opaque RGB backgrounds. `canvas=null` retains legacy sizing; a neutral Apply is
  a no-op, not an implicit conversion to landscape. Non-neutral visual changes
  require an explicit bounded-render interpretation, disclosed before Apply.
- Exposure (-2 through 2 EV), contrast (0-2 about linear 0.18), then luminance-based
  saturation (0-2) run in linear BT.709, followed by final clamp. Reset and
  ephemeral adjustment-only Compare do not mutate originals or approved exports.
- Visual rendering uses raw YUV images, explicit BT.709 conversion and native
  texture-input timestamps through the same preview/export effects. This avoids
  the measured API-36 goldfish RGB-Surface BT.601 mismatch; it is not universal
  decoder color detection. Source-bound coded geometry survives decoder-normalized
  descriptors. Composition offsets apply once and Java-default processor/graph
  callbacks are explicitly forwarded. Visual encoding also converts actual
  offscreen RGBA frames explicitly to limited-range BT.709 YUV in the codec's
  stride-aware native input planes; it does not rely on an implicit RGB-Surface
  encoder matrix. A bounded exact native configuration/input-image probe handles
  inaccurate advertised portrait capabilities without resizing or transposing
  output. Native rejection remains an explicit failure. Native AAC policy/clock
  remains separate.
- Schema-5 edit records/content schema 4 persist canvas/visuals, graph, history,
  selection and operation receipts atomically. Legacy schemas/approval codecs
  remain readable. A changed schema-4 record preserves exact `.v4` recovery bytes;
  grants account for current/undo/redo/migration sources. Failed/stale saves retain
  the candidate and operation ID, never a saved acknowledgement. Unknown or corrupt
  data is not overwritten or silently flattened.
- `EditorPreviewFrame`, `TrimRangeView`, `VisualInspectorView` and the activity use
  a centered stage, compact heading, primary dual-handle trim rail, secondary
  precision panels, real visual controls and durable undo/redo. Canonical times
  stay Long microseconds; gesture Floats never round-trip untouched endpoints.
  CANCEL/detach does not commit. Invalid raw/IME drafts remain separately
  recoverable. The loading VideoView remains visible so its Surface can be created;
  native first-render readiness is not inferred from preparation alone.
- The composed editor preview is an actual **single-target decoded bitmap**, not
  realtime playback or a display-only filter. Generation/revision/selection checks
  reject stale results; replaced/stale images are recycled. Raw VideoView playback
  remains explicitly approximate. Application stage chrome is not exported.
- Visual relink review uses an immutable candidate proof showing coded/oriented
  dimensions, metadata rotation, canvas and retained Fit/Fill/crop/pose. Confirm
  reprobes and replans that exact candidate before revision-checked commit;
  unsupported or changed geometry fails without fallback. A pre-commit review is
  not reused as a post-commit export approval.
- COPY planning, inspection, approval construction and export reject visual
  content before destination access. Visual RENDER review binds the full graph,
  revision and all source proofs. Execution, cancellation, source pins, fresh
  destinations and verified owned-output cleanup remain foreground-service owned.

The existing bounded envelope remains two sources/ten clips/ten seconds, 16 MiB
per source, 32 MiB stage/output and 64 MiB workspace. Visual decode admits one
frame, uses a two-image reader and bounded reusable RGBA storage with owner-thread
release. These are engineering limits, not measured physical performance budgets.

Frozen media/editor baseline: **102 host tests passed**, zero failures/errors/
skips; debug application/test assembly and lint passed, **0 errors / 66 warnings**.
All **182 source/build inputs**, matching APKs and exact selected device reports
are retained under `app/build/reports/m3-visual-editing/verified-media-editor/`.
Both API 29 and API 36 passed **186/186 selected checks**, with zero failures,
errors or skips, on that identical APK pair. Application/test SHA-256 prefixes
are `B5469203F4DB` / `98F053E1D943`; all 182 frozen inputs matched at closure.
The selection includes seven independently decoded visual cases, five visual
recovery cases, sixteen widget cases, eight real-editor integration cases and
the relevant existing command/recovery/grant/preview/AAC/export/service regressions.
It is a package selection, not the complete N5 release suite. The previous
generation's API-36 186/186 pass and API-29 six-failure result remain archived
together in `intermediate/api29-output-color-generation/`. The corrections add
explicit output YUV and a denied-save fixture that first proves a real
AtomicFile write fails; RGB tolerances, output dimensions and timing gates are
unchanged. Intermediate failures are not merged into passing evidence. No release
qualification is transferred from N5 or the earlier 77/123/123 renderer checkpoint.

The matching baseline's five API-36 native captures verify both themes, 100%/200% text, portrait and
**landscape windows** (1920x1080, configuration orientation 2), visible trim
handles/time labels, and reachable inspector regions with no recorded control
boundary failures. The same 1080x1920, rotation-zero portrait corpus that measured
-300 px left alignment now measures **0 px**, and **-0.5 px at 200% text**. Its
later 1,500,000 us frame has 36/36 non-black source-oracle/native samples; early
near-black fixture frames were not waived as visual proof. These screenshots
prove layout/readiness, not renderer color correctness or full accessibility.

The final landscape-capture investigation found repeated native plane-descriptor
reads in conversion (about 2.76 million per 720p frame). Plane/buffer/stride
caching removes them without changing bytes, rotation or timestamps. Padded,
direct/shared-interleaved planes, four rotations and cancellation have focused
unit coverage. Both formerly failing landscape captures pass the unchanged
deadline. Their native ledger records 360 ms and 240 ms for two 1280x720 frame
conversions on the API-36 emulator. These are individual conversion observations,
not end-to-end scrub p95, realtime playback or physical performance qualification.

Verification commands:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --console=plain
$selector = (Get-Content 'app\build\reports\m3-visual-editing\verified-media-editor\selector.txt' -Raw).Trim()
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$selector" --no-daemon --console=plain
```

The device command ran serially with `ANDROID_SERIAL=emulator-5582` (API 29,
SwiftShader GLES3) and `emulator-5580` (API 36, host GLES3), checking source and APK
hashes before/after each. Native captures used
`EditorVisualControlsTest#captureGrantedOneClipEditor`; actual landscape policy
was verified in configuration rather than inferred from a landscape source.

The user's subsequent UI refinement requests one-decimal trim summaries, compact
action grids and radio/dropdown fixed choices. That presentation-only follow-up
is now verified separately:

- `EditorTimeDisplay.kt` formats trim summaries and spoken endpoints to one
  decimal second. Canonical Long microseconds, untouched endpoint precision,
  gesture/retry payloads and secondary exact millisecond inputs are unchanged.
- `EditorActionGrid.kt` groups related actions with adaptive columns and large-text
  reflow. Fit/Fill and aspect ratios use labeled Material radio choices; background
  and quarter-turn rotation use named dropdowns. Legacy original sizing has no
  falsely selected ratio/background. Binding/restoration emits no edit callbacks.
- **104/104 host tests**, **53/53 focused Android tests on each API 29/36**,
  debug app/test assembly and lint **0 errors / 69 warnings** pass. The selection
  covers widgets, real editor/visual relink, raw input/recreation/recovery,
  command integration, branding and visual storage. `git diff --check` passes.
- Five matching native API-36 capture cases pass, including actual portrait and
  landscape windows, light/100% and dark/200% text, open rotation/background menus,
  one-decimal readouts, radio state and adaptive grids. All recorded control
  reachability failures are empty; targets meet the actual >=48dp contract.
  Popup visible bounds are converted from window to screen coordinates before
  comparison. Rejected construction/measurement results remain separate.
- Evidence: `app/build/reports/m3-friendly-controls/final/`, with **185 frozen
  source/build inputs**, matching APKs, exact `selector.txt`, XML, native PNG/JSON
  and menu geometry. App/test SHA-256 prefixes: `84117487C3C9` / `BD37D6F15844`.
  This generation changes UI/resources/tests only; renderer, project, storage,
  approval and service source hashes remain identical to the media baseline.
  Its focused 53-test results do not relabel the baseline's 186-test totals as
  current-APK runs.

| Gate after this package | Status / exact boundary |
|---|---|
| Current UI engineering | Passed: 104 units, 53 focused tests per API and five native capture cases on the retained UI generation |
| Shared media/sequence engineering | Passed on its separate frozen baseline: 102 units and 186 selected tests per API; media source unchanged by UI follow-up |
| Current full N5 kill/ENOSPC/long/offline requalification | Not rerun by this UI package; prior alpha receipts remain historical, not transferred |
| Physical codecs/providers/performance and spoken accessibility | Unverified; reference devices/operator testing required |
| Signing, clean release provenance and external approvals | Owner-dependent release gates remain open; no key generation, commit or release signing authorized |
| Hosted CI | Explicitly deferred; non-blocking for internal engineering |
| Next internal package | Bounded static manual titles; local music remains a later separate package |

Remaining gates: physical codecs/providers, full-resolution long rendering,
peak-memory/thermal/interactive latency, spoken TalkBack/switch review, signing,
clean release provenance and external approvals. Signing/release/CI do not block
the next technically verified internal package. Static titles and one local music
track remain separate work; no M3-completion, watermark, network/account/model,
commit, release-signing or publishing claim is made.

### M1/N2 decision (2026-10-29)

Retain Views and `AtomicFile`: the current one-source model does not justify a UI/database rewrite. Use AndroidX `ComponentActivity`, Activity Result contracts and a lifecycle ViewModel with coroutine export ownership. Keep project times in integer microseconds. Add explicit schema validation, lossless version-1 reads with a preserved migration copy before the first version-2 save, autosave-before-acknowledgement, and a separate atomic editor/job journal. Unsupported or corrupt originals must never be overwritten by ordinary save. Tests must exercise real Android atomic storage, not mocked default API results.

N2 originally retained foreground-only export. The N4 decision and verification below supersede that ownership model; the N2/N3 sections remain historical evidence, not descriptions of the current service implementation.

- `app/src/main/java/org/libreframe/app/MainActivity.kt`: local project list, Android document-picker import/export, preview, and trim controls.
- `EditProject.kt` / `EditSequence.kt`: immutable project/source/clip/sequence snapshots, integer-microsecond source/project ranges and a guarded one-clip compatibility view.
- `ProjectStore.kt`: version-tagged JSON in app-private storage, written with `AtomicFile`.
- `EditCommands.kt` / `ProjectEditStateJson.kt`: headless split/undo/redo, bounded immutable history and schema-4 revision-checked atomic command records.
- `TrimExporter.kt`: bounded-buffer sample-copy export with output sync and independent sample/timing read-back before completion.
- `app/src/test/java/org/libreframe/app/EditProjectTest.kt`: trim-range and source-preservation tests.
- M1/N1 adds `SampleCopyFlags.kt` and five regression tests for explicit extractor-to-codec flag conversion and unsupported-sample rejection, plus the Android verification CI workflow.
- M1/N2 adds `ProjectJson.kt`, `AtomicTextFile.kt`, `EditorJournal.kt`, `EditorViewModel.kt`, `TrimInput.kt`, three trim-input unit tests, and 17 Android storage/editor recovery tests.

The editor uses Views, `AtomicFile`, AndroidX Activity Result contracts and a lifecycle ViewModel for editor/media operations. N4 moves export execution into `ExportService`, with a process-shared coordinator and status exposed through StateFlow. It does not retain an activity. There is no Compose, Room, or DataStore migration. The explicit `configChanges` bypass was removed so normal activity recreation is exercised.

Projects reference a persisted Storage Access Framework URI; they do not copy source media. Export requires a fresh empty, seekable read/write destination with durable access. Failure/cancellation deletes only an owned output and verifies its absence; refusal or unverifiable deletion identifies the exact URI and is not reported as successful cleanup. An unavailable source is reported while keeping the saved draft; N3 implements confirmed in-project relinking.

Timestamps are integer microseconds. Schema-3 content snapshots store a sequence identity, source records (identity, URI, display name, duration) and ordered clips (identity, source identity, end-exclusive source range, project start). Schema-4 project records add revision, history/cursor, selected clip and the last typed operation receipt in that same AtomicFile. Clip duration determines its end-exclusive project end with checked overflow; mapping is explicitly 1:1, without retiming. Sequences remain nonempty and contiguous from zero; gaps/overlaps are rejected rather than choosing a ripple or gap-background policy. There are no layers, effects or templates.

Schemas 1/2/3 decode without writing the original. Legacy one-source node identities are deterministically derived from the project UUID; schema-3 sequence IDs are preserved unchanged. Migration initializes revision zero, empty history and first-clip selection. Before replacement, the store syncs and verifies byte-exact `.json.v1` / `.json.v2` / `.json.v3` recovery copies; a differing existing copy blocks saving. The content codec stays at schema 3 for immutable approval/history snapshots; an explicit state decoder handles schema 4, avoiding accidental interpretation of schema-3 sequences as legacy one-source files. Unknown fields/versions/actions, malformed UTF-8/JSON, fractional timing, invalid references/ranges/history/cursors/selections, duplicate identities and file/ID mismatches fail explicitly. Normal saves refuse to overwrite unreadable/newer-schema files. Original media is never deleted by recovery actions.

Source/clip/history lists are defensive, unmodifiable snapshots. `ProjectStore.create` is create-if-absent; legacy `save` is create-only with an identical-content no-op, not an unchecked replacement. `commit` reads, compares the expected revision, reduces and verifies the write under one process-wide store lock. Every accepted split, undo, redo or history reset increments revision, so returning to an identical graph cannot revive a stale writer or approval. The last typed receipt makes an identical operation-ID/base-revision/action retry a no-write reconciliation; changed payloads or older stale requests fail explicitly.

The approved headless split retains the original ID on the left, uses the supplied new right ID once, selects the right segment, preserves duration/downstream positions and has an exact inverse. Existing one-clip trim/relink are restricted reversible snapshot transactions; they cannot introduce arbitrary multi-clip trim semantics. Timestamp-only no-ops do not manufacture history. Undo/redo restore graph and selection, not an old revision. A successfully committed edit after undo replaces the redo branch; a failed proposal does not.

The approved bounds are **100 retained history entries** and **8 MiB UTF-8 serialized state**. A proposal exceeding either fails before project/backup mutation, without eviction or silent pruning. `ResetHistory` is an explicit headless action retaining current graph/selection and increasing revision; it is not a new UI control. These are storage/behavior limits, not measured low-memory performance promises. Grant accounting and deletion visit current content, retained undo/redo snapshots and all three migration-copy versions. Relink therefore keeps old read access while undo can still reference it.

Only exactly one source and one clip may enter the existing editor/approximate preview/sample-copy path. Sequence drafts can be listed, persisted and recovered, but opening them reports the missing qualified editor/renderer; preflight, planning, approval construction and both exporter entry points reject them before destination access. No clip is silently selected or exported from a larger sequence. Export execution remains service-owned. New approvals bind content and project revision; embedded legacy approvals decode with revision zero and cannot bypass a newer revision. Already queued immutable job snapshots are never rewritten by undo/redo.

`AtomicFile.openRead` restores interrupted-write backups, including backup-only projects in listings. A process-wide metadata lock serializes wrapper instances so readers cannot discard an active replacement. Saves sync and verify committed bytes before acknowledgement. Valid trim input commits synchronously; invalid/failed/stale input remains visible with an inline error. Failed trim proposals retain their operation ID/action for retry. Bundle recreation preserves the input's expected revision as well as raw text, so restoring stale fields does not overwrite intervening accepted work. Back asks before discarding unaccepted text; unchanged millisecond fields preserve submillisecond precision.

The schema-4 atomic editor journal records open project, pending picker/relink context and separate COPY/RENDER approvals, with protected legacy journal copies. Command history remains in project schema 4, not this lifecycle journal. A separate schema-3 export journal stores typed immutable jobs, destination history, acquired permission bits and deterministic render-workspace ownership. Legacy COPY approvals and unknown/corrupt-file protections remain. Corrupt journals block ordinary changes until explicit recovery; cold unfinished jobs become INTERRUPTED, never resumed or completed by inference. Timeline/undo UI and proxies remain unimplemented.

## Export limits

The exporter retains accepted source codecs and copies compressed samples. The deliberately narrow fast path is progressive SDR Baseline H.264, constant frame rate up to 1080p/30 fps, with optional AAC-LC mono/stereo. Main/High profiles, B-frame/reordered timing, unsupported tracks/containers, VFR and HDR are rejected, not silently transcoded. Planning scans media before opening output and reports the preceding video IDR through the next IDR boundary at/after the requested end, or validated end of source. Bounds are end-exclusive and include complete GOPs, not arbitrary frame-accurate requested cuts. Video/audio use the same timestamp origin; audio is copied, never mixed. The compressed-content fingerprint detects a stale approved source, with copy-time checks before acknowledging completion.

Extractor flags are explicitly converted to codec keyframe flags; encrypted, partial-frame, and unknown sample flags fail with an explanation instead of being mistaken for codec configuration or end-of-stream flags. There are no encoder fallbacks, percentage guesses or silent quality changes. Synthetic outputs, including the recorded ten-minute 64x64 A/V reference, are evidence only for those fixtures, not broad media/device support.

The sample buffer is capped at 32 MiB; samples requiring more memory fail with an actionable error. Long videos are streamed sample by sample; the whole video is not decoded into RAM. These constraints do not establish device performance.

## Build and verification record

### Staged M3 renderer-prerequisite verification (2026-11-01)

The user selected staged M3 delivery, starting with the actual shared renderer failures rather than bypassing them or repeating N5 release work. This package retains Media3 1.11.1, Views, project schema 4/content schema 3, editor/job protections, source grants and foreground-service ownership.

`SequenceVideoGraph.kt` supplies the same one-pending-native-input video processor factory to preview and Transformer export. Actual boundary diagnostics isolated API-29 input overflow/flush blocking; a later full-suite picture duplication showed export needed the same admission guard, not just a decoder count. No pixel/PTS oracle was weakened. Preview diagnostics are quiet by default, with explicit opt-in INFO logging and a 48-entry/1,024-character failure-trace cap.

`SequenceAacCodec.kt` limits compatibility to the measured AAC-LC 48 kHz mono/stereo encoder subset (`OMX.google.aac.encoder` / `c2.android.aac.encoder`). Caller and native impulse/PTS/EOS ledgers establish 2,048-frame priming. Two bounded PCM blocks reframe all real input into native 1,024-frame units with source-frame-derived input time, preserving the real samples; encoded PTS are untouched. Final PCM completion adds at most 1,023 explicit encoder-only zeros, then exactly 2,048 measured drain zeros and native EOS. Unsupported codecs/configurations fail explicitly.

`SequenceAacPresentationClock.kt` bounds MP4 parsing and validates movie/track timescales, raw `mdhd`, presentation `tkhd`/`elst`, media-time edit and unit rate. Native duration determines the verified raw-versus-presentation domain; unknown relationships are rejected. The independent PCM oracle verifies priming consumption before applying the parsed presentation mapping, retains raw codec timestamps and avoids double trimming. This repairs API-29 raw-duration/raw-PTS interpretation and lost EOS tail without changing project microseconds or the 50 ms/end/first-tail checks.

Global unqualified-AAC guards/debug bypass were removed only after both APIs passed the unchanged qualified-subset tests. Normal internal editor approval and service execution now include AAC; unknown codecs still fail. A real stereo foreground export verifies COMPLETE only after backgrounding, exact 51-frame order, six channel/tone markers, original hashes, cleared workspace and released owned destination flags. No M3 tool UI is exposed.

| Final current-generation check | Result |
|---|---|
| `:app:testDebugUnitTest` | 77 passed |
| Debug APK assembly / `:app:lintDebug` | Passed, 0 errors / 60 warnings |
| Selected complete prerequisite/regression suite, API 36 | 123 passed; no failures/errors/skips |
| Same selected suite and APK pair, API 29 | 123 passed; no failures/errors/skips |
| Media contract | 51 actual frame identities/PTS, A/B/A seams, all four orientations, actual paused-preview images on both APIs; native mono/stereo/first-tail/drain/clock cases and normal foreground stereo export |

All commands used `--no-daemon --console=plain` and development mode, not alpha/release qualification. The class selection includes `SequenceAacClockTest`, `SequencePreviewClockTest`, `SequenceRenderCoreTest`, `SequenceRenderServiceTest`, `SequenceRenderContractTest`, `RenderJobLifecycleTest`, `ProjectRecoveryTest`, `MediaRecoveryTest`, `EditorRecoveryTest`, `ExportCoreTest`, `ExportJobsTest`, `ExportDestinationAccessTest`, `ExportServiceTest`, and `CortoBrandingTest`. No `notClass` AAC exclusion is used in the final selection.

Evidence root: `app/build/reports/m3-render-prerequisites/final/`, including actual application/test APKs, source inputs, per-API XML, unit/lint reports and per-test native/canonical clock logs. App SHA-256: `122083998C7D2D3B4ABC6B2D9E5A2CF4C7F8393F17D864C268422D882ED4D1C1`; test: `A851972532492BE6A0E309886E6711251057168B62118DEC57AF545FF8E6CBDF`. Rejected intermediate alignment, EOS/harness, native-clock and rare-picture runs remain separate, not relabelled as passing proof.

The earlier 77/111/110 M2 checkpoint below is historical. This short bounded profile does not establish full M2/M3, realtime preview, a ten-minute rendered A/V gate, physical codec/provider/thermal performance or release approval. Next is one approved M3 visual editing package, then manual titles/music and the complete-edit vertical slice. Signing, release and CI remain non-blocking for those internal stages.

### M2 renderer feasibility (2026-11-01; partial, not full qualification)

The following results belong to the earlier frozen checkpoint; the later staged-M3 prerequisite package above supersedes its current technical failures.

Approved dependencies are `media3-transformer:1.11.1` and `media3-effect:1.11.1`. `SequenceRenderPlan`, `RenderApprovalJson` and `SequenceRenderPlanner` freeze the complete graph/revision, native frame schedule, raw SHA-256 and format proofs. Off-grid bounds, unsupported SDR/AVC timing and heterogeneous audio are rejected without changing saved microseconds. The experimental profile is 1280x720/30 CFR, 8-bit SDR Baseline AVC Level 3.1 at a 4 Mbit/s target; its planned AAC-LC subset is 48 kHz/128 kbit/s mono/stereo, currently execution-gated as unqualified.

`RenderWorkspace` copies approved originals byte-exact into owned private inputs: 16 MiB/source, 32 MiB stage and 64 MiB aggregate including partials/bookkeeping, two sources/ten clips/ten-second source/output limits. Export/preview read only those verified local files. URI/document/canonical/inode checks cover every source before a fresh output is owned. Stage caps, stream/profile/PTS validation, destination sync and digest readback precede success; cleanup errors retain exact ownership.

`Media3SequenceComposition` derives video and, for qualification, audio streams from the same immutable clip graph; these are not a persisted layer model. AAC decoding starts at source zero and `SequenceAudioRangeProcessor` selects the approved end-exclusive PCM range, retaining decoder history. Whole-packet encoder padding beyond project end is not exported; MP4 EOS durations preserve the project clock. No timestamp is substituted to conceal a wrong video frame. Encoder rotation optimization is disabled so source orientation is applied once and output rotation remains zero. Decoder-to-Surface pending work is independently bounded to one frame; an encoder-only bound had not prevented duplicated pictures.

`Media3HeadlessSequencePreview` is a bounded **paused-seek surface capture**, not realtime playback or a scrub-performance claim. It verifies actual ImageReader RGBA pixels/native timestamps, not requested millisecond positions. API-29 frame-1 presentation remains unqualified; a floor/ceil-seek experiment also failed and was removed.

`JobApproval` keeps COPY and RENDER explicit. The service owns execution and immutable approvals; live and durable source/workspace pins survive terminal-but-live interruption until resource acknowledgement. `ProjectStore` scans job references without a callback into the job monitor, preserving lock order. Workspace cleanup failures block replacement jobs. Existing one-clip Views and sample-copy boundaries remain unchanged. No multi-clip UI, generalized effects/layers, fallback encoder, network/account/model, watermark or release action is introduced.

Normal `prepareRenderExport` and renderer execution **reject AAC** before destination access. An explicit debuggable qualification constructor alone can test the failing AAC path. Its 52,041 us result exceeds the unchanged 50 ms oracle; the measured residual is not evidence for hardcoding a universal extra decoder delay. Stereo and rendered long-A/V remain unverified.

| Exact final check | Result |
|---|---|
| `:app:testDebugUnitTest` | 77 passed, zero failures/errors/skips; IDE test discovery found no Gradle tests, so the existing runner was used |
| `:app:assembleDebug :app:lintDebug` | Passed; lint 0 errors / 60 warnings, including advisory KTX suggestions |
| Selected supported/gated M2 + existing regression suite, API 36 | 111 passed, zero failures/errors/skips: 34 M2 and 77 existing recovery/grant/one-clip/export/branding tests |
| Same selection, API 29 | 110 passed / 1 failed: actual paused preview never presented frame 1 at 33,333 us; export/orientation/service and protection checks passed |
| Separate explicit debug AAC qualification, API 36 | 1 failed at 52,041 us A/V displacement; stereo not reached; not included in the 111-test passing selection |
| Independent image oracle | Exactly 51 identified frames in 1.7 s, A/B/A order, non-IDR cuts, upright source 0/90/180/270; all 51 actual preview images/timestamps passed on API 36 |

All Gradle checks used `--no-daemon --console=plain`, development mode, not `-PcortoAlpha=true`. The Android class selection names `SequenceRenderCoreTest`, `SequenceRenderServiceTest`, `SequenceRenderContractTest`, `RenderJobLifecycleTest`, `ProjectRecoveryTest`, `MediaRecoveryTest`, `EditorRecoveryTest`, `ExportCoreTest`, `ExportJobsTest`, `ExportDestinationAccessTest`, `ExportServiceTest` and `CortoBrandingTest`; `notClass` explicitly excludes only the failing `monoAndStereoRetainAudioPulsesAndSourceChannelIdentity` qualification method. Its failure has a separate receipt.

Evidence: `app/build/reports/m2-render-feasibility/final/` retains both actual APKs, source hashes, units/lint, API XML and AAC/media ledgers. App/test SHA-256: `993A605B04B039AC4C4C1EF066378F4A3FD1430D9B08B01479FDE8B94E59DE8A` / `C38484E2597D0722FE47CF028745EBE8B361B526ED22B98942D17BA6A78E74F2`. Earlier failed/partial experiments are not combined as a passing generation. API 36 used host GLES3; API 29's initial host GLES2 failed EGL configuration, then a task-owned SwiftShader GLES3 helper enabled export checks but did not fix paused preview. No physical-device, realtime, full-profile/long-render or public-release qualification is claimed.

The next engineering package is the raw native AAC/PTS/priming ledger and API-29 preview fix. M1 signing/distribution/CI gates are non-blocking for it. Existing N5 evidence remains a separate frozen pre-Media3 snapshot; no repeated N5 host kill/ENOSPC/long run or candidate refresh was performed.

### N1 baseline

- Gradle Kotlin DSL project; minimum API 29, provisional compile/target API 36.
- The original M0 environment could not resolve AGP 9.0.1. That historical failure is superseded by the local M1/N1 verification below; dependency versions were not changed to work around it.
- Tested on Windows 11 with Eclipse Adoptium JDK 17.0.20.1+1, Gradle 9.8.1, AGP 9.0.1 (built-in Kotlin), SDK Platform 36, and Build Tools 36.0.0. Build Tools 36.0.0 was installed by AGP using an existing accepted SDK license and is now explicit in the build.
- Verified the committed wrapper JAR against Gradle's published SHA-256: `3b8a25775a69158b5ad2b1d17a80a88dc7b40a352a73eb27d06c612a7ce68e98`. Added the published distribution SHA-256 to wrapper properties: `dce76f55f8e251a3a1f130eb120f30b3d271de2b76c9b0729d316b5a1b6dc01f`. Sources: [wrapper checksum](https://services.gradle.org/distributions/gradle-9.8.1-wrapper.jar.sha256), [distribution checksum](https://services.gradle.org/distributions/gradle-9.8.1-bin.zip.sha256).
- Local verification on 2026-10-29: `gradlew.bat clean --no-daemon --console=plain`, followed by `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon --console=plain`. All 48 verification tasks executed after cleaning; build succeeded. Seven tests passed (two project-model, five sample-flag tests), with no failures or skipped tests. Removed the test option that silently returned default values for unimplemented Android APIs.
- Lint: zero errors, four existing warnings (backup extraction rules, missing application icon, and two localization/number-format findings). No baseline or suppression was introduced. Gradle also reports deprecations before Gradle 10, and the installed SDK tooling reports an XML-version warning. These remain visible; this does not establish M1 release readiness.
- Reports: `app/build/reports/tests/testDebugUnitTest/index.html`, `app/build/test-results/testDebugUnitTest/`, and `app/build/reports/lint-results-debug.html`. Debug artifact: `app/build/outputs/apk/debug/app-debug.apk`; local SHA-256 `bebbd8ab73072ead82c2cd2369fd71153e341c5b0cb6e3712897df08a4b239dc`. This checksum identifies this local debug build, not a reproducible release signature.
- Install/launch smoke test: Android emulator 37.2.12.0, AVD `TrainingPlus_API36`, Android API 36 Google APIs x86_64 image, read-only cold boot. `adb install -r` succeeded; explicit launch of `org.libreframe.app/.MainActivity` returned `Status: ok`. The activity remained resumed and its UI hierarchy contained LibreFrame, Create video project, and No saved projects yet. The temporary emulator was stopped afterward. This is only an install/project-list smoke test, not an editing/export test.
- Evidence applies to the working tree based on `48d953d7e450ddee0ac55468230acf90d42857fc` plus the N1 changes, not to that unmodified commit. The new `.github/workflows/android.yml` repeats verification from a clean GitHub checkout and uploads commit-linked logs/reports/APK/checksum even when verification fails. It has not yet run on GitHub; its first green run remains an N1 completion gate.
- No physical-device, codec, color, accessibility, RTL, interruption, thermal, import, trim, recovery, or export workflow qualification was run. No signed alpha or public release is claimed.

### N2 draft-protection verification (2026-10-29)

- Implementer: Copilot-assisted workspace changes; independent human review remains pending. CI work was left aside as requested.
- Same JDK/Gradle/AGP/SDK toolchain as N1. Added Activity KTX 1.10.1, Lifecycle ViewModel KTX 2.9.0, Coroutines Android 1.10.2, and test-only AndroidX Runner 1.6.2/Core 1.6.1/JUnit extension 1.2.1. See the [dependency inventory](privacy-and-licenses.md).
- Command: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. Final result: **BUILD SUCCESSFUL**, **10 unit tests**, **17 instrumented tests**, zero failed/skipped. Instrumented tests ran on the read-only API 36 AVD from the N1 record; the temporary emulator was stopped afterward.
- Unit tests cover model invariants, sample flags, integer input/overflow/ranges, and unchanged submillisecond boundaries. Android tests cover schema-1 migration/recovery copies, future/corrupt schemas, invalid UTF-8 and byte-exact originals, identity validation, atomic backup recovery, storage-write failure, session/picker round trips, interrupted-job recovery, terminal-state preservation, explicit journal reset, autosave-before-acknowledgement, invalid/failed-save field retention, and recreation.
- A real system export-document picker was opened, the underlying editor activity recreated while the picker was open, and the picker cancelled. The test verifies a different activity instance, cleared pending state, and an unchanged saved project. Recovery tests use metadata-only/missing-source fixtures; they are not evidence of media decode/export quality.
- The first picker test used `ActivityScenario.recreate()` while an external picker held the foreground, which waits for RESUMED and timed out. The final test requests recreation on the activity's main thread, returns from the picker, and asserts the replacement instance; all 17 tests then passed.
- Lint: **zero errors, 10 warnings** (six dependency update notices, two KTX suggestions, existing backup/icon warnings). No lint suppression or baseline added. SDK XML-version and Gradle deprecation notices remain. Reports are in `app/build/reports/`, including `androidTests/connected/debug/index.html`; machine-readable device results are in `app/build/outputs/androidTest-results/connected/debug/`.
- Current debug APK: `app/build/outputs/apk/debug/app-debug.apk`; SHA-256 `3d56e22ee278442303e44b710164b3d62f3f381f9d8450511b7d3a9b1eaf0040`. Evidence covers the current N1+N2 working tree, not an unmodified committed revision.
- **Still unqualified:** ten real forced-process-death cycles, true disk-full conditions, API 29, physical devices, background-service rules, relinking, cleanup refusal, and complete media/export workflows. An external force-stop script was blocked by the host's script execution policy and not run; new-owner/journal tests verify interrupted-state recovery, not an actual process-kill loop. M1/N5 release gates remain open.

### N3 media recovery implementation and verification (2026-10-29)

- Added `MediaAccess.kt` and `ProjectMedia.kt`. Import requires a durable content-URI read grant, provider metadata, and a readable video track with positive duration. Preview/export preflight checks persisted access plus saved URI/name/duration. Provider, permission, and metadata failures are explicit; the draft stays editable and export is disabled until a valid source is available.
- Media probing, import, relink confirmation, grant cleanup and deletion run on IO coroutines owned by the ViewModel, not on the activity's UI thread. A retained operation state prevents overlapping media actions and restores progress/results across recreation. Foreground-only export startup is synchronized with activity visibility, so an asynchronous preflight cannot start export after backgrounding.
- Relinking always requires confirmation, including the same URI after re-granting access. The dialog shows old/new URI, name, duration, available size, and exact old/proposed microsecond trims. Preserve the trim if it still fits; clamp only the end for a shorter source; reset to the full new range if the old start is at/beyond the new duration. Keep project ID, name and creation time. Recheck source metadata and project state at confirmation; stale reviews cannot overwrite newer edits.
- Identity means provider URI plus observed name/duration, with available byte size checked between relink review and commit. No full-source fingerprint is stored or promised: same-URI content changes with identical metadata are not detected automatically. Legacy millisecond-derived source duration may differ from extractor duration; require confirmation instead of silently adjusting those drafts.
- Editor journal schema 2 persists the pending replacement and reads schema-1 editor journals without modifying them on load. Project schema remains 2. A pending replacement can be reviewed/retried/cancelled after recreation or fresh owner recovery.
- Deletion is explicitly confirmed and removes only the selected project's private metadata and migration copies. It is rejected during export, a pending document picker, or unresolved replacement. Read-grant cleanup checks all readable projects and migration originals; unknown/corrupt files conservatively retain potentially shared access. Deletion failures and post-delete grant-cleanup failures are reported distinctly. Removing a project's migration copies also considers their old-source grants.
- Final command: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. **BUILD SUCCESSFUL: 14 unit tests and 34 API 36 instrumented tests passed; zero failed/skipped.** Lint: **zero errors / 17 warnings** (six dependency update notices, nine KTX suggestions, two existing manifest warnings); no suppression/baseline added. Toolchain and test AVD are unchanged from N2.
- New device tests exercise real OS persistable grants through a separate test-only read-only provider, synthetic MP4 metadata, revoked/same-URI re-grants, invalid/unavailable inputs, cancelled/stale relinks, shorter replacement, fresh-owner pending recovery, shared/corrupt/migration reference retention, failed deletion, and source SHA-256 preservation. UI tests verify missing-source editing/export gating, a confirmation dialog surviving two recreations without changing the saved source, explicit confirmation before replacement/deletion, and the real export-picker cancellation regression.
- Fixture provenance: original test code generates 64x64, 30 fps H.264 flat-color clips (60 and 15 frames), with no audio, downloaded footage or AI processing. Provider writes/deletes of original fixtures are rejected. Standalone provider/activity components use only Java/platform APIs because the test APK does not contain the target APK's Kotlin runtime; the first Kotlin fixture attempt was stopped after a provider class-loading crash. The final Java fixture run passes. Document-picker cancellation handles either a visible filename keyboard or the picker itself, without assuming one Back press is sufficient.
- `aapt2 dump permissions` and the merged production manifest show no Internet permission and no fixture components; the fixture activity/provider exist only in the test APK. No new runtime/test dependency was required by N3.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`; SHA-256 `9ca3edf254d56a9e3f56fd5978a331462776ffab63af5704b1e10052e4cc7ba8`. Results are in the same local unit/device/lint report locations as N2. Evidence applies to the N1-N3 working tree, not an unmodified committed revision.
- **Still open:** API 29/physical-device/provider corpus qualification, actual process-kill and true disk-full loops, independent review, N4 effective sample bounds/foreground-service jobs/verified partial-output cleanup, and N5 signed-alpha qualification. These tests are not export decoding, A/V sync or broad codec support evidence. CI was left aside.

### N4 implementation and local verification (2026-10-29)

- Implementation split: the media-export engineer owned planning/sample-copy safety and focused media tests; the primary integration engineer owned durable jobs, foreground-service/UI integration and service/recovery tests. Independent release review is still required.
- `ExportPlan`/`ExportPlanner` separate requested/effective bounds and encoded-content fingerprints. Planning rejects unsupported profiles/timing before touching output. Baseline-only is intentional: avoiding Main/High/B-frame/open-GOP cuts is preferable to silently producing undecodable tails. The approved project snapshot and fingerprint are rechecked when the service starts; source/destination aliases and nonempty output are rejected without deleting pre-existing media.
- `ExportJobStore` syncs/read-verifies atomic state using the existing helper. It persists job ID, immutable project/approval, destination, QUEUED/RUNNING/CANCELLING/COMPLETE/FAILED/CANCELLED/INTERRUPTED state and destination identities. Shared coordinator ownership rejects overlapping jobs across ViewModels and retains used document/canonical identities. Every retry requires a fresh document. A cold owner converts unfinished records to INTERRUPTED; opening another activity/ViewModel does not interrupt a live job. Corrupt/future journals require explicit recovery/reset with byte-exact copies.
- `ExportService` owns the worker and indeterminate foreground notification. It uses `mediaProcessing` on API 35+ and `dataSync` on API 29-34, with manifest permissions for both. Start is gated by a foreground user action; backgrounding no longer cancels approved work. Cancellation is available through the service notification action and app, with terminal status persisted after cleanup. Timeouts/service loss record interruption, not success; `START_NOT_STICKY` avoids automatically resuming partial output. Job-ID/start-ID checks prevent an old worker's service shutdown from dropping a new job.
- Notification permission on API 33+ is optional and requested through an explicit button. Denied permission does not prevent an Android foreground task; the app explains system-task-manager visibility and reopening for status/cancellation. The production manifest still has no Internet permission and no fixture components.
- The UI saves valid input, computes a plan off the UI thread, displays exact requested/effective microseconds and explicitly confirms before the destination picker. Approval/picker state survives recreation. Changed/invalid trim fields cannot bypass confirmation. The effective-range `VideoView` preview disables unrestricted seeking and stops at the range end; its label explicitly says Android playback is approximate, not frame-accurate output qualification.
- Cleanup acknowledges success only after deletion and an absence check. Permission revocation, provider IO errors, null/unverifiable metadata and explicit deletion refusal remain honest errors naming the exact partial URI. This may conservatively report unverifiable cleanup even when a provider actually deleted the file. Source, alias, pre-validation and read-only-destination failures never delete the original/pre-existing destination.
- Final command: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. **BUILD SUCCESSFUL: 20 unit tests and 62 API 36 instrumentation tests passed, zero failures/skips.** Lint: **zero errors / 20 warnings** (six dependency update notices, twelve KTX suggestions, existing backup/icon warnings), without suppression/baseline. SDK XML-version and Gradle-10 deprecation notices remain visible. Same JDK/Gradle/AGP/API 36 AVD as N2/N3.
- Media evidence: six pure boundary tests and eleven export-core device tests cover real Baseline full-GOP and validated-EOS output; independent platform extraction/decoding of generated video and AAC-LC mono/stereo; common timestamp origin; stale compressed content; source/file aliases; untouched pre-existing/read-only destinations; cancellation; and independently checked owned MediaStore-row deletion. Original synthetic media only; no downloaded footage or AI/model processing. Small clips do not establish ten-minute A/V sync or broad encoding-profile support.
- Job/service evidence: eleven atomic journal/coordinator tests cover every state, backup recovery, corruption/future schemas, invalid UTF-8 recovery, failed writes, fresh-owner interruption, overlap rejection and background/recreated-owner sharing. Four real-service tests cover foreground notification/service ownership, completion after backgrounding, cancellation via service action, checked SAF cleanup/refusal, unchanged source hash, inspected service output timing, and five consecutive fresh-destination exports.
- The test-only Java `ServiceExportProvider` supplies delayed empty output opens and explicit cleanup refusal. Its owner grants scoped write access plus test-output-prefix read access so deletion can be independently queried after per-document revocation. This is evidence for a verifiable provider, not a claim that every SAF provider permits post-delete inspection. An initial fixture-control call before grant was correctly denied; setup now acquires the OS grant first. The first combined run exposed picker-test synchronization: the test now waits for completed planning/new-window idle and recreates the current activity, rather than a destroyed instance. The final full run passes.
- UI regressions include pending approval/review across recreation, effective-range preview stop (within the recorded approximate playback tolerance), real picker cancellation across recreation, the explicit durable read/write destination-access gate, plus all N2/N3 storage/autosave/relink/delete tests.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`; SHA-256 `50fea4337a7fb28288846d4900ee16ad481c5c3d6f2e30d9bce43f65ca981c21`. Reports remain under `app/build/reports/tests/testDebugUnitTest/`, `app/build/reports/androidTests/connected/debug/` and `app/build/reports/lint-results-debug.html`. Evidence applies to the uncommitted N1-N4 working tree, not an unmodified committed revision. Temporary emulator stopped after validation.
- **Next: N5 qualification/alpha packaging.** Still open: API 29 and physical devices; full supported-media/provider corpus; ten-minute A/V offset measurement at start/middle/end; ten actual forced-process-kill recovery loops; real disk-full and long-running resource/thermal/service-timeout checks; independent review; signing, privacy/license/name/distribution clearance and signed alpha artifacts. CI remains deferred. M1 and `0.2.0` are not complete/released.

### Corto design implementation and verification (2026-10-29)

- Followed the supplied [asset-kit instructions](../assets/README.md) and [design plan](corto-design-plan.md), using Material 3 Views rather than migrating to Compose. Added the specified Material Components 1.12.0 and AndroidX splash-screen 1.0.1 dependencies. The visible name is Corto; `org.libreframe.app`, schemas, storage, URI grants and service actions remain unchanged.
- Imported all 61 supplied Android resource files. Hash comparison confirms only the theme XML was adapted with integration overrides; supplied font binaries, palette, typography, logos, mascot/icon geometry and other resources remain identical. Both packaged OFL files also match the supplied originals byte-for-byte.
- Applied semantic day/night colors, correct heading/body/control font roles, Material cards/buttons/dialogs and outlined trim fields while retaining existing field IDs and edit/recovery/export behavior. The root handles system bars, cutouts and IME insets. Day/night aliases select the light/reverse logotype and unbordered/sticker mascot. About Corto exposes complete offline font notices.
- Export uses the supplied monochrome notification symbol, coral tint and Corto title through the same notification factory tested by instrumentation. Real foreground-service behavior remains independently exercised by the existing service tests; notification drawer visibility is not assumed when permission is denied.
- Final command: `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. **Passed: 20 unit tests, 66 API 36 device tests (0 failures/errors/skips), debug assembly and lint (0 errors / 52 warnings).** Four new branding tests cover identity/icons/splash/notification, light/dark contrast and exact font roles, offline notices/recreation, and Material editor fields/autosave. The real output-picker cancellation test now waits for the actual external picker window and sends Back only while that window owns focus.
- Additionally ran all four branding tests through the Android instrumentation runner in dark mode with system font scale 2.0: **4 passed**. Manually inspected installed light/dark project screens and 200% dark-text scrolling: supplied logos/mascot choices, ink on coral, wrapped controls/text and system-bar spacing remain visible and usable. Restored night mode off and font scale 1.0 afterward. These checks are not a full accessibility, TalkBack, landscape or physical-device audit.
- Lint warnings: 29 unused supplied resources retained for the kit, 12 KTX suggestions, 8 dependency-update notices, 1 supplied splash-vector raster-size recommendation, 1 backup-rules notice and 1 SDK-level suggestion. No baseline/suppression was added; the warnings are not presented as a clean lint result.
- APK inspected for all seven bundled fonts and both OFL notices. The merged production manifest has no Internet permission or test fixture components. Debug APK SHA-256: `612807de778b0b683192dd406cd9188cc983de3f517b0027b4948e2d48de8b72`. Reports remain under the paths recorded for N4 above; evidence applies to the uncommitted working tree, not a published release.
- **B1-B4 delivered; N5 next.** No CI work, rendered-sticker/text/audio capability, package migration, signed alpha or trademark clearance is implied. All previously recorded broader qualification gates remain open.

### N5 local qualification and candidate packaging (2026-10-30)

- **Earlier baseline, before destination-grant hardening and expanded corpus:** 20 unit tests; 70 Android tests on each of API 29 and API 36 (0 failures/errors/skips); ten actual Android force-stop/cold-process recovery cycles per API. Full debug/release lint both report **0 errors / 52 warnings**. Ten-minute decoded references measured <= 42.729 ms A/V offset, and isolated 4 MiB real-ENOSPC checks passed on both APIs. The latest accepted revised results below supersede both API baselines. This baseline is not final proof of the grant fix. Exact fingerprints, APK hashes, gate limitations and commands are in [alpha qualification](alpha-qualification.md).
- API 29 exposed a real source-EOF preview issue: a completed player can report a stale position, leaving the position-only stop poll alive. Actual player completion now ends a source-tail preview, clears polling and announces a persistent accessible status. An EOF regression supplements the existing recreation/mid-boundary test; approximate playback is not presented as frame-accurate export evidence. Decoder errors also stop range polling and expose failure.
- Made test grants wait for the fixture activity's token-matched completion rather than a stale read-permission bit. Storage-failure tests now deny actual write access on both old/new `AtomicFile` implementations, preserving last-draft/no-service-start assertions; Android's selection of either supplied launcher icon is accepted.
- The dedicated test runner normally delegates to AndroidJUnitRunner. Its explicit qualification phases prepare an acknowledged edit and a real foreground-service job held by a test-owned provider. A JDK 17 host checks the live PID, force-stops the app, confirms termination and verifies a fresh process. Interrupted jobs retain exact destination/history, never become complete and do not auto-resume. Source hashes are unchanged; owned fixtures are cleaned and prior journals restored. Per-cycle logs and exact debug/test APK hashes are in `app/build/reports/qualification/api29/` and `api36/`. This does not claim coverage of every mid-write interruption or true disk exhaustion.
- Generated offline notices cover all 64 resolved runtime components, validate published/inherited POM licenses and preserve 18 archive notice/license entries, plus the supplied fonts. About Corto exposes the complete texts; both API suites verify the installed notice UI. Unknown/unresolved licenses fail rather than receiving a silent default.
- Opt-in `-PcortoAlpha=true` builds version `0.2.0-alpha01` / code 2; default development stays `0.1.0` / code 1. `:app:packageAlpha` bundles a release APK, checksum, source-file manifest, base commit/dirty flag, toolchain/API metadata, [release notes](alpha-release-notes.md), gate inventory and notices under `app/build/outputs/alpha/`. Candidate metadata explicitly says qualification is blocked. Exact artifact checksum is written beside its APK.
- Signing requires all four external environment variables and a keystore outside the repository; partial configuration and an in-repository path were tested and rejected. No key was generated, no credentials committed and no debug-key fallback added. Current candidate is **unsigned, not installable**. Debug-signing is only for the separate development/test APK; an external release certificate and update compatibility remain unverified.
- **N5 remains in progress:** full physical/media/provider qualification, whole-device/provider storage failures, peak memory/thermal metrics, approved signing/certificate/update checks, clean commit-linked release evidence and external distribution/legal/policy clearance remain open. Separate-context engineering review is complete, not independent external release approval. Hosted CI is still deferred. The deliverable is a local engineering package, not a signed alpha or public release; see [roadmap completion](roadmap-progress.md).

### N5 decoded reference and real ENOSPC hardening

- Real picker/recreation qualification also exposed concurrent `AtomicFile.openRead` deleting another wrapper instance's active `.new` file, preventing a cancellation from committing. App-private metadata reads/writes now share a process-wide lock. A multi-instance writer/reader stress regression checks complete records and the final acknowledged bytes; existing picker, denied-write and cold-process recovery checks retain their original assertions.
- Added a generated ten-minute, 64x64 H.264/AAC reference with visual/PCM markers at 2, 300 and 598 seconds. The independent decoder inspects actual image planes and PCM samples through EOS, asserts every marker within 50 ms, checks frame count/duration and original-source hashes, and emits machine-readable measurements with exact installed APK hashes.
- Added a JDK-only bounded-storage harness: an emulator-only 4 MiB tmpfs, app ownership/SELinux label, actual `ENOSPC`, byte-exact acknowledged drafts, rejected job submission/no service launch, failed export cleanup and successful saving after space reclamation. It checks filesystem identity/capacity before filling, refuses an existing mount directory, and requires cleanup/adb-root restoration. No shared or user disk is filled; this is not physical/global-userdata exhaustion.
- This found an API 29 muxer silently accepting failed writes and returning success with empty output. `TrimExporter` now releases/syncs and independently reads back the result before completion. It verifies codec configuration, dimensions/channels, orientation, all compressed bytes/counts and bounded timestamps/duration with a single bounded verification buffer. Verification failures use existing checked output cleanup and explicit errors.
- A controlled second-GOP/AAC regression covers a nonzero common origin. MP4 can place its first AAC packet at zero while preserving later shared timestamps; only that first packet gets a one-packet/50 ms cap. Other timestamps allow <= 1 ms container rounding. Duration checks distinguish video duration from the longest-track/movie duration. The ten-minute decoded A/V threshold remains unchanged at 50 ms.
- Commands, measured results, evidence paths and remaining limits are in [alpha qualification](alpha-qualification.md). After-decode PSS is not peak memory or physical/thermal performance. Broader media/provider/device qualification, signing and independent public-release clearance remain open.

### N5 destination-access ownership and offline corpus

- **Final revised qualification passed on both APIs.** The corpus uses a portable two-frame 25 fps / 80 ms fixture and a seventh platform-specific single-frame subcase (suite count stays 77). API 29's muxer generated its original one-frame fixture with zero-duration samples and no video `KEY_DURATION`; the passing subcase asserts the exact missing-duration error, unchanged source/drafts/output and a recorded rejection. It does not establish rejection of all valid external one-frame MP4s. API 36 exported all seven cases, including the original 40 ms frame. Production duration checks/container handling are unchanged; general API 29 single-frame support remains unqualified.
- Separate-context engineering review found retained destination grants could accumulate until Android prunes older source access. Schema-2 export jobs now record newly acquired permission bits before taking them, and keep ownership durable until checked release. Schema-1 records remain readable without guessing ownership.
- Worker cleanup releases grants only after output verification/descriptors/partial-file cleanup; no-worker start failures and cold-process recovery have corresponding release paths. Cleanup failure preserves ownership, exposes a logged/status error and blocks new starts until retry. Source/migration/pending-read requirements and pre-existing grants are preserved; completed output and destination history remain intact.
- Final revised qualification passed **77/77 tests per API**, zero failures/errors/skips, with `requireOffline=true`, plus targeted corpus 1/1 per API. Six positive-export cases decode 60 / 60 / 60 / 60 / 60 / 2 video frames (last duration 80 ms); the seventh exported one 40 ms frame on API 36 and records `rejected-missing-duration` on API 29. Both APIs used the same frozen application/test APKs and passed ten real force-stop/recovery cycles (`tenCycleGatePassed=true`), the ten-minute decoded reference (18,000 video frames / 28,125 AAC buffers; 42,728 / 42,729 / 42,728 microsecond offsets) and guarded 4 MiB real ENOSPC with volume removal/root-state restoration.
- Latest unit/lint results: **20 tests passed; debug/release lint each 0 errors / 53 warnings**. The additional unsuppressed `UseKtx` warning suggests `String.toUri` for an existing-style `Uri.parse` call. The fix also passed 31 targeted job/editor/grant tests. Historical 52-warning phase results above remain unchanged.
- Evidence paths under `app/build/reports/qualification/api29/` and `api36/` are `current-regressions/`, `av-sync.json`, `corpus.json`, `process-recovery/` and `storage-exhaustion/`. Final root XML/JSON shapes, statuses, A/V metrics, host flags and exact matching application/test APK provenance passed direct verification on both APIs; stale/missing API 29 root JSONs were repaired from the final persisted logs first. Fixture administration uses a test-only owner-process bridge; no production/main-manifest permission expansion masks grant release. Both helpers stopped cleanly, `adb devices` was empty, the dedicated API 29 AVD was deleted and the original API 35/36 AVDs were retained.
- The local engineering package passed `:app:packageAlpha` and verification of Corto `0.2.0-alpha01` / code 2 / minimum API 29 / target API 36 / no Internet permission. APK sidecar/properties checksums agree; all 125 source-manifest inputs, its metadata hash, three bundled documents and the dependency/two OFL notice entries match their source bytes. Expected `apksigner` exit 1 / `DOES NOT VERIFY` confirms the release APK is genuinely unsigned, not installable or publicly released. Exact hashes stay in generated sidecars, not this document; external signing/update, clean commit-linked evidence and public N5/M1 gates remain open.
- Added real-grant regressions and assertions across five actual foreground exports. The corpus additionally covers 1920x1080 landscape, 1080x1920 native portrait, 90/270-degree 720p AAC mono/stereo, 180-degree VGA, a two-frame 25 fps short clip and the platform-specific single-frame outcome. Explicit offline runs require airplane mode and no connected/default networks at case boundaries, with unchanged source/compressed-sample hashes and exported tracks decoded through EOS.
- The corpus uses original low-complexity synthetic documents and the production provider/store/export pipeline, not six complete on-screen preview/service workflows or a physical-camera/provider performance corpus. An initial API 36 run blocked by a System UI ANR was rejected; active-window failure diagnostics were added without weakening assertions or extending timeouts. Clean-boot UI health is checked before accepting a rerun.

### Sequence foundation verification (2026-10-30)

This is the authorized M2 **data-foundation subset**, not a timeline alpha or renewed N5 release qualification. Skills used: `corto-f01`, `corto-f64`, `corto-f65`, plus `corto-f70`/`corto-f74` for the one-clip export eligibility boundary. No rendering dependency was selected.

Checks on the final matching application/test APKs:

| Check | Actual result |
|---|---|
| `:app:testDebugUnitTest` | **27/27 passed**, zero failures/errors/skips; includes seven new sequence-model tests |
| `:app:assembleDebugAndroidTest`, debug compilation/packaging through connected tests | Passed |
| `:app:lintDebug` | **0 errors / 53 warnings**, no new warning count |
| Focused `:app:connectedDebugAndroidTest`, API 29 | **85/85 passed**, zero failures/errors/skips |
| Same focused selection and APKs, API 36 | **85/85 passed**, zero failures/errors/skips |
| Persisted evidence/APK/source checks and `git diff --check` | Passed; both API XML counts verified, APK hashes unchanged between runs, all 115 app-source input hashes matched |

The eight-class selection is `SequenceRecoveryTest` (12), `ProjectRecoveryTest` (14), `MediaRecoveryTest` (15), `EditorRecoveryTest` (11), `ExportCoreTest` (12), `ExportJobsTest` (11), `ExportDestinationAccessTest` (6) and `ExportServiceTest` (4). It covers exact v1/v2 migration/identity/timestamps, legacy empty display names, preserved originals/recovery copies, denied migration/save writes, conflicting recovery files, ten-clip round-trips, invalid/unknown graph data, backup/interrupted-write recovery, every-source/shared/uncertain grant accounting, unchanged media hashes, embedded old approvals, UI refusal of sequence tools, and existing one-clip trim/recreation/approximate-preview/decoded-export/service regressions. Sequence rejection asserts the specific missing-editor/renderer error and an untouched destination, not just any exception.

Final command selection (run with `ANDROID_SERIAL=emulator-5582` for the task-owned API 29 helper, then `emulator-5580` for the read-only API 36 helper):

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.SequenceRecoveryTest,org.libreframe.app.ProjectRecoveryTest,org.libreframe.app.MediaRecoveryTest,org.libreframe.app.EditorRecoveryTest,org.libreframe.app.ExportCoreTest,org.libreframe.app.ExportJobsTest,org.libreframe.app.ExportDestinationAccessTest,org.libreframe.app.ExportServiceTest' --no-daemon --console=plain
```

The API 36 final repeat used only `:app:connectedDebugAndroidTest` with the identical selector; all APK build tasks were up-to-date. API 29 fingerprint: `google/sdk_gphone_x86_64/generic_x86_64:10/QSR1.211112.011/13135432:userdebug/dev-keys`. API 36 fingerprint: `google/sdk_gphone64_x86_64/emu64xa:16/BE2A.250530.026.F3/13894323:userdebug/dev-keys`. Both helpers were stopped; only this task's newly created API 29 AVD was deleted. Existing AVDs and the earlier N5 archives were preserved.

Evidence: `app/build/reports/sequence-foundation/` contains final per-API JUnit XML/protobuf/exit codes, unit XML, debug lint XML, `results.json` with APK hashes/base commit and an explicit uncommitted-worktree label, and `source-inputs.json`. One intermediate logcat-copy attempt exceeded Windows path limits; final archives deliberately preserve XML/protobuf rather than claim complete logcat capture. VS Code's test tool did not discover Kotlin tests, so the existing Gradle runner was used. Existing SDK XML/deprecation warnings remain.

**Boundary at this earlier checkpoint:** no unresolved M1 code issue blocked the storage-only package, but broader physical/provider/global-storage/performance qualification, signing/certificate/update checks, clean commit-linked release evidence and external clearance remained open. The old N5 full-suite, ten-kill-cycle, long-A/V, ENOSPC, strict-offline and candidate results belong only to their archived pre-schema-3 APKs. The subsequent command subset below supersedes this checkpoint's next-work recommendation, not its frozen APK evidence.

### Command transaction verification (2026-10-30)

Delivered by two parallel implementation agents plus parent-owned application integration/QA. The command agent invoked F01/F03; the persistence agent invoked F64/F65/F01; parent integration additionally used F70. The user approved split identity/selection, single-record atomicity, monotonic revisions, explicit 100-entry/8 MiB admission bounds/reset, and reversible replacement of unchecked legacy mutation behavior.

| Final check | Actual result |
|---|---|
| `:app:testDebugUnitTest` after reducer/codec optimization | **64/64 passed**, zero failures/errors/skips; 37 new command tests plus the previous 27 |
| Debug application/test compilation and packaging | Passed, including `:app:assembleDebugAndroidTest` and final connected-test builds |
| `:app:lintDebug` | **0 errors / 53 warnings** |
| Focused command/storage/editor/grant/export suite, API 36 | **100/100 passed**, zero failures/errors/skips |
| Identical selection and matching APKs, API 29 | **100/100 passed**, zero failures/errors/skips |
| Persisted XML/protobuf, APK/source hashes and `git diff --check` | Passed; both APIs used unchanged application/test APK hashes; all **120 app-source input hashes** matched |

The final selection adds `CommandRecoveryTest` (10) and `CommandIntegrationTest` (5) to the previous eight-class 85-test selection. It verifies 100 accepted splits followed by 100 undo and 100 redo operations with exact reopen/restoration, race rejection between store instances, typed retry reconciliation, failed execute/undo/redo/reset atomicity, v1/v2/v3 original/migration preservation, unknown/incoherent state rejection, the exact 100-entry cap and exact 8 MiB UTF-8/first-byte-over boundary. Integration checks include real relink/undo/redo grants and unchanged source hashes, stale relink review, approval ABA rejection before destination access, failed-trim retry without duplicate history, and stale raw-input revision retention across activity recreation.

Existing one-clip trim/reopen, real grants, approximate bounded preview, picker cancellation, independently decoded sample-copy exports, foreground-service completion/backgrounding/cancellation/cleanup refusal and successive jobs also passed in the final selection. The tested split is **headless**, not a frame-accurate multi-clip export.

Commands used:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --console=plain
.\gradlew.bat :app:testDebugUnitTest --no-daemon --console=plain
```

Final API 36 used `ANDROID_SERIAL=emulator-5580` with `:app:lintDebug :app:connectedDebugAndroidTest`; API 29 used `ANDROID_SERIAL=emulator-5582` with `:app:connectedDebugAndroidTest`. Both passed this exact selector:

```powershell
'-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.CommandRecoveryTest,org.libreframe.app.CommandIntegrationTest,org.libreframe.app.SequenceRecoveryTest,org.libreframe.app.ProjectRecoveryTest,org.libreframe.app.MediaRecoveryTest,org.libreframe.app.EditorRecoveryTest,org.libreframe.app.ExportCoreTest,org.libreframe.app.ExportJobsTest,org.libreframe.app.ExportDestinationAccessTest,org.libreframe.app.ExportServiceTest'
```

All commands used `--no-daemon --console=plain`. Fingerprints remain the API-29/API-36 Google emulator builds recorded in the earlier checkpoint. Evidence is separate under `app/build/reports/command-transactions/`: final `api29/`, `api36/`, unit/lint XML, `results.json` with APK hashes/base commit and an explicit uncommitted-worktree label, and `source-inputs.json`. The old N5 and schema-3 archives were preserved.

The rejected initial API-36 run is retained in `api36-initial/` (**100 tests, seven failures**, not passing evidence). Three editor fixtures had injected new content/revision then restored old input; they now explicitly reopen fresh fixture content before intentional recreation checks. Four service setups had attempted unchecked post-import overwrite; they now commit a reviewed trim and approve its revision. No stale-input check, assertion or timeout was weakened.

The initial stress run also exposed redundant historical graph construction and JSON round-trips. These were removed while retaining all assertions and exact byte verification. The final 100-split/undo/redo/reopen case took **161.748 s on API 36** and **110.765 s on API 29**. Those are synthetic correctness-stress durations, not interactive latency, peak-memory, thermal or physical-device qualification. No low-memory responsiveness claim follows from the storage cap.

**Remaining boundary:** no timeline/undo UI, generalized multi-clip trim/ripple/gap policy, renderer dependency or multi-clip preview/export is enabled. Reset remains a headless API, and new history-limit failures remain explicit unaccepted edits. Full current-APK N5 qualification, physical/provider/global-storage/performance tests, ten kill cycles, long-A/V/offline/ENOSPC reruns, signing/certificate/update checks and external release clearance are not passed by this package. Next recommended package: a bounded shared preview/export renderer feasibility and compatibility spike with a reviewed dependency/license decision and independently decoded fixtures before exposing multi-clip tools.

### Current N5 schema-4 alpha requalification (2026-10-30)

The default next-phase prompt was executed as an engineering team, not as M2
feature expansion. The coordinator used F64/F68/F70/F74 for full media/UI
qualification; a recovery engineer used the matching skills for real process
death/storage checks; a separate release engineer owned unsigned provenance.
No application/test/harness source change was needed.

The generation is **`n5-schema4-alpha01-20261030`, `0.2.0-alpha01` / code 2**.
It uses application/test SHA-256 prefixes `9599E1122D62` / `E6D187E9B53D`,
not the development APK pair from the command checkpoint. All builds and host
helpers used `-PcortoAlpha=true`. Full hashes, retained APKs and **131 frozen
application/build/harness/license inputs** live under
`app/build/reports/n5-schema4-alpha01/`; checks before/after each host gate
confirmed that pair and every frozen input unchanged.

| Executed gate | Actual current-generation result |
|---|---|
| Unit tests; debug/application/test/release assembly | **64/64**, zero failures/errors/skips; all builds passed |
| Debug and release lint | Each **0 errors / 53 warnings** |
| Full strict-offline device suites | **106/106 per API 29/36**, zero failures/errors/skips; no instrumentation class filter |
| Additional verified dark mode / 200% text | **4/4 per API**, with actual night/font state captured |
| Supported-media corpus | Seven exports on API 36; six exports plus exact single-frame fixture missing-duration rejection on API 29; unchanged sources and strict-offline checks passed |
| Ten-minute decoded reference | Each API: **18,000 video frames, 28,125 AAC buffers**; offsets **42,728 / 42,729 / 42,728 us**, maximum **42.729 ms** |
| Real force-stop recovery | **10/10 cycles per API**, twenty kills total; exact acknowledged drafts/source and interrupted jobs retained |
| Guarded ENOSPC | Actual **4,194,304-byte** volume exhaustion per API, zero available blocks; drafts/source preserved, service start rejected, partial output removed, saving recovered |
| Host cleanup | Both APIs record `volumeRemoved=true`, `adbRootStateRestored=true`; no owned mount/directory/recovery sidecars; scratch removed |

Build command:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:lintDebug :app:lintRelease -PcortoAlpha=true --no-daemon --console=plain
```

Full suites used `ANDROID_SERIAL=emulator-5580` / `emulator-5582` and:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest -PcortoAlpha=true '-Pandroid.testInstrumentationRunnerArguments.requireOffline=true' --no-daemon --console=plain
```

The additional branding selection was `org.libreframe.app.CortoBrandingTest`.
The recovery engineer ran the existing `TestProcessRecovery.java <serial> 10`
and `TestStorageExhaustion.java <serial>` helpers under JDK 17 with an owned
repository scratch directory, one gate at a time. Signing environment variables
were absent in build processes; no release signing was attempted.

Evidence includes full-suite XML/protobuf/exit codes, per-API decoded/corpus JSON
and raw qualification log, dark-mode settings/results, unit/both lint XML,
`host-summary.json`, and each host gate's properties, before/after hash receipts,
`freeze.json` and input manifest. Actual debug/test APKs are retained in `apks/`.
Previous flat host reports and all older N5/sequence/command evidence remain
separate historical archives. Candidate packaging and its release hash/source/
document/notice verification are distinct from the installed debug APK pair.

An initial API-36 helper's System UI ANR was rejected before tests; new clean
task-owned read-only API-29/API-36 profiles were used. API 29's locked night
setting initially did not activate; that first four-test run is not dark-mode
proof. The verified repeat ran after checking true night/200% state with normal
adb UID. Temporary root used only to set the owned helper's locked mode was
restored before tests. Both helpers were restored, stopped and their task-owned
profiles deleted; original AVDs remained intact.

The 64x64 long reference, short synthetic corpus and emulator UI checks are
correctness evidence, not peak memory, thermal, physical-provider or sustained
full-resolution performance. **Public N5/M1 remains open** for physical
reference workflows/provider quotas/performance, release signing/certificate/
update proof, a clean authorized commit and external distribution clearance.
CI remains deferred. No renderer, timeline UI or new feature was added.

## Reference-device plan

The validation plan names these actual device families; each must be acquired, checked for its exact model/OS/RAM/codec capabilities, and tested before any support claim:

| Purpose | Proposed device | Status |
|---|---|---|
| API-29-era low-memory baseline | Samsung Galaxy A01, 2 GB variant | Proposed only; exact variant and API-29 test image/device availability unverified |
| Approximately 8 GB midrange | Google Pixel 7a | Proposed only; physical device and sustained-preview results unavailable |
| High-end 4K/60/HDR path | Google Pixel 8 Pro | Proposed only; codec/profile support and output path not verified |

This list is a test plan, not evidence that these devices meet any acceptance target. Record exact device model, Android build/API, region, account context (none for local workflows), inspection date, source, temperature/thermal state, preview resolution, frame drops, and test media in any future benchmark.

## Milestones

M0 is incomplete: only import, metadata persistence/reopen, trim-range editing, preview, and best-effort sample-copy export exist. The text-overlay and audio-mix steps of the requested M0 vertical slice are not implemented.

The [release roadmap](release-roadmap.md) defines M1–M5 deliverables and release gates. M1 prioritizes build verification, recoverable drafts, media access, and reliable single-clip export for a proposed `0.2.0` alpha. M2 introduces the timeline and shared render graph; M3 completes the manual text/audio vertical slice; M4 adds layers and manual subtitles; M5 qualifies a public-beta candidate. This ordering supersedes expanding the M0 slice immediately. Every phase excludes AI features and requires separate implementation and verification against the feature matrix; do not infer completion from this scaffold or plan.
