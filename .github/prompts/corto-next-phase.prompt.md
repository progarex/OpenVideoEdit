---
description: "Work toward completing Corto M3 in dependency-ready packages with an engineering team and project skills; signing, release and CI do not block development."
agent: "agent"
argument-hint: "Next reviewed selected-segment speed slice, then local graphics/layers; N5/signing/release/CI remain separate"
---

# Corto: deliver the next bounded package toward M3

Follow the [workspace engineering workflow](../copilot-instructions.md).
Plan as a small team of engineers, explicitly load the relevant Corto skills,
and deliver working verification or approved implementation, not another generic plan.

## 1. Establish current truth

Read:
- [Feature-plan guide](../../docs/feature-plans/README.md) and [design contract](../../docs/feature-plans/design-review.md).
- [Progress](../../docs/roadmap-progress.md), [architecture and evidence](../../docs/architecture.md), [qualification](../../docs/alpha-qualification.md), [roadmap](../../docs/release-roadmap.md) and [feature matrix](../../docs/feature-matrix.md).
- The relevant sections of [F01-F38](../../docs/feature-plans/f01-f38-editing.md) and [F39-F75](../../docs/feature-plans/f39-f75-platform.md).

Inspect Git status, current code, toolchain, available devices and actual evidence.
Preserve all existing uncommitted work. Skill baseline counts may be stale.

The prompt was authored after the schema-4 command checkpoint (64 unit tests and
100 focused device tests per API). A later coherent alpha generation under
`app/build/reports/n5-schema4-alpha01/` records 64 unit tests, the full 106 device
tests per API, actual ten-cycle recovery, long-A/V, strict-offline corpus and
guarded ENOSPC. Verify its hashes and final package proof against current source;
do not repeat completed gates or transfer any pass to newly changed artifacts.
Physical and external N5 release gates remain distinct from that local package.

The later M2 checkpoint under `app/build/reports/m2-render-feasibility/final/`
records 77 units, selected API-36 111/111 and API-29 110/111, plus a separate
AAC qualification failure at 52,041 us against the unchanged 50,000 us gate.
At that historical checkpoint, normal AAC rendering was gated and API-29 paused preview missed required frame 1.
Verify current source/evidence before treating those failures as still open.
These are technical prerequisites, not signing/release/CI gates or permission
to replace the chosen engine by assumption.

The later `app/build/reports/m3-render-prerequisites/final/` package supersedes
those failures with shared native-input video admission, measured AAC framing/
EOS drainage and canonical presentation-clock validation. Its 77 units and
123 selected tests per API use their own matching APK/source generation.
When those current inputs still match, do not redo the repaired prerequisites:
select the next M3 package in section 4C. Do not infer full M3 or long-render/
physical qualification from this bounded package.

Later visual/compact-control, static-title and source/music packages are already
implemented. The source/music evidence under `app/build/reports/m3-music/final/`
records 152 units and separately retained 190-case per-API runs/corrected
supplements; do not relabel those original runs clean. That package's record/content/
editor/render-approval schemas are 7/6/5/4. The profile limits each **whole source**
and project to ten seconds; music is one AAC-LC 48-kHz mono/stereo M4A track.

The subsequent `app/build/reports/m3-offline-flow/final/` package proves the
missing actual-control import/edit/picture/color/title/music/save/reopen/offline
foreground-service export workflow, independently checking every accepted node.
Its same final APK pair passes 1/1 on each API29/36 without application changes.
When its source/application hashes still match, do not repeat this vertical
slice or rebuild completed M3 tools: select one resource-envelope package in
section 4D. Physical/long-source/resource-envelope and release gates are not
silently closed by the short workflow.

The subsequent `app/build/reports/m3-resource-envelope/final/` checkpoint now
records resource admission/ownership/release hardening, host158/158 and debug
lint0 errors/88 warnings. API29's final14/14 is clean; API36's same14 distinct
cases are covered by separately retained focused runs, including the final
corrected maximum case1/1. Ten clips, two full ten-second stereo sources and
music have independent300-frame/480000-stereo-frame output, byte-cap rejection
and actual PCM/ENCODE cancellation evidence. Do not repeat that measured
fixture merely because physical/release gates remain open.

Remaining section4D work is narrower: forced uncertain native/descriptor
release or engine-shutdown failure, cancellation during partial OUTPUT_COPY,
and bounded output/workspace exhaustion/refusal paths have not all been
qualified. Choose one coherent failure-path subset, not all of them at once.
The current profile/caps stay unchanged; no automatic M4 or wider-source scope
is approved by this checkpoint.

The user reprioritized editing on 2026-11-03: selected-segment navigation and
duration-preserving Split first, followed by segment speed and local graphic
overlays as separate reviewed packages. Inspect `app/build/reports/selected-segments/`
and current progress before claiming Split verified or rebuilding its foundation.
The verified bounded selected-segment package introduces record8/content6 and editor journal6;
durable navigation must not add history, move its cursor or prune redo.
Pending raw Split text and operation/right-clip IDs must survive failed saves
and cold recovery. Its first-interior-split native preview defect is repaired
by shared source-contiguous video normalization, without changing saved clips
or timing. Current evidence under `app/build/reports/selected-segments/final/`
records host178/178, native78/78 on both API29/36 with one primary pair, exact
51-frame paused/export identity/PTS, actual UI-to-service M3 output and one
real cold recovery cycle per API. Eight actual visual configurations per API
use an unchanged application/test-only corrected capture supplement; failed
generations are retained. The final lint is0 errors/88 warnings. Verify hashes
before reusing evidence; do not rebuild selection/Split or rerun unrelated N5.

Prefer the user-prioritized queue over automatically
returning to resource fault injection. Load `corto-f09` for selected-segment
speed, or `corto-f27`/`corto-f02` for a separately approved local graphic/layer
slice, together with required storage/render skills. Freeze speed ratios,
source/project-clock mapping, duration/downstream timing, overlay anchoring and
audio pitch policy before implementing retiming; never assume ripple semantics.
Freeze graphic formats, provenance, image decoding limits, layer ownership and
z-order before adding an overlay node. Do not combine speed, stickers and
general multitrack layers in one package or expose placeholders. One existing
project-clock title is not per-segment text anchoring or a general layer graph.

Create a gate table distinguishing:
1. Current-APK engineering checks that can be completed locally.
2. Physical-device/provider/performance qualification.
3. Signing, clean release provenance and external approvals.
4. Dependency-ready work toward M3, including necessary renderer repairs,
   that can proceed without claiming an M1 release.

Mark each gate passed with exact evidence, failed, unverified, blocked on owner
input, or explicitly deferred. Do not mark an unrun check failed or repeat
completed work. N5 does not require implementing the M2 renderer.

## 2. Choose exactly one package

**Default: the next dependency-ready package toward completing M3.**
The user approved staged M3 delivery, starting with the remaining M2 technical
repairs. Select exactly one bounded package per execution; do not interpret
"finish M3" as permission to expose an incomplete interpretation or implement
every feature in one unchecked batch.
Signing, release/distribution approval and CI are non-blocking for internal
development. Keep those owner gates explicit without treating them as permission
to sign/publish or as a reason to stop engineering progress.
If current source/artifact hashes still match an already verified local N5
package, do not rerun it merely because physical/signing/approval gates remain
open. Record the outstanding owner inputs and advance to the next internal
package whose technical prerequisites are satisfied. If AAC or API-29 actual
preview remains unqualified on concrete current evidence, select the bounded
prerequisite repair in section 4B. Otherwise finish any concrete selected-segment
acceptance blocker, then follow the explicitly reprioritized editing queue
above. Sections 4C/4D remain available for unfinished scheduled work, not
permission to override that queue or widen the current profile.

Choose N5 engineering requalification in section 4A only when requested or when
a concrete changed-source/failed-check issue requires it for the chosen package.
Do not automatically repeat unrelated full qualification after every internal edit.
Never attempt both packages in one run, and do not bypass unresolved technical,
data-safety or architecture/dependency decisions.

## 3. Plan and execute as a team

Use the smallest useful team, with at least two genuinely independent substantial
workstreams when parallel work is available. Combine roles rather than launching
one agent for every feature ID. The coordinator owns integration and final evidence.
Implementation engineers need tools capable of explicitly invoking skills;
read-only exploration that cannot invoke them must not be reported as having done so.

Each engineer must explicitly invoke their own matching skills:
- Recovery/release QA: `corto-f64`, `corto-f70`, `corto-f74`; add `corto-f68` for provider/grant checks.
- Media/output QA: `corto-f70`, `corto-f74`; add `corto-f71` for SDR/color compatibility.
- M2 composition: `corto-f01`, `corto-f70`, `corto-f74`, `corto-f71`.
- Bounded preview/resource work: `corto-f69`; do not imply that caches or proxies exist.
- Storage/reference integration: `corto-f64`, `corto-f65`; add `corto-f68` only when URI behavior changes.
- Add `corto-f03` only if a necessary approved interaction/selection change enters scope.
- M3 geometry/canvas: `corto-f04`; add `corto-f05` for ratios/solid backgrounds.
- M3 basic color: `corto-f19`, with `corto-f71` for working-space/output policy.
- M3 manual titles: `corto-f25`, with `corto-f64` for IME/save recovery.
- M3 source/music mix or native AAC clock repair: `corto-f35`, `corto-f70`, `corto-f74`.
- Exact paused preview repair: `corto-f03`, `corto-f69`, `corto-f70`, `corto-f74`.

Before parallel edits, freeze shared interfaces, acceptance criteria, exclusive
file ownership and handoff order. Parallelize only independent work. Do not run
competing builds/device suites against the same reports or mutate shared devices.

## 4A. When required: close local N5 engineering gaps

Freeze one current application/test APK pair and record its source identity and
hashes. Use the existing runners and qualification tools documented in the
qualification guide; do not rebuild different code between gates and combine results.

Important generation trap: the earlier 64/100/100 checkpoint used development
`0.1.0` / code 1 APKs. The existing process-recovery and storage-exhaustion host
harnesses build/install with `-PcortoAlpha=true` (`0.2.0-alpha01` / code 2).
Choose one explicit alpha generation from the start so the existing harnesses,
full suites and candidate refresh can share verified hashes. Never attach alpha
harness results to the old development APK pair.

The bounded deliverable is a coherent current-APK engineering evidence pack:
- Run the complete discovered device regression suite, not just the previous
  focused 100-test selector, plus relevant unit/build/lint checks. At the audited
  snapshot this is 106 device tests: the focused selector omitted four
  `CortoBrandingTest` cases, `LongAvSyncTest` and `SupportedMediaQualificationTest`.
  Re-discover the count if the source changes; do not exclude cases to preserve a total.
- Capture both debug and release build/lint evidence for the selected generation.
  Report actual counts; do not reuse historical release lint as a current pass.
- Requalify the documented process-death, decoded long-A/V, supported-media/offline
  and isolated-storage checks on API 29/36 where the authorized local environment permits.
- Preserve ten real recovery cycles per API when claiming that gate. A smoke cycle
  is not a replacement.
- Independently decode required outputs; verify effective bounds, duration,
  timestamp alignment, every required A/V marker and unchanged source hashes.
- Keep the documented <=50 ms long-reference A/V gate. Do not turn its small
  synthetic fixture into a physical/full-resolution performance claim.
- Keep the precise API-29 single-frame fixture outcome and unsupported-input
  rejection policy; do not invent duration fallbacks to manufacture a pass.
- Run storage exhaustion only through the guarded test-owned bounded filesystem
  on an authorized disposable emulator. Never fill shared disks or arbitrary userdata.
- Fix actual, tightly coupled failures and rerun affected checks. Do not weaken
  assertions, extend timeouts to hide defects, or count obsolete-fixture rejection
  as proof that a write-failure path ran.
- Generate an unsigned candidate/evidence package only when the current local gates
  required for it pass. Label it accurately; never call an unsigned APK installable.

Retain frozen historical reports separately. Reconcile mixed-age lint and source
manifests instead of copying old totals. Record unavailable checks as unverified.
The historical unsigned candidate is not the current source snapshot: the audit
found 19 of its 125 listed inputs changed and nine current app-source files absent.
Regenerate current candidate/source/document metadata, preserving the old package.

Stop after this engineering package. If physical qualification, an approved
signing key, certificate/update checks, a clean commit, or external clearance
remains missing, list the exact owner input required. Do not claim N5 complete.
Do not generate credentials, commit, release-sign or publish without explicit authorization.
Hosted CI remains deferred unless the user changes that decision.

## 4B. Outstanding renderer prerequisites for M3

The existing sequence and headless split/undo/redo foundations are already present.
The internal Media3 1.11.1 Transformer/Effect adapter is already approved and
implemented. Do not rebuild these foundations or repeat dependency selection.
Use the current 720p30 SDR profile, immutable approvals, service ownership and
bounded private snapshots while repairing only actual outstanding failures.

For AAC, collect an executable native encode/decode impulse ledger covering
input samples, encoded PTS, declared delay, decoded PCM, framing and EOS padding.
Do not hardcode extra compensation solely to make 52.041 ms fall below 50 ms.
Qualify mono and stereo independently, exact decoded end coverage and all A/V
markers before removing normal-execution gates.

For API-29 preview, inspect actual VideoGraph output, ImageReader pixels/native
timestamps and seek generations. Verify all 51 required A/B/A frames on APIs
29/36, not requested seek positions. Keep the session/resource bounds; do not
hide missing frames by extending timeouts or substituting a prerendered export.
The owned API-29 helper needed GLES3; its initial host-GPU GLES2 EGL failure
must not be mistaken for a source/codec pass or universal device support.

Use the feasibility acceptance below for regression coverage. Only if a new
engine/profile is genuinely needed should the dependency review be reopened.

Before introducing a dependency:
- Compare the existing platform option with maintained candidate engines against
  API 29/36, timing, preview/export parity, licenses, codecs, resources and failure behavior.
- Do not assume Media3 is installed, selected, licensed for every obligation or qualified.
- Freeze the proposed engine, profile/canvas/orientation, audio policy, exact-frame
  sampling rules and resource bounds. Ask for approval for a genuinely unresolved
  architecture/dependency choice before implementation.
- Keep the legacy copy-plan and single-clip guards intact. Introduce a versioned
  COPY/RENDER approval/plan boundary; GOP-expanded single-source bounds are not a
  rendered-sequence contract.

After approval, implement a minimal shared immutable sequence-to-render mapping
and executable fixture harness. Keep export service ownership and immutable
revision-bound approvals; reject unsupported graphs/profiles before output.

Acceptance:
- Use original, rights-cleared distinguishable clips with non-keyframe trims,
  nonzero source offsets and at least three reviewed cuts in a known order.
- Independently decode output and compare frame order, cut positions, duration
  and common A/V timing with a deterministic oracle, within one output frame for cuts.
- Cover no-audio and approved AAC mono/stereo cases, source orientation and SDR metadata;
  reject HDR/ambiguous/unsupported color explicitly rather than silently converting.
- Show that preview and export consume the same mapping. Approximate VideoView
  playback alone does not prove presented-frame parity.
- Include an analytic non-IDR A/B/A fixture with source ranges
  `[100000,700000)`, `[200000,900000)`, `[1100000,1500000)` microseconds.
  At approved 30/1 CFR, expect 18/21/12 frames, 51 total, seams at 0.6/1.3 seconds
  and duration 1.7 seconds. Confirm source frame timestamps/keyframe placement
  before using those expectations; identify decoded frames rather than checking duration alone.
- Exercise cancellation, fresh destinations, checked owned-output cleanup, stale
  approvals, source loss and service/recovery integration relevant to the spike.
- Protect destination aliases and active-job source grants for every sequence
  source, not only the first clip. Freeze how missing audio, channel layouts,
  encoder delay/padding and off-grid seams map to the common project clock.
- Preserve original hashes and the existing narrow one-clip sample-copy path.
- Record measured resource behavior; do not invent reference-device budgets or
  claim the full M2 ten-clip/long-A/V/physical exit gate from short feasibility fixtures.

No compressed-sample concatenation substitute, timeline/multi-clip UI, generalized
trim/ripple/gap semantics, effects, layers, templates or cloud systems.
If an approval or executable capability is unavailable, state the precise blocker
and deliver only completed decision/verification work, not a success-shaped fallback.

## 4C. Scheduled M3 work, after its technical prerequisites

Select one coherent package from the approved everyday-editing subset:
- Manual crop/right-angle rotation/mirror/position/scale/fit/fill; common
  canvas ratios and solid backgrounds where explicitly included.
- Deterministic exposure/contrast/saturation with neutral/reset/compare;
  agree working space, parameter bounds and patch tolerance before editing.
- User-authored timed static titles, basic styling/alignment, Unicode/RTL
  and explicit system-font fallback. No font downloads or animation packs.
- Source mute/gain plus one authorized local music track with placement,
  trim, gain, fades and clipping diagnostics. No ducking, normalization,
  synthesis, separation or bundled music catalogue.

Freeze minimum typed graph changes, protected migrations, exact undo/redo
and preview/export contracts. Ask only for unresolved geometry/font/audio
policies that materially affect the chosen package. Do not prebuild M4 layers,
transitions/subtitles or unscheduled effects/asset systems.

A package must persist accepted edits before acknowledgement, retain failed
numeric/IME input and missing source nodes, preserve original bytes/grants and
reject stale approvals. Expose Views controls only after complete-edit rendering
works; no preview-only effect or silently ignored title/music node.

Verify the exact feature: one-pixel geometry/glyph bounds on declared profiles,
neutral/color patch tolerances, measured gain/fades/impulse timing as applicable,
save/reopen and exact atomic undo/redo, source hashes and failure cleanup.
Complete M3's final vertical slice only after all scheduled packages exist:
import/edit/crop/adjust/title/music/save/reopen/offline preview/export with every
accepted node visible/audible in independently decoded output. Record physical,
performance and release gates separately; do not mark M3 complete from a model,
compile, single no-audio render or short fixture alone.

## 4D. Next internal package after the bounded M3 vertical slice

Select one measured resource-envelope hardening package at the **existing**
approved limits. Do not silently expand whole-source duration, codecs, sample
rates, canvas/FPS profiles or track counts, or treat short-fixture passes as
maximum-envelope qualification.

When the resource checkpoint above still matches current inputs, the default
next package is one bounded **failure-path qualification** subset. Reuse its
job-scoped trace and checked ownership model; do not rebuild the max-graph
fixture or add another telemetry system. For example, test cancellation after
actual destination bytes have been written, or inject a specific native-release
failure and verify truthful retained ownership/retry behavior. Preserve exact
surviving paths/grants and never count unverified release as zero ownership or
turn a failed/interrupted job into COMPLETE.

- Freeze one bounded accepted-profile stress fixture, for example the existing
  ten-second/ten-clip/two-video-source plus one-music envelope, and its independent
  frame/audio oracle before editing.
- Measure actual source snapshots, decoded PCM/buffer lifetimes, workspace/output
  bytes and cancellation/cleanup behavior. Distinguish application allocations
  from reference-oracle overhead and report the real guest/device heap.
- Require exact declared caps, explicit unsupported/resource errors before output,
  unchanged originals, immutable approvals and service ownership. Do not mask
  allocation failures by raising heap caps or widening timeouts/assertions.
- Use only bounded test-owned files/volumes and authorized disposable helpers;
  never fill shared disks or modify unrelated devices.
- Qualify longer sources/windowed decoding only after a separately reviewed
  resource/clock contract. Physical thermal/throughput/audio-route and release
  qualification remain separate and honestly unverified where unavailable.

Stop at that package boundary. Do not automatically start M4 layers/transitions/
subtitles, regenerate release credentials/candidates, or run hosted CI.

## 5. Preserve architecture and finish with evidence

Keep `org.libreframe.app`, Views/Material Components, AtomicFile protections,
integer microseconds, URI grants, shared and historical source accounting,
protected originals, durable foreground-service jobs and verified owned-output cleanup.
No incidental Compose/Room/DataStore migration, AI/model/network/account/billing
dependency, compulsory watermark, silent quality fallback or invented frame accuracy.

Do not change the visual design for a qualification/headless feasibility package.
Any necessary UI must follow the linked Corto design and accessibility contract.

Update directly related progress, architecture, qualification and matrix entries
with the exact implemented subset and measured artifact-linked results.
Finish with:
- Team roles and skills actually invoked.
- Chosen package, important decisions and changed files.
- Exact checks, APK/source provenance and outcomes.
- N5 gate table, owner-dependent blockers and the next bounded package.
- Explicit confirmation of what was not committed, signed, published or verified.
