# Release roadmap: a reliable, non-AI editor

Planning baseline: 2026-10-29, application version `0.1.0`. Repository review found no published GitHub releases or open issues. Versions below are proposals, not published releases or delivery-date commitments. The feature review records the initial baseline; subsequent implementation is tracked in [roadmap completion](roadmap-progress.md).

**Packaging change (2026-12-03):** the user-requested
[Studio-only0.2.1/code4](google-play/studio-only-release.md) removes Classic
components and foreground-service/notification permissions from the new
signed package while retaining existing private data and grants. Historical
Classic milestones and evidence below remain history, not shipped features
or new Studio qualification. No full milestone/release gate is closed by
removing those components.

## Product boundaries

**Creative package authorized (2026-12-07):** the user specifically requested
12 supported transition styles and a bounded 15-style deterministic video
catalogue with six additional original color looks. This supersedes the older
one-dissolve/unscheduled-filter baseline only for this package. Shared
preview/export, explicit source-handle preparation and schema compatibility
are required; native and signed-generation proof is tracked in
[progress](roadmap-progress.md#creative-expansion-under-verification-2026-12-07).
It is not authorization for AI, copied packs, arbitrary effect stacks or
unqualified device/profile promises.

Every phase is local-first, free, and **non-AI**. AI features are excluded, not reserved for a later phase. Do not add model downloads, inference SDKs, on-device or cloud AI processing, automatic speech captions, translation/dubbing, voice synthesis/cloning, subject recognition, or generative media. Offline inference is still AI and is not an exception.

Manual subtitles, user-written text, deterministic image transforms, ordinary compositing, and conventional audio mixing are eligible. Dependencies must be checked for hidden model downloads or AI services. No phase requires an account, backend, ads, payment, watermark, or upload. Cloud-backed document providers may require their own connectivity; offline support applies to locally readable media.

## Historical feature review (initial planning baseline)

The [feature matrix](feature-matrix.md) is broader than the executable app. Ten rows are Partial; none is Implemented or Verified. Source presence and existing test files are not proof of a passing workflow.

| Area | Present in the source | Release gap |
|---|---|---|
| Import and preview: F03, F68 | Video document picker, attempted persisted read grant, platform `VideoView` playback | No timeline or selected-range preview; missing media requires a new project rather than relinking. |
| Editing: F01 | One source, numeric trim bounds, immutable metadata | No split, sequence, reorder, undo/redo, compositing, text, or audio edits. |
| Drafts: F64, F65 | Explicit atomic JSON saves and project reopen/list | No autosave or recovery tests. The schema marker is written but not validated/migrated; unreadable projects are silently omitted from the list. No rename/delete UI. |
| Export: F69, F70, F74 | Bounded-buffer encoded-sample copy into MP4 | Start may precede the requested trim. Source codecs are retained; H.264/AAC output is not guaranteed. No rendering, encoder profiles, or independently checked A/V sync. |
| Job safety | Activity-owned executor and cancellation flag | Activity destruction cancels work. Job/destination state is not durable, overlapping exports are not prevented, and successful partial-file deletion is not verified. |
| Offline/free access: F72, F75 | No Internet permission, account, billing, ads, or added watermark in the current path | Needs device-level offline and export checks; this is not yet a release audit. |
| Build and distribution | Gradle project and two trim-model unit tests | The existing verification record reports AGP resolution failure, not a successful Android build. No CI workflow, installed-app results, or physical-device report is present. |

Evidence: [architecture and verification record](architecture.md), [app configuration](../app/build.gradle.kts), [activity](../app/src/main/java/org/libreframe/app/MainActivity.kt), [project model](../app/src/main/java/org/libreframe/app/EditProject.kt), [store](../app/src/main/java/org/libreframe/app/ProjectStore.kt), [exporter](../app/src/main/java/org/libreframe/app/TrimExporter.kt), and [unit tests](../app/src/test/java/org/libreframe/app/EditProjectTest.kt).

## Release sequence

M0 remains an incomplete foundation. Reliability comes before expanding the editor. Its originally requested text/audio vertical slice moves to M3; shipping M1 must not be described as completing that slice.

| Phase | Proposed release | User outcome | Required deliverables |
|---|---|---|---|
| **M1: next phase** | **0.2.0, offline trimming alpha** | Reliably import, trim, save/recover, and export one supported video | Reproducible build/CI, recoverable projects, source relinking, honest sample-copy boundaries, safe export jobs, signed alpha and evidence pack |
| M2 | 0.3.0, timeline alpha | Assemble multiple clips with reversible edits and accurate rendered export | Versioned clip graph, edit commands, timeline, shared preview/export composition, H.264/AAC rendering |
| M3 | 0.4.0, everyday editing alpha | Crop/reframe, add manual titles and music, and export the complete edit | Manual visual tools, text renderer, source-plus-music mix, original M0 end-to-end demonstration |
| M4 | 0.5.0, layers and manual subtitles alpha | Use overlays, simple transitions, and manually authored/imported captions | Bounded multitrack composition, cross-dissolve, manual caption editor, SRT/WebVTT workflows |
| M5 | 0.6.0, public-beta candidate | Edit and share predictably on declared reference devices | Bounded caches/proxies, supported export profiles, MediaStore/share sheet, accessibility/localization, beta release audit |

Order is dependency-based, not a calendar estimate. M2 depends on M1's storage/job guarantees; M3 depends on M2's renderer; M4 extends that renderer; M5 validates the resulting complete workflows. Estimate each phase after its predecessor's evidence is available. Do not announce a 1.0 date or claim feature parity from this plan.

**Standing engineering priority:** remaining M1 signing/distribution/release approval and CI are non-blocking for internal M2 and subsequent dependency-ready packages. They remain release gates, not reasons to repeat completed N5 work. The current M2 renderer-feasibility checkpoint is partial: no-audio export and API-36 paused-frame evidence exist; AAC timing and API-29 paused preview still gate complete rendered workflows. See [progress](roadmap-progress.md).

The user subsequently approved staged M3 delivery. The [renderer-prerequisite package](architecture.md#staged-m3-renderer-prerequisite-verification-2026-11-01) repairs those AAC/paused-preview failures on its bounded profile. Next is one reviewed M3 visual package, then static titles and one music track; full M3, long-render and physical qualification remain separate.

The approved [M3 visual package](architecture.md#staged-m3-visual-package-2026-11-02)
is now implemented with separate current-generation qualification: centered
preview, primary drag trimming, reversible framing, three common solid canvases
and basic color adjustments. After its technical gates pass, the next bounded
package is static manual titles, followed separately by one local music track.
Neither this work nor open release/signing/CI gates authorizes roadmap M4 or
claims a completed M3 release.

The [next static-title debug package](architecture.md#staged-m3-static-manual-titles-2026-11-02)
is now implemented and locally verified as one bounded F25 subset. One timed
user-written title, native Unicode/BiDi rendering, atomic undo/recovery and
service-owned export are delivered; imported fonts/rich spans/animation are not.
Next is one local music track and the remaining M3 end-to-end slice, not M1/N5
release work. Physical/long-performance, signing and external release gates stay
separate; no M3 release is approved by these debug results.

## Corto identity and design package (before N5)

The user-selected commercial name is **Corto**, replacing the provisional LibreFrame display name. The [Corto design integration plan](corto-design-plan.md), following the supplied [asset-kit instructions](../assets/README.md), is delivered and locally verified before further N5 implementation:

| Step | Deliverable | Acceptance |
|---|---|---|
| B1: brand foundation | Supplied Material 3 Views theme, semantic light/dark palette, Nunito/Nunito Sans fonts | Fixed Corto colors, correct heading/body/control font roles, no Compose rewrite or font downloads |
| B2: application surfaces | Corto launcher label, adaptive/round/themed icons, ink splash and notification symbol | Supplied geometry retained; stable application ID/storage/grants |
| B3: current screens | Branded project cards, outlined trim fields, Material buttons/dialogs, logos and restrained mascot states | Ink on coral/sun, readable light/dark contrast, scrolling/large text/insets, existing recovery/export semantics retained |
| B4: notices and evidence | Offline About/font-license view, dependency/asset inventory and regression checks | Both complete OFL notices bundled; measured build/device results, no new network permission |

**B1-B4 delivered (2026-10-29):** the full check passes 20 unit and 66 API 36 device tests, APK assembly and lint (0 errors / 52 warnings). Four branding tests additionally pass in dark mode at 200% text. Light/dark project screens and large-text scrolling were visually inspected; this is not a full accessibility or physical-device qualification.

This package does not add in-video stickers, captions, music, a renderer, or a store release. Keep `org.libreframe.app` as the technical update identity; a display-name change must not discard projects or URI grants. Store artwork and unused mascot/library assets remain supplied resources for later eligible workflows. Corto is the selected product name, not a claim of completed trademark/distribution clearance. Completion is tracked in the [short report](roadmap-progress.md); N5 remains next afterward.

## M1: next release execution plan

**Frozen pre-sequence N5 qualification revision:** revised qualification passed on both APIs using the same application/test APKs. Six positive-export cases include a portable two-frame 80 ms clip; a seventh subcase exported a 40 ms frame on API 36 and asserted rejection of API 29's muxer-generated missing-duration fixture. General API 29 single-frame support remains unqualified; no production duration fallback was added. Later sequence/command APK checks are recorded separately and do not inherit this full qualification.

**Progress (2026-10-30):** N1 build foundation, N2 draft protection, N3 recoverable media access, N4 trustworthy export and Corto B1-B4 are delivered. **The local engineering package is verified; public N5/M1 release gates remain open.** Final revised qualification passed all 77 tests and ten real process-death cycles per API, ten-minute decoded A/V (maximum 42.729 ms) and guarded 4 MiB real ENOSPC on both APIs using matching APKs. Latest unit/lint results are 20 tests passed and 0 errors / 53 warnings for each debug/release lint. Both persisted evidence archives passed final verification. The unsigned candidate passed identity/checksum, all 125 source-input, bundled-document and notice checks. Strict offline corpus coverage is partially closed, not complete UI/service or physical/provider qualification. Separate-context engineering review is complete, not external public-release approval. The candidate remains unsigned and not installable. CI is deferred.

**Release track: finish N5 qualification** — physical low-memory/midrange full workflows, broader media/provider/global-storage checks, peak-memory/thermal baselines, external signing/certificate/update checks, clean commit-linked release evidence and distribution/legal/policy clearance. N6 remains optional. Separately authorized internal M2 work now includes the durable sequence foundation and bounded headless command transactions; timeline UI and renderer remain gated. See [alpha qualification](alpha-qualification.md), [release notes](alpha-release-notes.md), the [verification record](architecture.md) and [short completion report](roadmap-progress.md). This does not complete M1 or approve a release.

### Scope and architecture

Keep the release deliberately small: one video and optional source audio, trim, draft recovery, relink, and MP4 sample-copy export. The N4 implementation narrows the initial target to progressive SDR MP4 containing one H.264 **Baseline**, constant-frame-rate track, up to 1080p/30 fps, with optional AAC-LC mono/stereo audio. Baseline-only is intentional: reject Main/High profiles and B-frame/reordered timing instead of emitting unsafe sample-copy cuts. Small synthetic API 36 tests are evidence only for their recorded fixtures, not the entire resolution/device envelope. Probe actual tracks and reject unsupported inputs before opening output; do not silently transcode or promise support for HEVC, VFR, HDR, or 4K.

Retain Views and `AtomicFile` for M1 as a proposed alternative to a wholesale Compose/Room/DataStore migration. Record and review that architecture decision before implementation. Introduce AndroidX lifecycle/Activity Result APIs and structured coroutine job state. Move export ownership out of the activity and satisfy the applicable Android foreground/background execution and notification rules. Keep integer-microsecond project timing.

M1 does not introduce a timeline, multiple clips, text/effects rendering, audio mixing, or frame-accurate re-encoding. Preserve the existing sample-copy path only with an explicit, tested boundary policy.

### Work packages

Assign a named implementation owner and reviewer to each package at kickoff; no individual or completion date is assumed here.

| Package | Priority / dependency | Deliverable and completion check |
|---|---|---|
| N1: establish the build | P0 / none | Resolve the toolchain/dependency issue, verify wrapper integrity, and pin a tested toolchain. Add clean-checkout CI for `:app:testDebugUnitTest`, `:app:assembleDebug`, and `:app:lintDebug`. Preserve logs and an installable debug artifact tied to a commit. Do not change versions by guesswork. |
| N2: protect drafts and state | P0 / N1 | Validate schema versions, migrate supported older data, reject newer schemas without overwriting them, and surface corrupt-project errors with recovery options. Autosave accepted edits before acknowledging them. Restore editor and pending picker/job state after recreation; mark killed jobs interrupted rather than complete. Add storage, migration, and recovery tests. |
| N3: make media access recoverable | P0 / N2 | Preflight read grants and media metadata; relink missing sources in the existing project. Confirm changed duration/identity before reconciling trims. Add project deletion that never deletes original media and releases only grants unused by other projects. Report provider, permission, and storage failures explicitly. |
| N4: make export trustworthy | P0 / N2, N3 | Persist job state; serialize or reject overlapping exports. Show requested versus effective sync-sample trim bounds and confirm any difference. Preview the effective range. Sync and read back output samples/timing before completion; a successful platform muxer call is insufficient. Report status/cancellation honestly; only show percentages if measurable. Verify cleanup and identify any partial output the provider refuses to delete. Interrupted exports restart into a fresh destination, not a half-written file. |
| N5: qualify and package the alpha | P0 / N1-N4 | Cover the acceptance matrix below with automated tests where practical and recorded device checks. Give start/end fields distinct accessible labels, retain invalid input for correction, and support large text. Produce a signed alpha APK, checksum, release notes, known limits, notices, and a commit-linked verification report. Keep signing credentials outside the repository. |
| N6: small project-list polish | P1 / N3 | Rename projects and display useful saved/source status. This is the first scope cut if it threatens a P0 deliverable; renaming must not change source identity. |

### M1 release gates

- Clean, commit-linked unit tests, debug build and lint have no unresolved release-blocking findings. Install and exercise the resulting APK, rather than treating compilation as workflow evidence. Hosted CI is explicitly deferred by the user; no hosted pass is claimed or added to the current local engineering scope.
- Run the supported-media corpus on API 29 and API 36 emulator images plus a physical low-memory and a physical midrange device. The device families in the architecture document remain proposals until acquired; record exact substitutions and capabilities.
- Complete every mandatory import -> trim -> save/reopen -> export case, plus ten consecutive full-cycle repetitions per physical reference device. Include portrait rotation, video without audio, AAC mono/stereo, short clips, and a ten-minute A/V reference fixture.
- Independently inspect exported streams and decode the result. The first decodable frame and output duration must match the **reported effective bounds** within one video frame or audio packet, whichever is longer. Measure A/V offset at the start, middle, and end of the ten-minute fixture; target absolute error <= 50 ms. This is not a frame-accuracy claim against arbitrary requested bounds.
- Across ten forced-process-death recovery cycles, retain the last acknowledged edit. Exercise cancelled pickers, revoked grants, unavailable providers, corrupt/newer-schema projects, full storage, export cancellation, navigation/recreation/backgrounding, and provider cleanup refusal. None may silently lose a draft or report a failed/interrupted job as complete.
- Repeat the locally stored-media workflow in airplane mode. Confirm unchanged source-file hashes, no added application watermark/end card, no application network permission, and no account/payment path.
- Record peak memory, export duration, and device/thermal conditions as baselines, not performance claims. Attach fixture provenance/licenses, exact toolchain, commit, test output, failures, and output-inspection results to the release evidence.
- Before public distribution, clear the provisional app/package name, current target-API policy, codec/distribution obligations, privacy disclosures, and dependency notices. A failed gate means no public release; do not bypass it by relabeling unsupported behavior.

## M2: a real sequential editor

Feature focus: F01, F03, F64, F65, F69, and the rendering subset of F70/F74.

**Authorized engineering checkpoints (2026-10-30):** the schema-3 sequence foundation is followed by schema-4 headless split/undo/redo transactions. The user approved left-ID retention/right-segment selection, one atomic graph/history/cursor/selection record, monotonic revisions, explicit 100-entry/8 MiB rejection without pruning, a history-reset API, and reversible integration of existing one-clip trim/relink. This is not a timeline-alpha release: multi-clip UI/preview/export, renderer dependencies and ripple/gap semantics remain disabled. Current checks and limits are in [architecture](architecture.md); earlier N5 candidate/evidence remains tied to its frozen APKs.

**Deliverables**

- A typed, versioned source/clip/sequence graph with stable IDs, source-to-timeline time mapping, and migrations from M1 projects. Define ripple versus gap behavior explicitly.
- Commands for add, trim, split, reorder, duplicate, delete, replace, and merge; zoomable timeline, selection, scrubbing, snapping, bounded thumbnails, and undo/redo. Persist accepted commands without changing originals.
- A local rendering-engine decision and compatibility spike, evaluating maintained options such as Media3 composition against the required API, codec, timing, and license constraints. Deliver a shared preview/export graph and tested 720p30/1080p30 SDR H.264/AAC output. Arbitrary multi-clip edits must render correctly; concatenating compressed samples is not an acceptable substitute. Keep sample-copy only as a verified eligible fast path.

**Exit gate:** a ten-clip project survives save/reopen and migration; undoing/redoing 100 commands restores the expected graph exactly. Independently decoded exports match the sequence and cuts within one output frame, maintain <= 50 ms A/V offset on the reference corpus, and never overwrite source media. Do not expose a preview-only edit as exportable.

## M3: manual picture, titles, and music

Feature focus: F04/F05, basic F19, the manual/system-font subset of F25, and the basic mix subset of F35. These subsets do not complete the entire feature rows.

**Bounded local checkpoint (2026-11-02):** visual/basic-color and static-title
slices are followed by source mute/gain plus one local AAC-LC M4A track.
Schema7/journal5 recovery, shared PCM, clipping refusal and audio-over-still
audition have separate debug/decoded-output evidence. The current profile limits
each whole source and project to ten seconds; it is not long-source or moving
audio/video preview qualification. Split-run device results, actual recovery and
unverified physical/resource gates are recorded in [architecture](architecture.md#staged-m3-source-sound-and-one-local-music-track-2026-11-02).
Full M3 exit/user-flow hardening remains separate; release/signing/CI do not
block that internal engineering work.

**Subsequent bounded vertical-slice proof:** the actual UI now completes
offline import -> trim -> manual picture/color -> title -> source/music ->
save/reopen -> reviewed foreground-service export, with every accepted node
checked in independently decoded output on API29/36. This closes the original
M0 manual text/audio vertical slice for the current ten-second profile.
Maximum-envelope/resource, longer-source and physical qualification are still
separate; no entire historical feature row or unrestricted M3 release is marked
complete. See [workflow evidence](architecture.md#staged-m3-offline-ui-to-service-workflow-2026-11-02).

**Current-profile resource checkpoint:** two ten-second stereo sources,
ten clips and music now have independent complete-output, actual resource
high-water, source-cap rejection and live PCM/ENCODE cancellation evidence.
This narrows the prior resource gap without expanding the profile or qualifying
physical performance, full-entropy byte ceilings or unexercised release/output
failure paths. See [measured scope](architecture.md#staged-m3-resource-envelope-hardening-2026-11-02).

**User-prioritized selected-segment checkpoint (2026-11-03):** durable segment
selection, reviewed frame-grid Split, undo/redo and pending-proposal recovery
are implemented within the same bounded profile. Selection does not insert
history or prune redo; title/music remain project-clock values. Whole-graph
rendered export now have bounded current native acceptance: host178, native78
per API29/36, exact split/M3 output, actual cold recovery and eight visual
configurations per API. See [current scope/evidence](architecture.md#selected-segment-navigation-and-split-2026-11-03).
Speed and local graphics/layers are separate next packages, not delivered
features or permission for an automatic full-M4 scope.

**Deliverables**

- Crop, rotate, mirror, position/scale, fit/fill, common aspect ratios, solid backgrounds, and deterministic exposure/contrast/saturation with reset/compare.
- User-written, timed text with alignment, basic styling, system-font fallback, Unicode/RTL, and matching export rendering. No generated writing, animated-title pack, or downloadable font library.
- Source-audio mute/gain plus one user-supplied music track with placement, trim, gain, fades, and explicit clipping warnings. No automatic ducking, speech enhancement, separation, or synthesized voices.

**Exit gate:** visual reference fixtures confirm orientation, crop, colors, and title placement in both preview and exported frames. Audio fixtures confirm placement within one output frame, measured gain/fades, and visible warnings for deliberate clipping cases. Demonstrate import -> trim/sequence -> text -> audio -> save/reopen -> export offline. Only then record the original M0 text/audio vertical slice as complete.

## M4: layers and manual subtitles

Feature focus: a bounded F02 workflow, one F08 transition, normal-alpha F22, manual F28, and F31/F33 subsets.

The separately user-authorized
[Studio transition slice](architecture.md#studio-source-handle-transitions-2026-12-01)
extends only Studio to three original transition types with source handles
and editable duration. It does not expand the Classic profile or close the
full F08/M4, physical, N5 or release gates below.

Current debug subsets include [manual caption exchange/operations](architecture.md#manual-cue-split-and-touching-merge-2026-11-04-bounded-f31)
and [one production fixed cross-dissolve](architecture.md#production-fixed-cross-dissolve-2026-11-04-bounded-f08).
The latter preserves the existing PNG/title/caption/music graph through native
review and service output, but only on the approved upright720p30/NORMAL profile.
The subsequent [PiP-first slice](architecture.md#production-pip-first-video-overlay-2026-11-04-bounded-f02)
verifies one NORMAL base plus one silent independently timed live overlay and
all existing layers/audio on its own final debug pair. The subsequent
[four-audio slice](architecture.md#four-audio-reference-profile-2026-11-04-bounded-f35)
verifies base/optional-PiP/two imported lanes through actual Listen/service
output on a short reference. The subsequent
[combined three-role slice](architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference)
verifies dissolve plus independent PiP/four-audio on the approved720p30 profile,
including history/removal and native service output. Locks, long/physical and
the complete feature/exit gates below remain separate.

**Deliverables**

- At least two visual layers and four audio tracks in the declared reference profile, including picture-in-picture and layer visibility/mute/lock. Use normal alpha compositing; advanced blend modes remain deferred.
- An editable cross-dissolve with explicit source-handle and too-short-clip behavior; reject invalid transitions rather than silently changing duration.
- A manual caption editor with timing, styling, line wrapping, merge/split, and overlap diagnostics. Support SRT and a documented text-cue subset of WebVTT import/export plus burn-in. Report unsupported format constructs rather than dropping them silently.

**Exit gate:** a two-visual/four-audio reference project previews and exports the same timing and composition within one output frame, including cross-dissolves and short-clip failures. Supported caption text/timing round-trips with <= 1 ms timestamp rounding; malformed input and unsupported WebVTT constructs produce actionable diagnostics. All captions are typed or imported by the user; no speech recognition, word alignment, or translation dependency is present.

## M5: performance and public-beta readiness

Feature focus: F69, tested F70/F74 profiles, F72/F73/F75, plus regression coverage of earlier phases.

The [share-only delivery slice](architecture.md#m5-verified-completed-output-sharing-2026-11-04-bounded-f73)
now verifies exact completed-MP4 receipts/read-only Android chooser and recovery
with host12/device34. The approved
[gallery-copy continuation](architecture.md#m5-idempotent-gallery-copy-delivery-2026-11-05-bounded-f73)
implements idempotent exact-MP4 copying into owned pending MediaStore rows,
without moving/overwriting the SAF original. Host8/debug builds, distinct
transport/widgets30/31 plus corrected MIME1/1 and collision1/1 are recorded.
Final actual UI-to-gallery native1/1 passes API36 in19.501s with six frames/
9,600 PCM frames, exact hashes, real recreation/repeat-save reuse and released
ownership. Receiving-app grants, actual process death,
API29/physical/provider/performance, caches/profile
controls and the remaining M5 exit gates below are not completed.

**Deliverables**

- Bounded thumbnail/waveform caches, eviction and clear-cache controls, adaptive preview, and an explicitly budgeted proxy path. Export must read original media, not silently use lower-quality proxies.
- Capability-probed H.264/AAC resolution/FPS/bitrate profiles, actionable unsupported-profile errors, MediaStore saving, and the Android share sheet. Retain the document-picker destination option. No 4K/60, HDR, wide-color, or extra-format promise without a separate tested scope decision.
- TalkBack and 200% font-size checks, human-authored localization with an RTL test locale, interruption/thermal/storage testing, migration regressions, and a reviewed privacy/license/free-access release checklist.

**Exit gate:** on the declared midrange reference profile, target warm-cache p95 scrub response <= 250 ms and at least 95% of expected frames during a 60-second 1080p30 preview. Low-memory devices may use a declared lower-resolution preview, never a silently degraded export. Complete a ten-minute reference export without OOM on both physical reference classes and publish measured peak memory/thermal results. These are proposed acceptance targets, not measurements; if missed, narrow the advertised profile and repeat qualification. All mandatory workflows pass and no critical/high release-blocking defect remains before a public beta.

## Deferred and excluded work

**User-prioritized editing queue (2026-11-03):** implement selected-segment
navigation and duration-preserving Split first. Segment selection is durable
navigation, not an undo-budget-consuming edit. Selected-segment constant speed
and authorized local graphic overlays are reprioritized for separate reviewed
packages; retime/ripple/audio-pitch and overlay anchoring/layer/asset contracts
are not assumed. This is not permission to implement all requested tools in one
batch, expand output limits or redistribute Corto branding as stickers.

The bounded constant-speed slice is now implemented with explicit approved
timing/pitch policy and scoped native/UI/recovery evidence. It does not complete
F09 or M3: broad regression selections retain a normal rotation270 duplicate
and a legacy stereo Muxer error. Next internal work is one reproducible native
fidelity/stereo-stability package before new graphics consumers. See
[exact evidence](architecture.md#selected-segment-constant-speed-2026-11-03-bounded-debug-subset).
Release/signing/CI remain non-blocking; technical failures are not waived.

AI-focused historical targets F14, F17, F29/F30, F32, F42-F44, F48/F49, and F55-F62 are excluded from this roadmap. Mixed targets such as F23, F24, F28, F41, F46/F47, and F63 admit only explicitly manual or deterministic non-model subsets; their AI portions remain excluded.

Other non-AI targets are not automatic commitments. Keyframes, speed ramps, masks/chroma key, classical optical flow/tracking/stabilization, advanced grading, voiceover/DSP, photo editing, templates/stock packs, portable project archives, and cloud/collaboration require separate proposals after these phases. No backend is funded or designed by this plan. Do not add those dependencies to the next release.

## Delivery controls and risks

| Risk or dependency | Required control |
|---|---|
| Build resolution or devices remain unavailable | Block the release gate; record the actual failure and acquisition/runner need. Never substitute source inspection for build/device evidence. |
| Chosen render engine cannot represent an edit or codec | Prove preview/export support during the M2 spike before adding the UI; reject unsupported cases rather than introducing silent approximations. |
| Schema or URI changes make old projects unreadable | Keep migration fixtures and recovery copies; preserve unsupported/corrupt originals, expose errors, and test shared/revoked grants. |
| Long-running work exceeds OS, memory, or thermal limits | Validate foreground/background execution on target APIs; measure on physical devices, bound caches, and reduce only declared preview profiles. |
| Dependency, asset, codec, or public-name rights are unresolved | Maintain the license inventory and block distribution until the relevant review is complete. Do not add an asset pack or inference SDK as a shortcut. |

For each phase, deliver implementation and tests, project migrations where needed, an installable artifact, changelog/known limits, updated feature-matrix evidence, and a reproducible device/media report. Keep rows Partial until the complete row workflow passes its documented acceptance tests. Any scope change must update this roadmap, dependencies, release notes, and matrix together; adding AI is outside the product boundary, not a stretch goal.
