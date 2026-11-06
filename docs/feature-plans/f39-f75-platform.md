# Corto F39-F75: local media, data, and platform planning

Planning only; no capability, implementation, milestone approval, or passing test is created by this document.
Read the [shared planning guide](README.md), [design review](design-review.md), [matrix](../feature-matrix.md), and [current roadmap](../release-roadmap.md).
The design review owns official competitor research; the interaction ideas below are original Corto proposals, not competitor claims.

## Shared engineering baseline

- Current UI/export is still one source/trim. The sequence model and bounded headless split transactions use schema-4 AtomicFile project state; v1/v2/v3 recovery copies are preserved.
- `MediaAccess.kt` requires durable content-URI read grants; `ProjectMedia.kt` handles confirmed relinks and conservative grant release.
- `ExportJobs.kt` persists immutable approvals/destination history; `ExportService.kt` owns work, cancellation, and interrupted recovery.
- The current path is progressive SDR Baseline H.264 CFR <=1080p30, optional AAC-LC mono/stereo, complete-GOP sample copy.
- Preview is approximate `VideoView`; there is no renderer, audio mixer, photo pipeline, template engine, or general job scheduler.
- Frozen pre-schema-3 N5 evidence records 20 unit/77 device tests per API 29/36, ten process-kill cycles, synthetic long-A/V and guarded 4 MiB real ENOSPC. Later foundation/command checks are separate; see architecture.
- Physical/provider/global-storage/performance qualification, signing, external clearance and clean commit-linked release evidence remain open. Emulator fixtures do not close those release gates.
- Preserve `org.libreframe.app`, Views, AtomicFile, integer microseconds, service-owned durable jobs, URI grants, and protected originals.
- Any new model below is a proposed versioned contract, not an existing Kotlin class; migrations preserve byte-exact originals before changed saves.
- All work stays local and non-AI: no models, downloads, inference, accounts, payment, backend, or network permission.
- Corto palette: Coral #FF5B3A, Sun #FFC93C, Ink #1F1A33, Cream #FFF4E6, Coral Deep #C2391B, muted #5A5470/#B7B1CC.
- Use Nunito headings, Nunito Sans body/controls/timecodes, ink on coral/sun, 12/20/28dp shapes, 48dp touch targets.
- Every proposed View supports light/dark, 200% text, TalkBack, non-color status, keyboard/switch navigation, and reduced motion.
- Coral on cream is decorative only unless reinforced by an ink boundary/shape and label; use Coral Deep for meaningful small accents.
- Pale outline variants cannot be the sole input/focus boundary; verify >=4.5:1 normal text and >=3:1 meaningful controls.
- Owners below are roles: UI designer, frontend Views engineer, media engine engineer, data/platform engineer, QA/device engineer.
- Dependency lists separate required cores from optional enhancements; shared safety requirements F64/F68 do not depend on feature consumers.

## F39 - Classical beat and onset markers

**Baseline and scope**
- Matrix: Planned; no detector or evidence. Only classical signal processing and user-authored markers are eligible.
- Phase: unscheduled beyond M5; M3 music placement does not approve beat analysis or synchronized edit generation.
- Outcome: users find rhythmic edit points without transmitting audio or accepting unexplained automatic cuts.
**Entry and original workflow**
- Enter Music > Rhythm map after choosing an ordinary readable audio source.
- A Corto "pulse ribbon" shows sun onset ticks above a cream waveform and coral user-confirmed ticks below.
- Choose analysis range and sensitivity; explain that onsets are transients, not guaranteed musical beats.
- Analyze locally, audition around each candidate, add/move/delete markers, then explicitly commit selected markers.
- Preview proposed snap/cut points in a separate review lane; apply one reversible edit command only after confirmation.
**State and recovery**
- States: no audio, ready, scanning, candidates, edited, committing, unavailable, interrupted.
- Cancel discards unaccepted analysis, not existing markers; errors retain manual work and identify the unreadable source.
- Process death marks analysis interrupted; restore the last acknowledged marker set and offer a fresh scan.
- Progress uses decoded samples/range only when duration is known; otherwise show a cancellable indeterminate state.
**Views and local contracts**
- Frontend provides selectable marker rows, audition buttons, numeric microsecond adjustment and undo actions beyond dragging.
- TalkBack announces candidate/confirmed status, timestamp and ordinal; crowded ticks have an equivalent list.
- Proposed `RhythmAnalysis` stores source fingerprint, rangeUs, algorithmVersion, parameters and candidate provenance.
- Engine decodes bounded PCM windows, computes spectral-flux/energy onsets and optional autocorrelation tempo hypotheses.
- Never label a tempo hypothesis as certain or use a learned classifier; timeline mapping must handle edit offsets.
- Durable analysis jobs use a separate typed job record/service contract; do not overload an export approval.
- Versioned marker commands preserve manual markers when algorithm parameters or sources change.
**Security and dependencies**
- Require F68 read access, reject protected audio, retain rights/provenance; no recording or asset download is implied.
- Core: F03 timeline contract, F35 audio mapping, F64 persistence, F68 grants; optional F01 cut application, F52 template alignment.
**Work packages**
- UI: rhythm ribbon/storyboard; frontend: list and review; media: deterministic detector; data: marker migration/job journal.
- QA: synthetic impulses, silence, irregular tempo, stereo cancellation, revoked grants and process-kill fixtures.
**Acceptance and verification**
- Impulse fixtures locate onsets within one analysis hop; repeated runs with the same version produce identical markers.
- Ten cancel/kill cycles preserve accepted markers; no cut occurs before explicit commit.
- On-device verify audition and accessibility; after a future renderer exists, decoded cuts match committed timestamps within one frame.
**Risks and decisions**
- Tempo ambiguity, codec priming and long-song thermal cost remain risks; decide hop size, bounds and confidence vocabulary by spike.

## F40 - Conventional voice and tempo effects

**Baseline and scope**
- Matrix: Planned; no DSP. This proposal is ordinary pitch/formant/tempo processing, never voice synthesis or cloning.
- Phase: unscheduled beyond M5; M3 gain/fades do not include these effects.
- Outcome: alter a user's supplied recording with explicit duration and pitch policies.
**Entry and original workflow**
- Enter Audio > Tone bench on a selected clip; show a Corto "before/after tuning fork" comparison strip.
- Select pitch shift, formant adjustment or tempo/stretch; explain each control rather than promising a new speaker.
- Adjust bounded numeric values, audition a short loop, compare bypassed output, then apply a reversible effect node.
- Display source and resulting duration together; choose whether subsequent clips ripple or keep their positions.
- Review clipping/latency warnings before rendering; no preview-only effect may become a successful export.
**State and recovery**
- States: unsupported, idle, auditioning, rebuilding, accepted, interrupted and failed.
- Changing parameters invalidates only the derived audition cache; cancel restores the last accepted node.
- Process death recovers accepted parameters and discards incomplete PCM; do not silently reuse stale processed audio.
- Device interruption stops audition; resumed playback requires a user action and restored route awareness.
**Views and local contracts**
- Views expose paired labeled sliders and editable numeric fields with reset/bypass controls.
- Announce pitch in semitones, formant ratio and tempo ratio; do not communicate differences through waveform color alone.
- Proposed `AudioDspNode` includes algorithmVersion, ratios, durationPolicy, channel layout and latencySamples.
- Engine evaluates licensed deterministic phase-vocoder/WSOLA-style candidates with bounded overlap buffers.
- Account for sample rate, codec priming, latency compensation and integer-microsecond timeline mapping.
- Export consumes the same accepted DSP graph as preview; unsupported combinations fail before destination creation.
- Persist nodes with graph-schema migration; unknown algorithms remain preserved but unavailable.
**Security and dependencies**
- Only granted unprotected sources; no speaker embeddings, biometric identity or downloadable voice packs.
- Core: F35 mixer/time mapping, F64 durable graph, F68 input; optional F09 video retiming coordination.
**Work packages**
- UI: tuning bench; frontend: parameters/audition; media: DSP/latency spike; data: node versioning and cache identity.
- QA: sine sweeps, impulses, speech-like synthetic signals and long mixed-audio fixtures with documented rights.
**Acceptance and verification**
- A 440 Hz tone shifted +12 semitones measures 880 Hz within declared tolerance; duration follows the selected policy.
- Export A/V offset remains <=50 ms on a ten-minute reference; clipping is warned, never hidden with unexplained gain changes.
- On-device cancellation, route changes and process kill cannot change originals or accepted parameter values.
**Risks and decisions**
- Artifacts and CPU cost may require narrower parameter limits; select algorithm/license and honest quality wording before UI approval.

## F41 - Deterministic noise and echo reduction

**Baseline and scope**
- Matrix: Planned, non-AI candidates only; no effects or evidence.
- Phase: explicitly unscheduled beyond M5; learned speech enhancement remains excluded.
- Outcome: reduce a selected predictable noise component without promising isolated or reconstructed speech.
**Entry and original workflow**
- Enter Audio > Cleanup bench; Corto shows a "noise postcard" containing the user's chosen noise-only range.
- Select a noise sample manually, choose spectral subtraction/gate parameters, then audition a separate test range.
- Compare original/processed at matched declared gain; show what is removed through an optional difference audition.
- Review strength and artifact warnings, reset or commit a reversible node.
- Echo controls appear only if a conventional algorithm has a validated reference/input contract; otherwise remain unavailable.
**State and recovery**
- States: needs sample, validating, profiling, audition, accepted, failed and interrupted.
- Reject zero-length/noisy-reference ambiguity with actionable guidance, not a fabricated clean result.
- Cancel deletes incomplete profiles/caches but retains acknowledged edits.
- Death restores parameters and sample range; rerun profiling after source fingerprint changes.
**Views and local contracts**
- Views provide range fields, sensitivity controls, bypass and difference-audition buttons.
- TalkBack distinguishes removed-signal audition from output; large-text labels never collapse into ambiguous icons.
- Proposed `NoiseProfile` stores source hash, rangeUs, FFT settings and algorithmVersion, not a learned representation.
- `CleanupNode` stores threshold/strength and reference identity; process bounded PCM with explicit latency.
- No "speech-only" mode, semantic speech classification, model inference or automatic voice reconstruction.
- Durably journal analysis separately from export; acceptance is atomic with project graph persistence.
- Migration preserves older nodes/profile metadata and fails explicitly for unsupported parameter versions.
**Security and dependencies**
- Noise profiles remain private, derived and deletable; no audio upload or hidden microphone capture.
- Core: F35 PCM/mixer, F64 persistence, F68 grants; optional F40 common audition infrastructure.
**Work packages**
- UI: postcard and truthful warnings; frontend: compare states; media: conventional reduction spike; data: derived profile lifecycle.
- QA: stationary hum/hiss, transient music, stereo phase and intentionally unsuitable noise samples.
**Acceptance and verification**
- Reference hum reduction meets a declared measured dB target without exceeding an agreed clean-signal distortion bound.
- Silence produces no NaNs or amplified noise; cancel/kill preserves acknowledged edits and unchanged source hashes.
- Decode future exports to verify gain, duration and <=50 ms A/V sync; test low-memory devices before any support claim.
**Risks and decisions**
- Musical noise and impossible single-input echo removal limit usefulness; decide algorithm and wording before implementation approval.

## F42 - Excluded source separation boundary

**Baseline and decision**
- Matrix: Excluded; licensed vocal/instrumental/source separation has no implementation or rights/device evidence.
- Phase: excluded from every current phase; this is a scope guard, not a future implementation proposal.
- Outcome: prevent the app from claiming isolated stems when it only has ordinary audio tracks.
**Entry and original boundary workflow**
- A requested "remove vocals" action receives a Corto "keep the tracks honest" explanation, not a disabled premium tile.
- State that Corto cannot recover independent sources from a mixed recording.
- Offer selection of an already separate, user-supplied licensed stem through ordinary local import.
- Permit manual mute/gain of an existing track; explain that EQ or channel subtraction is not source separation.
- Do not enqueue separation, present guessed progress or imply a download will unlock it.
**State and recovery**
- Boundary states are explanation, permitted import, cancelled picker and unavailable source.
- Cancelling leaves the project unchanged; import failures preserve the previous graph.
- Reopening after process death restores only an accepted ordinary track, never a pending separation task.
- No separator-specific retry, model installation or background result state exists.
**Views and contract constraints**
- Views use plain-language limitations and an accessible "Import separate track" alternative.
- TalkBack reads the limitation before the alternative; avoid imagery suggesting extracted vocals.
- Data accepts ordinary source/track references only; no stem-generation or separator node is proposed.
- Media validation checks channels, duration and timing using the ordinary import/mix path.
- Distinct stems retain user provenance; do not claim the app produced them.
- Unknown historical separator metadata is preserved read-only and reported unsupported, not executed.
- No schema migration may convert a mixed source into claimed isolated tracks.
**Rights and exclusions**
- Require authorization for imported stems; app licenses do not grant rights to the underlying performance.
- No learned models, weight files, online separators or "classical" workaround marketed as isolation.
- Core permitted dependencies: F35 ordinary track mixing, F68 import; optional F38 unprotected audio extraction.
**Review packages**
- UI: honest limitation; frontend: route permitted import; media: reject separator graph kinds; data: preserve unsupported records.
- QA: verify no separation entry point, task type, asset, dependency or output label is reachable.
**Acceptance and device checks**
- Searching commands/resources/dependencies finds no executable separation workflow or downloaded model hook.
- Airplane-mode stem import succeeds only for readable authorized files; cancellation and revoked grants are explicit.
- Export contains only supplied tracks and declared gain/mix operations; originals remain byte-identical.
**Risks and open decision**
- Misleading "vocal remover" copy is the primary risk; decide how unsupported imported metadata is explained.

## F43 - Excluded text-to-speech boundary

**Baseline and decision**
- Matrix: Excluded; TTS, supported voices and voice packs are absent.
- Phase: excluded, with no proposed later scheduling or platform-TTS exception.
- Outcome: keep user-written text and audio editing from implying synthesized narration.
**Entry and original boundary workflow**
- Requests to "read this title aloud" open a Corto "your words, your recording" explanation.
- Offer retaining text as a manual title/caption or selecting an existing authorized recording.
- A future user-recorded voiceover belongs to F36's separate unscheduled permission review.
- Do not invoke Android TTS engines: their voice downloads/network behavior are outside this boundary.
- Never show a generate-voice button, voice catalog or synthesis progress.
**State and recovery**
- Explanation dismissal is side-effect-free; ordinary audio picker state follows existing durable recovery.
- Missing audio is an import error, not a reason to synthesize a replacement.
- Process death never creates a speech job or transforms text into audio.
- Text drafts survive cancellation of the permitted import alternative.
**Views and contract constraints**
- Views clearly distinguish "Import recording" from "Add text"; neither is named narration generation.
- Accessible explanation states that captions/titles remain silent unless real audio is supplied.
- No `SpeechSynthesisNode`, pronunciation model, voice ID or synthesis cache is introduced.
- A text object stores only user-authored text/style/timing under F25/F28.
- Imported narration is an ordinary source reference with explicit user timing.
- Preserve unknown historical speech nodes as unsupported metadata; do not silently strip their audio expectations.
- Schema migration must not reinterpret a voice identifier as an installed capability.
**Security and permitted subset**
- No voice packs, synthesis SDK, inference dependency, download, account or service.
- Ordinary imported audio still requires URI access and rights to the recording.
- Core alternatives: F25 manual text, F28 manual captions, F35 imported audio, F68 grants; none depends on F43.
**Review packages**
- UI: boundary copy; frontend: text/import alternatives; media: reject synthesized graph types; data: unsupported-node preservation.
- QA: inspect manifest, dependency graph and commands for Android TTS bindings and remote voice hooks.
**Acceptance and device checks**
- Typing text never starts speech playback or background synthesis on API 29/36.
- Cancelled imports and denied grants leave text unchanged; missing voices never trigger a download prompt.
- Exported audio consists solely of declared supplied sources; caption rendering does not create speech.
**Risks and open decision**
- System accessibility speech is assistive UI behavior, not an export engine; keep that distinction explicit in documentation.

## F44 - Excluded personal voice creation boundary

**Baseline and decision**
- Matrix: Excluded; voice creation/cloning and consent/model workflows do not exist.
- Phase: excluded throughout; a consent checkbox does not authorize implementation.
- Outcome: avoid biometric identity collection and false promises of a reusable personal voice.
**Entry and original boundary workflow**
- "Create my voice" requests receive a Corto "recording stays a recording" explanation.
- Offer import of an authorized finished recording, not enrollment samples or voice training.
- If an ordinary clip is selected, permit only its existing playback/placement workflow.
- Do not suggest imitating a named person through pitch/formant presets.
- No enrollment wizard, consent capture, model readiness badge or voice marketplace is proposed.
**State and recovery**
- Boundary display has no persistent enrollment state; dismissal makes no project change.
- Interrupted permitted imports recover as ordinary picker context only.
- No process-death path can resume training or create a synthetic result.
- Existing audio remains accessible even when an unsupported voice-related project field is encountered.
**Views and contract constraints**
- Use a plain text limitation with accessible local-import action, not a personality/identity card.
- TalkBack distinguishes recording provenance from creator identity claims.
- No speaker embedding, voiceprint, training set, biometric profile or consent-token schema is added.
- Ordinary recording metadata should not infer age, gender, identity or authorization.
- Preserve unsupported imported node data without execution or model lookup.
- Export planning rejects an unresolvable cloned-voice node explicitly before destination creation.
- Migrations cannot claim a generated substitute for a missing recording.
**Security and permitted subset**
- Treat recording content as private media, not enrollment data; never upload or derive identity features.
- User-supplied recordings need performance/usage rights independently of app licensing.
- Core alternatives: F35 ordinary mix and F68 import; optional F36 user recording under its own future proposal.
**Review packages**
- UI: non-identity limitation; frontend: safe alternatives; media: unsupported node validation; data: prohibit biometric persistence.
- QA: inspect resources/storage/dependencies for enrollment, identity vectors, remote endpoints and voice-generation jobs.
**Acceptance and device checks**
- No microphone permission is added for F44 and no sample collection occurs from an imported clip.
- Airplane-mode use exposes no missing-model or voice-download prompt.
- Unsupported-node fixtures fail honestly while originals and unrelated acknowledged edits remain intact.
**Risks and open decision**
- Naming ordinary effects after real people can imply cloning; review preset/copy naming without designing the excluded workflow.

## F45 - Non-destructive still-image editing

**Baseline and scope**
- Matrix: Planned; current import accepts video only and there is no photo renderer.
- Phase: unscheduled beyond M5; M3 video transforms are not approval for a separate photo editor.
- Outcome: create a resized/cropped/annotated still while retaining its original.
**Entry and original workflow**
- Enter New > Photo after a separate scope decision; picker explains supported formats and durable access.
- Corto "paper mat" places the source inside a cream canvas with a sun original-size ruler.
- Set crop, orientation, dimensions and deterministic adjustments; add only supported manual overlays.
- Compare against original using a labeled toggle; review output dimensions, format and metadata before saving.
- Choose a fresh destination and reopen the saved image for independent visual verification.
**State and recovery**
- States: importing, ready, editing, rendering, saving, interrupted and unsupported.
- Cancel import or render keeps the previous accepted draft and source untouched.
- Decode failure, huge dimensions and disk-full errors identify the failed stage; never show a blank image as success.
- Death restores acknowledged edit parameters, not a partially encoded image; retry uses a fresh destination.
**Views and local contracts**
- Views expose crop handles plus numeric fields, aspect presets and a dimension/byte-estimate summary.
- TalkBack provides crop edges, rotation and reset actions; handles are not the only control path.
- Proposed `StillSource` records URI, dimensions, orientation, fingerprint and color metadata.
- `StillEditGraph` stores ordered transform/adjustment/overlay nodes; EXIF orientation is applied exactly once.
- Decode sampled previews and tile large images within declared pixel/memory caps.
- Durable still-export jobs snapshot graph/output policy; completion requires encoder close and readable output.
- Migrate video-only schemas additively; never infer a still from arbitrary MIME alone.
**Security and dependencies**
- Reject protected/unsupported files; preserve original EXIF privately and offer explicit location-metadata removal on export.
- Core: F04 transforms, F19 basic adjustments, F64 storage, F68 photo proposal; optional F25 text, F27 graphics.
**Work packages**
- UI: paper mat; frontend: crop/size controls; media: tiled decoder/encoder spike; data: still graph and metadata policy.
- QA: all EXIF orientations, huge pixels, alpha, corrupt headers and provider interruptions.
**Acceptance and verification**
- Export dimensions and rotated corner fixtures match exactly; source hashes remain unchanged through ten edits/reopens.
- API 29/36 tests verify decode bounds, cancellation, process death and destination cleanup refusal.
- On-device compare sampled preview with independently decoded still output, including alpha and metadata policy.
**Risks and decisions**
- Select supported still formats and color limits before promising JPEG/PNG/WebP support; HDR photos remain unsupported by default.

## F46 - Manual photo cutout and repair

**Baseline and scope**
- Matrix: Planned, manual candidates only; no photo pipeline or evidence.
- Phase: explicitly unscheduled beyond M5; model-based removal/inpainting remains excluded.
- Outcome: users paint an explicit mask or clone from a chosen source area, with reversible edits.
**Entry and original workflow**
- Enter Photo > Hand tools after F45 exists; Corto "tracing paper" overlays the mask as a sun hatch.
- Choose manual brush/erase or clone stamp; pick a source point before painting destination pixels.
- Adjust feather/radius, zoom and compare; all changes remain a separate edit layer.
- Review replacement background and edge halos, then commit the manual layer.
- Do not offer subject selection, content-aware fill or reconstructed missing objects.
**State and recovery**
- States: no mask, brushing, pending stroke, accepted layer, rendering, interrupted and failed.
- Cancel stroke discards that unacknowledged stroke; cancel session restores the previous accepted layer.
- Checkpoint accepted strokes atomically; process death cannot leave half a stroke acknowledged.
- Missing clone source or changed source fingerprint disables repair until explicitly reconciled.
**Views and local contracts**
- Views include brush controls, source-point action, undo, mask list and numeric alternatives to gestures.
- TalkBack supports named mask operations/coordinates; provide non-precision alternatives and document freehand limits honestly.
- Proposed `ManualMask` stores bounded vector strokes in source coordinates with tool/version identifiers.
- `CloneStroke` records source anchor, destination path, radius, opacity and feather; no semantic region data.
- Engine composites deterministic masks/clone samples using bounded tiles and consistent edge sampling.
- Export uses the same mask geometry; do not write directly into original bitmap/media.
- Migration preserves stroke versions; unknown brushes remain read-only rather than rasterized silently.
**Security and dependencies**
- User-supplied backgrounds require rights/grants; private masks are not biometric identity data.
- Core: F45 still graph, F64 persistence, F68 grants; optional F12 shared manual mask math, not a dependency back-edge.
**Work packages**
- UI: tracing-paper review; frontend: tools and alternate controls; media: tiled mask/clone engine; data: stroke checkpoints.
- QA: edge seams, rotated sources, cancelled strokes, huge images and deterministic repeated renders.
**Acceptance and verification**
- Known clone fixtures sample the chosen source exactly within declared interpolation tolerance.
- Ten kill/reopen cycles preserve every acknowledged stroke and never expose model/download actions.
- Independent output decoding confirms alpha/feather geometry and unchanged source hashes on API 29/36.
**Risks and decisions**
- Accessibility of freehand tools and stroke-file growth need explicit limits; decide lossless simplification policy before approval.

## F47 - Manual reversible portrait retouching

**Baseline and scope**
- Matrix: Planned, manual candidates only; no retouching or biometric storage exists.
- Phase: explicitly unscheduled beyond M5; face detection, learned reshaping and identity analysis remain excluded.
- Outcome: make user-directed local adjustments without judging or identifying a face.
**Entry and original workflow**
- Enter Photo > Local adjustments; Corto "care patches" are user-drawn named regions, not detected facial landmarks.
- Paint a region manually, choose exposure/color/softening strength, and compare the unmodified source.
- For any deterministic warp proposal, place control points manually and inspect a visible deformation grid.
- Rename, reorder, disable or delete each patch; commit only after reviewing the whole image.
- Avoid attractiveness scores, identity presets and automatic facial-feature labels.
**State and recovery**
- States: no region, selecting, adjusting, accepted, unsupported and interrupted.
- Cancel discards only pending patch edits; accepted patches and original media remain.
- Process death restores accepted regions/strengths; unfinished preview tiles are disposable.
- Missing source or unsupported warp algorithm shows a recoverable limitation, not a different result.
**Views and local contracts**
- Views provide a patch list, labeled strength fields, reset/compare and coordinate-based region editing.
- TalkBack names user patches and adjustment values; never infer gender, skin category or facial feature.
- Proposed `LocalAdjustmentPatch` contains manual mask, bounded adjustment values and algorithmVersion.
- Optional manual grid warp is a separate capability decision with explicit sampling/bounds rules.
- Engine uses deterministic local filters, alpha masks and source-coordinate transforms only.
- Snapshot nodes for durable output; clear derived previews after parameter/source changes.
- Schema migration retains masks/parameters and unsupported original nodes without inferred landmarks.
**Security and dependencies**
- No embeddings, faceprints, identity profiles, camera enrollment or uploads; minimize sensitive metadata.
- Core: F45 photo graph, F64 persistence, F68 grants; optional F46 manual region tooling.
**Work packages**
- UI: non-judgmental care patches; frontend: region list/compare; media: bounded local filters; data: patch serialization.
- QA: skin-tone-diverse rights-cleared fixtures, mask seams, extreme values and identical rerenders.
**Acceptance and verification**
- Bypass reproduces source pixels within declared color conversion limits; adjustments affect only the explicit mask.
- No face model or inferred identity is present in dependencies/storage; ten kill/cancel cycles preserve accepted regions.
- On-device/export comparisons verify patch ordering, output dimensions and unchanged original hashes.
**Risks and decisions**
- Distortion and harmful beauty claims require copy review; decide whether manual warping is worth a separate proposal at all.

## F48 - Excluded restoration and generative enhancement

**Baseline and decision**
- Matrix: Excluded; restoration, generative enhancement, colorization and relighting have no tools/models/evidence.
- Phase: excluded; no postponed restoration pipeline is proposed.
- Outcome: prevent invented image detail or lighting from being presented as recovered fact.
**Entry and original boundary workflow**
- A restore request receives Corto "adjust, do not invent" guidance beside the unchanged source.
- Offer ordinary exposure/contrast/saturation controls under their approved scope, not "restoration".
- Manual resize/crop remains visibly distinct from recovering missing detail.
- Explain that brightening shadows cannot reconstruct unavailable information.
- Do not show generative before/after cards, enhancement queues or model requirements.
**State and recovery**
- Boundary explanation is stateless; entering a permitted adjustment retains its own draft semantics.
- Cancel preserves the original and prior edits; a poor source is never treated as a failed model download.
- Process death restores only acknowledged deterministic adjustments.
- Unsupported restoration nodes remain visible as unsupported, not silently replaced by contrast presets.
**Views and contract constraints**
- Use accessible side-by-side limitation text and a clearly named manual-adjustment alternative.
- Avoid "HD restored", "true color" or "relit" badges for simple filters.
- No restoration node, hallucination-control slider, generative cache or model metadata is introduced.
- Existing deterministic nodes must describe actual pixel transforms accurately.
- Preserve source color metadata; do not use this boundary to silently accept HDR conversion.
- Migrations preserve unsupported records byte-exactly where possible and block false export success.
- No automatic source-quality score or semantic reconstruction analysis.
**Rights and permitted subset**
- Imported restored media is an ordinary external source with user-supplied provenance; Corto makes no authenticity claim.
- No inference SDK, model asset, download or external restoration service.
- Core alternatives: F19 basic color and F45 separately proposed still editing; no feature depends on F48.
**Review packages**
- UI: truthful copy; frontend: safe routing; media: unsupported-node rejection; data: preservation/error states.
- QA: ensure all "restore/enhance/relight" commands stop at the boundary rather than creating hidden jobs.
**Acceptance and device checks**
- Export fixtures contain only declared deterministic adjustments and no invented detail processing.
- Airplane mode has no download prompt; unsupported imported nodes prevent a misleading complete result.
- Source hashes and prior accepted edits survive cancellation/reopen on API 29/36.
**Risks and open decision**
- Marketing ambiguity is the primary risk; define manual-adjustment naming without reopening the excluded capability.

## F49 - Excluded generative image editing

**Baseline and decision**
- Matrix: Excluded; fill/expansion/replacement/stylization has no generator, service or evidence.
- Phase: excluded from all phases, not queued for later scheduling.
- Outcome: prevent prompts, masks or background tools from becoming covert generation entry points.
**Entry and original boundary workflow**
- Prompt-based fill requests receive Corto "place what you own" guidance.
- Offer explicit canvas resizing with a solid background or a user-selected image under F05/F45 scope.
- Manual clone/cutout remains a separately proposed deterministic workflow, never "smart fill".
- Empty canvas area stays visibly empty/solid until the user supplies content.
- No prompt box, seed, generate/retry button or credits indicator is proposed.
**State and recovery**
- Explanation dismissal changes nothing; permitted source pickers follow existing cancellation recovery.
- Missing replacement media stays missing; do not fabricate an image.
- Process death cannot resume a generation job because none may exist.
- Preserve unsupported generative-node metadata without executing it or silently flattening it.
**Views and contract constraints**
- Show a Corto canvas boundary diagram that labels original pixels and explicitly supplied background.
- Provide accessible dimension fields and background choices, not a masked-generation gesture.
- No prompt/seed/model/provider fields or generation history schema.
- Deterministic canvas operations store dimensions, placement and explicit color/source only.
- Imported generated media can be treated as an ordinary file without claiming Corto created or verified it.
- Render validation rejects unknown generative nodes before destination approval.
- Migrations cannot substitute a solid fill while claiming complete fidelity to an unsupported project.
**Security and permitted subset**
- No model downloads, inference SDKs, network services, accounts or payment paths.
- Users retain responsibility for rights/provenance of supplied replacement images; do not guarantee ownership.
- Core alternatives: F05 canvas, F45 still proposal, F68 import; optional F46 manual tools.
**Review packages**
- UI: canvas/provenance labels; frontend: boundary routing; media: graph validator; data: preserve unsupported data.
- QA: malicious template containing prompts/URLs cannot execute or fetch anything.
**Acceptance and device checks**
- Installed assets/dependencies contain no generator or model loader; command requests do not create background work.
- Offline resize/background export changes only declared pixels and preserves original hashes.
- Unsupported project import explains the unrenderable node and never returns a false successful full export.
**Risks and open decision**
- "Magic expand" language would violate scope even for solid fill; review naming and unsupported-import UX.

## F50 - Manual layouts, covers and graphics

**Baseline and scope**
- Matrix: Planned; no design workflow or templates exist.
- Phase: unscheduled beyond M5; manual video text does not approve product-graphics tooling.
- Outcome: assemble an original cover/collage from explicitly supplied photos, shapes and text.
**Entry and original workflow**
- Enter New > Layout; Corto "paper tiles" exposes numbered replaceable cells with visible gutters.
- Choose blank dimensions or an original built-in grid; import media into each cell.
- Adjust crop, spacing, solid background and manual text; inspect a small-size cover preview.
- Select a cover role or standalone still; review dimensions, alpha and metadata before saving.
- Retain editable layout independently of its flattened output.
**State and recovery**
- States: blank, missing cell, editing, rendering, saved, interrupted and unsupported.
- Cancel replacement retains the previous cell; cancelled output preserves the editable layout.
- Death restores acknowledged cell assignments; stale thumbnails never substitute for missing originals.
- Invalid fonts, dimensions or unreadable sources produce per-cell errors and block inaccurate output.
**Views and local contracts**
- Views combine a cell list and canvas; numbered cells are navigable without drag-and-drop.
- TalkBack names cell order/source/crop; controls reflow at 200% text and avoid color-only missing states.
- Proposed `LayoutDocument` stores canvas, ordered cells, source references, text nodes and versioned grid geometry.
- Engine clips each source to its explicit cell, preserving aspect/crop and documented alpha math.
- Image output uses F45's separately qualified encoder; video-cover association stores a reference, not a media rewrite.
- Durable output snapshots all dependencies; incomplete output is never a valid saved cover.
- Migrate layout documents independently of existing video projects, preserving unknown node versions.
**Security and dependencies**
- Use original or redistributable grids; no commercial template copying or implied rights to user images/fonts.
- Core: F45 still renderer, F64 persistence, F68 grants; optional F25 text, F27 graphics, F52 reusable layouts.
**Work packages**
- UI: paper tiles and small-size review; frontend: accessible cell editing; media: layout compositor; data: layout schema.
- QA: mixed aspect ratios, missing cells, RTL text, transparency and invalid grid bounds.
**Acceptance and verification**
- Pixel-reference outputs match declared gutters/cell rectangles; replacement never changes neighboring assignments.
- Ten kill/reopen cycles preserve acknowledged cell state and unchanged originals.
- On-device verify thumbnail legibility; independently decode output for dimensions, text clipping and metadata policy.
**Risks and decisions**
- Decide maximum cells/pixels and font scope before approval; layout tooling must not become an unbounded page editor.

## F51 - Manual still-image slideshows

**Baseline and scope**
- Matrix: Planned; no still/slideshow workflow or evidence.
- Phase: unscheduled beyond M5; M2 sequences and M4 transitions do not automatically include slideshow authoring.
- Outcome: arrange chosen stills into a timed video with intentional pan/zoom and licensed user audio.
**Entry and original workflow**
- Enter New > Slideshow; Corto "postcard rail" gives each still a visible duration tab.
- Add/reorder pictures, set explicit durations and choose static or manually positioned start/end crops.
- Preview a cover selection and permitted transition handles; music placement remains user-controlled.
- Review total duration and missing-source warnings, then approve a rendered video profile.
- Do not claim automatic story selection, beat synchronization or generated motion.
**State and recovery**
- States: no stills, assembling, ready, unsupported motion, rendering and interrupted.
- Cancel import retains previous cards; cancel export leaves the accepted sequence.
- Death restores card order/durations/control rectangles and marks jobs interrupted.
- Decode or grant errors identify a card; output cannot silently omit it.
**Views and local contracts**
- Views provide reorder buttons and numeric duration/start/end crop fields alongside gestures.
- TalkBack announces card ordinal, duration, motion and cover selection; reduced motion uses static UI previews.
- Proposed `StillClip` maps a source image to timeline durationUs and explicit pan/zoom endpoints.
- Engine evaluates deterministic transforms per output timestamp; easing must be named and versioned.
- Frame scheduling uses integer timebase with rational frame rate; no cumulative floating-point duration drift.
- Reuse qualified render/export job contracts, not current sample-copy for a synthetic sequence.
- Migrate source graph with typed still clips; preserve unsupported motion nodes read-only.
**Security and dependencies**
- All pictures/music require grants and rights; no remote music/stock fetching or analysis.
- Core: F01 sequence, F04 transforms, F45 still decoding, F64 storage, F70 rendering; optional F08 dissolve, F35 music, F39 markers.
**Work packages**
- UI: postcard rail; frontend: duration/cover controls; media: still frame generator; data: still-clip migration.
- QA: long shows, fractional frame durations, portrait EXIF, repeated stills and missing grants.
**Acceptance and verification**
- A ten-card fixture exports every card in order; duration and transition boundaries match within one output frame.
- Independent decoding verifies start/end crops and <=50 ms audio placement; ten kill cycles preserve edits.
- On-device preview/export comparison must pass declared reference profiles before exposing output.
**Risks and decisions**
- Decide initial maximum still count and supported motion subset; thermal limits may narrow profiles, never silently drop cards.

## F52 - Versioned local editable templates

**Baseline and scope**
- Matrix: Planned; no template schema or assets.
- Phase: unscheduled beyond M5; no template marketplace or automatic assembly is approved.
- Outcome: reuse an explicit original edit recipe while retaining control of every replacement.
**Entry and original workflow**
- Enter Save recipe or Import recipe; Corto "slot passport" lists each required source and duration constraint.
- Inspect provenance/version/capabilities before accepting; replace each slot with a granted local source.
- Review timing/crop/effect changes and missing requirements in an expanded edit graph.
- Apply as a new project or explicit reversible insertion, never overwrite the existing project implicitly.
- Optional marker alignment uses only accepted manual/classical F39 markers after separate approval.
**State and recovery**
- States: inspecting, unsupported, missing slots, ready, applying and interrupted.
- Cancel leaves the original graph unchanged; partially replaced recipes remain draft instances only.
- Death restores accepted replacements; applying commits atomically or not at all.
- Missing algorithms/fonts/assets block faithful rendering with per-slot explanations.
**Views and local contracts**
- Views show slot list, capability checklist, timing summary and expand-to-edit action.
- TalkBack identifies required/optional slots and exact replacement errors; no thumbnail-only requirements.
- Proposed `TemplateManifest` has schemaVersion, recipe ID, capabilities, slots, graph, provenance and license records.
- `TemplateInstance` stores replacements and explicit source-to-slot time mappings separately from the immutable recipe.
- Validation bounds nesting, nodes, durations and references; there is no executable script or URL evaluator.
- Export uses normal graph validation; unsupported recipes cannot fall back to a misleading flattened preview.
- Unknown versions are retained unopened; migrations preserve original archive/manifest and never rewrite on inspection.
**Security and dependencies**
- No arbitrary code, remote fetch, path traversal, model node or unresolved redistributable asset.
- Core: F01 graph commands, F64 transactions, F68 grants, F70 renderer; optional F08/F19/F25/F35/F39 supported nodes.
**Work packages**
- UI: slot passport; frontend: replacement review; media: capability validation; data: schema/instance transaction and license manifest.
- QA: recursive/oversized/malicious manifests, unknown versions and interrupted application.
**Acceptance and verification**
- Same manifest/replacements/version produces identical graph; missing slots never become silent black frames.
- Ten kill cycles during apply preserve either prior graph or fully acknowledged new instance.
- On-device/export fixtures verify timing/crops and all embedded license notices without network access.
**Risks and decisions**
- Define initial node whitelist and template distribution rights; content hashes cannot establish legal ownership.

## F53 - Local template exchange, not a moderated feed

**Baseline and scope**
- Matrix: Planned; no discovery feed, publishing, service or moderation.
- Phase: outside current roadmap; only a safe local import/export subset is proposed, unscheduled beyond M5.
- Outcome: exchange explicit recipe files without suggesting a social or moderated service exists.
**Entry and original workflow**
- Enter Recipe files > Inspect file; Corto "sealed envelope" shows local origin and unverified publisher status.
- Read capabilities/license summary, inspect assets, map missing sources and accept into a new local instance.
- Export a recipe file only after choosing whether authorized assets may be included.
- Sharing hands a completed file to Android's chooser; it is not publication or moderation approval.
- Do not add a feed tab, upload, trending rank, remote search or account.
**State and recovery**
- States: unopened, inspecting, rejected, missing assets, accepted, packaging and interrupted.
- Cancel inspection leaves no imported project; packaging cancellation removes only owned partial files.
- Death marks packaging interrupted and preserves accepted local recipes.
- Corrupt archives and unknown versions remain available for byte-exact recovery, never auto-repaired silently.
**Views and local contracts**
- Views distinguish local file name, claimed author and verified technical checks; never show a trust checkmark for a hash alone.
- TalkBack announces unverified provenance and missing-license warnings before acceptance.
- Proposed `RecipeExchangeManifest` wraps F52 data, hashes, byte sizes and rights statements.
- Bounded archive reader rejects traversal, symlinks, bombs, duplicate names, scripts and external URLs.
- Import stages private files, validates everything, then commits references atomically.
- No moderation state, user identity, service endpoint or remote reporting contract is implemented.
- Version upgrades preserve the original package and are explicit user actions.
**Security and dependencies**
- Threat review covers hostile local files and accidental private-media inclusion; sanitize exported URI/path metadata.
- Core: F52 schema, F64 storage, F68 access; optional F73 local chooser; no dependency on F66/F67.
**Work packages**
- UI: sealed-envelope trust review; frontend: inspection/pack options; media: capability checks; data: bounded package transaction.
- QA: malicious archives, copyrighted/unlicensed placeholders, URI leakage, cancellation and kill recovery.
**Acceptance and verification**
- Local round trip retains graph/timing/license data; unknown capabilities block rendering and no file fetch occurs.
- API 29/36 offline tests confirm zero network/account paths and no "moderated" or "published" success claim.
- Independent export verification checks only explicitly included assets; source media is never deleted.
**Risks and decisions**
- Moderation, takedown, abuse reports and publisher identity require a separate unapproved service decision; no such service is assumed.

## F54 - Rights-cleared local content packs

**Baseline and scope**
- Matrix: Planned; no stock library/assets exist beyond supplied app branding.
- Phase: unscheduled beyond M5; the mascot's UI presence does not authorize an in-video stock pack.
- Outcome: search already installed or user-imported assets with visible usage terms.
**Entry and original workflow**
- Enter Local packs; Corto "license luggage tags" attach provenance and export rights to each asset card.
- Inspect a pack manifest offline; accept only technically valid, rights-documented assets.
- Filter locally by type/tag/license, audition/preview, then insert an explicit asset reference.
- Missing rights show "cannot include" rather than a premium lock.
- Export review lists required attributions and any asset that blocks distribution.
**State and recovery**
- States: empty, indexing, available, missing files, unverified rights, importing and interrupted.
- Cancel import discards staged assets; installed packs remain unchanged.
- Death restores the last complete pack index; rebuild derived search data without changing originals.
- License failures do not silently assign a default permissive license.
**Views and local contracts**
- Views offer searchable lists, text rights summaries, full offline notices and insertion confirmation.
- TalkBack distinguishes preview-only/reusable/unknown rights; thumbnails never carry the only license signal.
- Proposed `ContentPackManifest` contains asset IDs/hashes/types, origin, license text, attribution and permitted use.
- Local index is rebuildable metadata, not a Room rewrite; maintain AtomicFile manifest transactions.
- Engine validates media dimensions/duration/codec before insertion; preview support is not proof of export support.
- Packaging must retain notices and content provenance across project/archive migration.
- Unknown license/schema remains blocked/preserved; deletion checks projects before removing managed assets.
**Security and dependencies**
- No scraping, download catalog or branded third-party assets without rights; artwork distribution clearance remains open.
- Core: F64 storage, F68 import, consumer graph validation; optional F27 graphics, F35 music, F52 recipes.
**Work packages**
- UI: luggage tags; frontend: search/rights review; media: validation; data: pack index, ownership and notices.
- QA: absent licenses, duplicate hashes, missing files, shared asset deletion and revoked grants.
**Acceptance and verification**
- Every insertable bundled asset has an offline rights record; unknowns block insertion/export per explicit policy.
- Local search remains usable offline with a declared bounded pack size and no hidden endpoint.
- On-device/export tests verify attribution handling, unchanged source hashes and safe pack removal.
**Risks and decisions**
- Decide which licenses permit redistribution/inclusion and whether initial packs are worth maintaining; no library is promised.

## F55 - Excluded script and idea assistance

**Baseline and decision**
- Matrix: Excluded; AI writing has no model/backend/evidence.
- Phase: excluded throughout, not a deferred assistant milestone.
- Outcome: preserve a manual writing space without generated authorship claims.
**Entry and original boundary workflow**
- "Write my script" requests receive Corto "start with your own words" guidance.
- Offer a blank manual text/title field, not prompts or suggested continuations.
- User can paste authorized text and edit it locally.
- No brainstorm, rewrite, summarization, tone or completion action is proposed.
- Empty states use original static instructional copy, not generated story ideas.
**State and recovery**
- Boundary dismissal has no effect; manual drafts follow accepted-text recovery.
- Cancel text entry preserves the previous accepted text.
- Process death cannot resume a writing task or receive a delayed generated response.
- Unsupported assistant metadata is not executed during project reopen.
**Views and contract constraints**
- Views distinguish instructional placeholder from actual project text.
- TalkBack labels an empty user-authored field without reading a fake suggested result.
- No prompt, response, model, token budget or conversation schema.
- Manual text stores exact characters, style and timing under F25/F28.
- Imported text remains untrusted data; no commands or URLs are executed.
- Migration preserves unknown records and exposes unsupported nodes.
- Never infer author consent or license from pasted content.
**Security and permitted subset**
- No inference dependency, service, network permission, account or telemetry prompt capture.
- Do not send project names, captions or private notes to an external system.
- Core alternatives: F25 manual titles, F28 manual captions; optional F34 manual teleprompter.
**Review packages**
- UI: manual empty state; frontend: safe text routing; media: no generated node; data: plain-text validation.
- QA: inspect commands/dependencies for writer/completion endpoints and model assets.
**Acceptance and device checks**
- Blank/pasted text workflows work offline; typing never queues generation.
- Ten cancel/reopen cycles preserve accepted user text and no generated text is inserted.
- Rendered text, when its renderer exists, matches the user's accepted characters.
**Risks and open decision**
- "Inspiration" labels may imply generated assistance; keep optional static examples clearly educational and rights-cleared.

## F56 - Excluded script-to-video assembly

**Baseline and decision**
- Matrix: Excluded; no generation workflow, media library or evidence.
- Phase: excluded; no later automatic assembly plan.
- Outcome: avoid converting text into undisclosed footage/narration/edit decisions.
**Entry and original boundary workflow**
- A script-to-video request receives Corto "build your sequence" guidance.
- Offer ordinary manual clip import and user-controlled ordering under F01.
- Users may manually place their own text/music through separately approved tools.
- Do not search stock, synthesize narration or derive shots from script semantics.
- A blank timeline is not described as an automatically assembled draft.
**State and recovery**
- Boundary explanation creates no draft or job unless the user explicitly starts a normal project.
- Cancel import preserves current sequence; missing sources remain errors.
- Process death restores accepted manual edits only.
- No partial generated assembly or delayed result can appear.
**Views and contract constraints**
- Views show manual sequence steps with clear actions, not a generate-story wizard.
- TalkBack identifies all clips as user-selected and editable.
- No script-to-shot mapping, generated-scene or synthesis contract.
- Sequence graph uses explicit source IDs and commands only.
- Text does not execute media search or instantiate a template automatically.
- Imported unsupported generated nodes remain preserved and unrenderable.
- Migration cannot flatten missing generated content into claimed complete video.
**Security and permitted subset**
- No stock acquisition, voice models, service calls or implicit media rights.
- User-supplied media still requires grants and usage authorization.
- Core alternatives: F01 manual sequence, F25 user text, F35 supplied audio, F68 import.
**Review packages**
- UI: manual assembly guide; frontend: safe navigation; media: reject generated nodes; data: explicit command provenance.
- QA: ensure pasted scripts cannot launch jobs, downloads or media retrieval.
**Acceptance and device checks**
- Every output clip maps to a user-selected source and accepted manual command.
- Offline sequence/cancel/recovery tests show no hidden generated stage.
- Export validation blocks unresolved nodes and retains original media hashes.
**Risks and open decision**
- Template autofill must not become semantic script assembly; keep F52 slot replacement explicit if separately approved.

## F57 - Excluded text-to-image generation

**Baseline and decision**
- Matrix: Excluded; no model, generator or evidence.
- Phase: excluded, with no deferred model-selection or device-capacity work.
- Outcome: keep image import distinct from creating images from prompts.
**Entry and original boundary workflow**
- Generation requests receive Corto "bring an image" guidance.
- Offer a local document picker for a user-supplied authorized image under F45/F68 proposals.
- The app may inspect file format, not claim provenance/authenticity from visual contents.
- No prompt, negative prompt, seed or generated preview appears.
- No "download generator" route or credits counter is proposed.
**State and recovery**
- Boundary is stateless; the permitted picker can cancel without edits.
- Failed import identifies file/grant/format failure, never synthesis failure.
- Death restores ordinary picker context only.
- Unsupported generator records are preserved without inference.
**Views and contract constraints**
- Views label the action Import image, not Create with text.
- TalkBack exposes source name and import status, not invented prompt descriptions.
- No prompt history, seed/model ID or generation-parameter schema.
- Imported files become ordinary explicit source references.
- Validate file size/dimensions before decoding; no remote URL import.
- Migration must not execute a stored prompt or fetch a missing output.
- An unrenderable generated node blocks full-fidelity export honestly.
**Security and permitted subset**
- No model assets, inference libraries, generation API or account.
- External generated files carry no automatic rights guarantee; users provide authorization.
- Core alternatives: F45 manual image editing and F68 import, both within their own approved scope.
**Review packages**
- UI: source-first copy; frontend: safe picker; media: bounded image validation; data: unsupported-node preservation.
- QA: scan manifest/dependencies and hostile prompt-like metadata handling.
**Acceptance and device checks**
- No app action transforms text into pixels through a generator.
- Offline import and cancelled/revoked-grant tests preserve draft/source state.
- Independently decoded permitted outputs contain only imported pixels and declared manual transforms.
**Risks and open decision**
- Third-party generated media may have disputed rights; do not imply app-side legal clearance or provenance certification.

## F58 - Excluded text/image-to-video generation

**Baseline and decision**
- Matrix: Excluded; no model, service, device limits or evidence.
- Phase: excluded; no future generation benchmark/deployment package.
- Outcome: distinguish manual motion/slideshow editing from fabricated video.
**Entry and original boundary workflow**
- Generate-video requests receive Corto "edit recorded moments" guidance.
- Offer ordinary video import or a separately proposed manual slideshow.
- Manual pan/zoom must be described as moving a still, not generating motion within it.
- No prompt duration, seed, generation queue or estimated compute time.
- No image animation service or model download.
**State and recovery**
- Explanation dismissal is side-effect-free.
- Permitted video import retains ordinary picker/grant/recovery states.
- Death restores accepted manual graph only; no generated result arrives later.
- Missing generated nodes remain visibly unsupported.
**Views and contract constraints**
- Views keep Import video and manual Slideshow distinct.
- TalkBack describes a still clip's explicit pan/zoom accurately.
- No generated-video node, seed/provider contract or inference-job type.
- Engine accepts supported supplied media and explicit deterministic transforms.
- Import validation does not infer a video's truthfulness or creation method.
- Migration preserves unsupported generator metadata without executing it.
- Export cannot replace an unsupported generated segment with a frozen frame silently.
**Security and permitted subset**
- No model/service/account/network/payment dependencies or uploaded source images.
- Imported footage requires grants and authorization independent of generation origin.
- Core alternatives: F68 video import; optional F51 manual slideshow after separate approval.
**Review packages**
- UI: distinction copy; frontend: local routing; media: graph rejection; data: preserve unavailable segments.
- QA: ensure image selection/text entry cannot create generation work.
**Acceptance and device checks**
- No generation library, endpoint or model pack in installed dependency/assets inventory.
- Offline import/cancel/process-death tests never report synthetic video success.
- Export verification accounts for every source segment and rejects unavailable nodes.
**Risks and open decision**
- "Animate photo" can imply generation; reserve accurate manual-pan wording for any approved slideshow subset.

## F59 - Excluded automatic highlight selection

**Baseline and decision**
- Matrix: Excluded; no scene/speech highlight analysis or evidence.
- Phase: excluded; deterministic scene-boundary F63 is a separate unscheduled candidate, not permission for highlights.
- Outcome: keep editorial selection under user control.
**Entry and original boundary workflow**
- "Find best moments" receives Corto "mark your moments" guidance.
- Offer manual range selection/trim without ranking scenes or listening for speech meaning.
- Users may label explicit manual markers; no importance score or suggested highlight reel.
- Do not reframe toward detected subjects or choose clips from semantic content.
- No background analysis begins when a long video is imported.
**State and recovery**
- Boundary display has no analysis state.
- Manual marks remain pending until acknowledged through their ordinary edit contract.
- Death restores accepted marks, not guessed selections.
- Unavailable source errors do not trigger alternative semantic analysis.
**Views and contract constraints**
- Views expose manual in/out range controls and clear source duration.
- TalkBack announces user-defined bounds, not "best scene".
- No importance score, transcript embedding, subject rank or highlight model.
- Manual range commands store explicit microsecond bounds only.
- F63 boundary candidates, if ever approved, cannot auto-select meaningful scenes.
- Unsupported imported highlight instructions remain inert and visible.
- Migration never invents cut choices for missing highlight metadata.
**Security and permitted subset**
- No speech recognition, semantic analysis, face profiles, models or uploads.
- Source rights and URI grants remain ordinary import requirements.
- Core alternatives: F01 manual cuts, F03 manual scrub; optional F63 boundary markers only under its own proposal.
**Review packages**
- UI: manual marking copy; frontend: range navigation; media: no ranking pipeline; data: explicit marks.
- QA: long-source import must not spawn highlight/semantic work.
**Acceptance and device checks**
- Every selected cut is traceable to an explicit user command.
- Offline/recovery tests preserve accepted ranges without automatic selection after reopen.
- Independently inspect exports against accepted manual/effective bounds, not subjective "quality" scores.
**Risks and open decision**
- "Smart scenes" terminology could blur the boundary; distinguish technical shot boundaries from editorial highlights.

## F60 - Excluded AI avatars

**Baseline and decision**
- Matrix: Excluded; no avatar model, service, consent system or evidence.
- Phase: excluded, not a later character-generation proposal.
- Outcome: prevent supplied Corto branding from implying an animated synthetic presenter.
**Entry and original boundary workflow**
- Avatar-presenter requests receive Corto "use your own footage" guidance.
- Offer authorized recorded video or ordinary static graphics under approved consumer tools.
- The supplied mascot remains UI branding unless a separate rights-cleared manual sticker workflow is approved.
- No talking portrait, synthetic gestures, lip movement or identity enrollment.
- No avatar catalog, consent badge or rendering queue is proposed.
**State and recovery**
- Explanation is stateless; permitted imports have ordinary cancellation/error handling.
- Process death restores only accepted real sources/graphics.
- No avatar generation task or cached synthetic presenter can resume.
- Unsupported avatar nodes remain inert and block faithful export.
**Views and contract constraints**
- Views distinguish app mascot decoration from project content.
- TalkBack describes a static graphic accurately, not as a speaker.
- No identity profile, avatar rig/model or voice-to-mouth contract.
- Ordinary graphics retain explicit source and transform nodes only.
- Do not collect face scans, enrollment clips or biometric consent data.
- Migration preserves unsupported node records and reports unavailable content.
- Never silently replace a synthetic presenter with the UI mascot.
**Security and permitted subset**
- No inference SDK, remote avatar service, voice synthesis or account.
- Imported people/graphics need appropriate rights; app branding clearance is still open.
- Core alternatives: F68 recorded video import; optional F27 manual graphics after its own approval.
**Review packages**
- UI: branding/content distinction; frontend: safe routing; media: reject avatar nodes; data: no identity storage.
- QA: audit resources/jobs/dependencies for presenter generation and enrollment paths.
**Acceptance and device checks**
- No face/voice data collection occurs from an avatar request.
- Offline import/cancel/recovery preserves ordinary media with no synthetic output claim.
- Export contains only declared user sources and approved manual graphic operations.
**Risks and open decision**
- Mascot marketing may suggest a presenter capability; explicitly separate decorative branding and editable project media.

## F61 - Excluded translation, dubbing and lip sync

**Baseline and decision**
- Matrix: Excluded; no translation/dubbing/alignment/lip-sync models or service.
- Phase: excluded; manual subtitle language entry does not authorize automatic translation.
- Outcome: keep user-authored languages and real audio distinct from synthesized localization.
**Entry and original boundary workflow**
- Translate/dub requests receive Corto "bring your translation" guidance.
- Offer manual caption text import/editing in the user's chosen language under F28/F33.
- An authorized externally recorded alternate track may be manually placed under F35.
- No automatic translation, spoken replacement, forced alignment or mouth modification.
- No language detection or downloadable translator.
**State and recovery**
- Explanation creates no language-processing job.
- Cancelled caption/audio import preserves previous accepted content.
- Death restores manual caption timing and supplied audio placement only.
- Missing alternate audio stays unavailable, not synthesized.
**Views and contract constraints**
- Views label language as user-declared and show manual timing controls.
- TalkBack supports RTL/Unicode without claiming linguistic correctness.
- No translation provider, source-target inference, voice ID or lip-sync node.
- Captions store exact user text/timing; audio stores explicit supplied source mapping.
- Import treats markup as data and bounds line/character counts.
- Unknown dubbing/lip nodes remain preserved but unsupported.
- Migration cannot auto-generate a translated text or audio substitute.
**Security and permitted subset**
- No models, service, voice cloning, biometric processing or account.
- User-provided translations/recordings require rights and editorial review outside app guarantees.
- Core alternatives: F28 manual captions, F33 subtitle files, F35 supplied audio; no dependency back to F61.
**Review packages**
- UI: manual-language copy; frontend: Unicode/manual controls; media: unsupported node checks; data: language metadata.
- QA: verify language changes never trigger translation, downloads or audio generation.
**Acceptance and device checks**
- Exported captions equal accepted user/imported text and timing.
- Offline RTL/cancel/kill tests preserve manual edits without hidden language services.
- Audio verification shows no generated speech or mouth-modified frames.
**Risks and open decision**
- Manual translated captions may be inaccurate; communicate user authorship without evaluating language meaning.

## F62 - Excluded generative video restyling and extension

**Baseline and decision**
- Matrix: Excluded; no generator, service or temporal-coherence evidence.
- Phase: excluded, with no future generative-effect scheduling.
- Outcome: avoid presenting ordinary effects/loops as generated new footage.
**Entry and original boundary workflow**
- Restyle/extend requests receive Corto "change the edit, not invent footage" guidance.
- Offer only approved deterministic color/effect controls or explicit manual clip duplication.
- A duplicate/loop is labeled repeated source, not a continuation of events.
- No style prompt, reference-image generation or outpainting.
- No generation queue, model readiness or provider retry state.
**State and recovery**
- Boundary is side-effect-free.
- Permitted manual effect drafts retain their normal cancel/recovery rules.
- Death cannot resume temporal generation or fetch a result.
- Unsupported generative segments remain visible errors.
**Views and contract constraints**
- Views distinguish effect names and repeated-clip badges from invented motion.
- TalkBack announces duplicate source ranges honestly.
- No generative extension node, prompt/seed or temporal model cache.
- Ordinary effect nodes declare actual deterministic transforms/version.
- Sequence duration changes require explicit manual commands.
- Migration preserves unknown nodes, never substitutes loops silently.
- Export preflight blocks any unresolved segment before fresh output selection.
**Security and permitted subset**
- No model assets, inference, service, source upload or payment.
- Supplied style references do not automatically grant rights or authorize generation.
- Core alternatives: F01 duplicate/reorder, F19 basic color; optional F21 deterministic effects under separate scope.
**Review packages**
- UI: honest effect/loop language; frontend: safe routing; media: graph rejection; data: duration/provenance checks.
- QA: import hostile templates with generation nodes and verify no execution.
**Acceptance and device checks**
- No installed dependency/job can synthesize new frames from prompts.
- Offline effects/duplicate workflows, when approved, preserve source hashes and explicit ranges.
- Independent output inspection matches accepted deterministic nodes; unsupported nodes never report success.
**Risks and open decision**
- "Extend" labels may imply new events; use explicit Repeat clip wording for permitted manual duplication.

## F63 - Deterministic scene-boundary organization

**Baseline and scope**
- Matrix: Planned, non-AI candidates only; no analyzer or edit history.
- Phase: explicitly unscheduled beyond M5; semantic highlights and learned scene selection remain excluded.
- Outcome: inspect technical shot-boundary candidates without surrendering editorial control.
**Entry and original workflow**
- Enter Organize > Boundary map; Corto "contact-sheet seams" separates source thumbnails with tentative sun dividers.
- Choose a range and sensitivity; explain histogram/frame-difference detection can mistake flashes for cuts.
- Analyze locally, audition each boundary and accept/move/reject markers.
- Name groups manually and review a proposed rough sequence before an explicit reversible command.
- Existing manual cuts remain pinned; analysis never overwrites them.
**State and recovery**
- States: ready, scanning, candidates, reviewed, applying, interrupted and unavailable.
- Cancel discards unaccepted candidates only; decoder failures keep accepted organization.
- Death marks analysis interrupted and restores accepted marker/group revisions.
- Source changes invalidate derived candidates and require user reconciliation, not silent reanalysis.
**Views and local contracts**
- Views combine contact sheet, timestamp list and keyboard/TalkBack accept/reject controls.
- Announce boundary reason as technical difference, not inferred narrative meaning or subject identity.
- Proposed `SceneBoundarySet` stores fingerprint, rangeUs, algorithmVersion, threshold and candidate deltas.
- Engine uses bounded low-resolution frame differences/histograms with deterministic sample schedules.
- Detect fades only if separately validated; do not claim semantic scenes from hard-cut metrics.
- Atomic command application checks base revision and preserves all manually pinned edits.
- Versioned marker/group schema retains user labels independently of analyzer revisions.
**Security and dependencies**
- Derived thumbnails stay private/deletable; no face/speech embeddings or network processing.
- Core: F03 timeline, F64 persistence, F68 grants; optional F01 rough-cut commands, F69 caches.
**Work packages**
- UI: contact-sheet seams; frontend: review list; media: deterministic analyzer; data: provenance/pinned-marker revisioning.
- QA: hard cuts, flashes, fades, black frames, rotated/VFR unsupported sources and process kills.
**Acceptance and verification**
- Synthetic hard cuts land within one declared analysis interval; flashes remain rejectable, never auto-applied.
- Repeat runs are deterministic; ten kill/cancel cycles retain accepted groups and manual edits.
- On-device verify bounds/memory; future decoded rough-cut output matches confirmed commands within one frame.
**Risks and decisions**
- Decide sampling interval and supported transition types; do not measure success through subjective highlight quality.

## F64 - Transactional drafts and durable recovery

The [M5 sharing slice](../architecture.md#m5-verified-completed-output-sharing-2026-11-04-bounded-f73)
adds job5/exact `.v4` and strict service-owned completed-output receipts.
Separate Atomic delivery1 preserves READY/CHOOSER_OPENED/UNAVAILABLE without
changing record21/content13/journal12 or automatically relaunching after death.

The [combined reference](../architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference)
adds record21/content13/exact `.v20` and full layered proof/history/removal.
Journal12/workspace4/job4 are unchanged; approval11 remains metadata-only/
offline-safe. Actual layered recreation/history is focused debug evidence,
not new process-death/ENOSPC/N5 qualification.

The [four-audio slice](../architecture.md#four-audio-reference-profile-2026-11-04-bounded-f35)
adds record20/content12/exact `.v19`, journal12/exact `.v11`, immutable slot0/1
music requests and full audio history/source accounting. Approval10/workspace4
bind all lanes while job4 is unchanged. Current focused raw/slot/history proof
does not replace older cold/ENOSPC/physical qualification.

The [PiP-first slice](../architecture.md#production-pip-first-video-overlay-2026-11-04-bounded-f02)
adds record19/content11/exact `.v18`, journal11/exact `.v10` and immutable
approval9. Pending URI/source work is durable before grant acquisition; raw
source handles survive real recreation and metadata re-probing. Whole-graph
receipts/history and all-source accounting are preserved; job4 is unchanged.

The [fixed-transition slice](../architecture.md#production-fixed-cross-dissolve-2026-11-04-bounded-f08)
advances to record18/content10 with exact `.v17` preservation, complete
transition-bearing history and receipt-first reviewed Add/Remove. Journal10/
job4 remain unchanged; approval8 is metadata-only/offline-safe. Focused
recreation/service checks do not replace older cold/ENOSPC/physical gates.

**Baseline and scope**
- Matrix: Partial; current validated schemas, autosave-before-acknowledgement, editor journal and service-owned export jobs exist.
- Phase: approved M1 reliability subset; M2+ extends graph persistence, not a Compose/Room rewrite.
- Outcome: reopen the last acknowledged edit and distinguish recoverable interrupted work from successful output.
**Entry and original workflow**
- Open project or return after interruption; Corto "draft receipt" shows last saved edit and separate job status.
- Edit valid trim fields; acknowledge only after sync/write verification.
- Invalid text remains visibly unaccepted; Back asks before discarding it.
- If journals are corrupt, offer retry or explicit recovery-copy/reset, never ordinary overwrite.
- Recovered export shows destination and interrupted status; review again and choose a fresh destination to retry.
**State and recovery**
- Keep draft, raw input, picker context, approval and job lifecycles distinct.
- AtomicFile backup restoration is normal recovery; unknown/corrupt originals stay protected.
- Process death must not turn QUEUED/RUNNING/CANCELLING into COMPLETE or resume partial output.
- Cancelled pickers do not lose acknowledged edits; reset preserves unique byte-exact recovery copies.
**Views and local contracts**
- Views show saved/unaccepted/interrupted labels in text, retry actions and exact recovery-file context.
- TalkBack announces save errors and distinct start/end labels; 200% text keeps recovery actions reachable.
- Grounding: `ProjectStore`, `ProjectJson`, `AtomicTextFile`, `EditorJournal`, `ExportJobStore`, `ExportJobs`.
- Project schema 4 atomically stores content/revision/history/cursor/selection and the last typed operation receipt. Content snapshots remain schema 3; explicit dispatch reads v1/v2/v3 and preserves `.v1`/`.v2`/`.v3` copies before changed saves. Editor/job journals keep separate lifecycle schemas.
- The [staged-M3 visual package](../architecture.md#staged-m3-visual-package-2026-11-02) advances edit records/content to schemas 5/4, preserving schema-4 originals as byte-exact `.v4` copies and retaining complete graph/history/source accounting. Legacy approval codecs stay explicit. Visual failed/stale save and relink review are part of that bounded package, not a new whole-F64 qualification.
- The [static-title subset](../architecture.md#staged-m3-static-manual-titles-2026-11-02) advances edit/content to schemas 6/5 and preserves exact `.v5` originals, title-bearing history and source references. Reviewed title Apply/Delete is atomic and revision/retry-safe; render approval3 binds fresh font/layout/raster proof. IME text/selection/composing recovery is separate from accepted content. This local debug verification does not repeat or close N5 release gates.
- The [bounded source/music subset](../architecture.md#staged-m3-source-sound-and-one-local-music-track-2026-11-02)
  advances edit/content to schemas 7/6 with exact `.v6` preservation, audio
  history and render approval4. Editor journal5 records launch-bound music
  request/revision, URI/flags and previous grant ownership before acquisition;
  null metadata remains a recoverable unfinished check. Its focused real
  force-stop evidence is separate from the frozen N5 ten-cycle qualification.
- The internal M2 renderer checkpoint extends editor/job journals to schemas 4/3 with protected legacy bytes, typed COPY/RENDER approvals and durable/live workspace/source pins. See [measured subset and remaining media failures](../architecture.md#m2-renderer-feasibility-2026-11-01-partial-not-full-qualification); it is not new full recovery/release qualification.
- The selected-segment package adds record8/content6 durable navigation
  without history insertion/redo pruning and exact `.v7` migration copies.
  Journal6 preserves raw Split proposals and stable operation/right IDs with
  exact `.v5` migration copies. Accepted retries reconcile before new native
  media access; save/journal-ack failures remain explicit. Its actual current
  verification is separate from historical N5 and music recovery totals.
- The bounded selected-speed package advances to record9/content7/journal7,
  preserving exact `.v8`/`.v6` copies, stable rate proposals and receipt-first
  retries. One actual HALF/Split/navigation/pending-NORMAL force-stop per API
  verifies exact bytes/history/selection and originals. Native cleanup
  acknowledges stop independently of an exhausted operating deadline;
  unacknowledged resources remain pinned. This is not ten-cycle, physical,
  full native-stability or N5 requalification.
- Future graph schemas require explicit decoders, identity/range validation and lossless original backup before changed save.
- Single-writer coordination and revision checks prevent stale UI/job snapshots overwriting newer accepted edits.
- Job commit ordering remains durable-before-start; output success requires verified media completion.
**Security and dependencies**
- Never write recovery into original media; preserve grants while any valid/uncertain project/recovery record references them.
- Core: none among feature consumers; F68 supplies access preflight but storage recovery remains usable without readable media.
**Work packages**
- UI: receipt/recovery hierarchy; frontend: retained raw input; media: immutable job snapshots; data: atomic writes/migrations.
- QA: real AtomicFile, denied writes, true disk-full, stale activity results, backup-only files and actual process kills.
**Acceptance and verification**
- Ten kill cycles retain exact last acknowledged model; extend current API evidence to physical reference devices.
- Every unsupported schema remains byte-identical after list/open/save attempts; no failed save announces success.
- The frozen N5 APKs passed guarded 4 MiB real ENOSPC and synthetic long-sync checks on API 29/36. Current schema-3 checks are recorded separately in architecture; complete physical/provider/global-storage qualification remains open.
**Risks and decisions**
- Approved command policy: monotonic revision checks under the write lock; at most 100 history entries and 8 MiB UTF-8 state; reject over-limit proposals without pruning, with explicit reset. No cross-file graph/history commit or unreviewed compaction.

## F65 - Project organization, relinking and archives

**Baseline and scope**
- Matrix: Partial; list/reopen, confirmed relink and metadata-only deletion exist; rename/duplicate/tags/search/archives do not.
- Phase: M1 N3 safety and optional N6 rename; M2 graph extension; advanced organization/archives unscheduled beyond M5.
- Outcome: find a draft, repair its references and remove only intended app metadata.
**Entry and original workflow**
- Enter Projects; Corto "source passport" separates project title, source availability and last saved time.
- Rename without changing source ID; reopen a draft or inspect per-file recovery failures.
- Relink missing media, compare duration/identity, confirm trim reconciliation, then persist before updating the view.
- Delete project metadata through a clear confirmation; show that source files remain.
- Future archive proposal stages a new portable copy with explicit authorized-media inclusion, never moves originals.
**State and recovery**
- States: listing, per-project failure, relink pending, replacement review, saving, deletion partial and interrupted.
- Cancel relink retains old source; changed duration displays explicit clamp/reset before acceptance.
- Death restores picker context and pending review without accepting stale replacements.
- Deletion failure reports remaining metadata; shared or uncertain grants are not released.
**Views and local contracts**
- Views show accessible project/source statuses and separate rename/delete/relink actions.
- TalkBack announces project and source names independently; long names wrap without hiding destructive actions.
- Grounding: `ProjectStore.list/delete/sourceUsage`, `ProjectMedia`, `EditProject.withSource`.
- Proposed rename command changes name/revision only; duplicate allocates a new project ID while sharing granted sources.
- Tags/folders are metadata, not filesystem paths; local search index is rebuildable and bounded.
- Portable archive contract must include manifest version, assets/hashes/licenses and unresolved reference list.
- Schema-4 migration preserves v1/v2/v3 copies; accounting/deletion visits current content, retained undo/redo source references and recovery copies. Listing does not rewrite legacy or unreadable projects.
**Security and dependencies**
- Archive readers reject traversal/bombs; no private URI/path leakage or presumed right to redistribute source media.
- Core: F64 atomic model and recovery; optional F68 relink access, F52/F53 recipe exchange infrastructure.
**Work packages**
- UI: source passport/destructive copy; frontend: rename/relink review; media: replacement probing; data: reference accounting.
- QA: shared grants, corrupt migration copies, same-URI regrant, stale picker results and partial deletion.
**Acceptance and verification**
- Rename changes no source identity; delete never changes source hashes; uncertain references retain grants.
- Current relink regressions remain passing; qualify real providers and true deletion refusal on physical devices.
- Future archive round trip restores graph exactly or reports missing assets before any export.
**Risks and decisions**
- Advanced archive ownership/size policy is unresolved; keep N6 optional and do not gate M1 on folders/search.

## F66 - DEFERRED optional encrypted backup decision

**Baseline and decision**
- Matrix: Planned; no cloud service or encryption design.
- Phase: DEFERRED decision/RFC only, outside M1-M5; no cloud/backend deployment is approved or assumed.
- Outcome now: preserve local editing and offer a separately proposed user-controlled local archive alternative.
**Entry and original decision workflow**
- No cloud toggle is shipped from this plan; evaluate a Corto "backup receipt" storyboard in the RFC only.
- Local-first alternative: export an explicit archive to a user-selected document provider after rights/capacity review.
- Explain that a third-party provider may be remote and its availability/privacy are not Corto guarantees.
- A future decision would require review of scope, operators, costs, privacy, cryptography and recovery before UI work.
- Do not collect accounts, endpoints, credentials or encryption passphrases while deciding.
**State and recovery questions**
- RFC must define pending/uploaded/verified/deleting/conflict states without treating transport success as recoverability.
- What proves a backup is restorable, and what happens after process death or partial transfer?
- How are cancellation, retry idempotency, retention expiry and provider failures distinguished?
- Local project editing must continue during any hypothetical outage; no mandatory backup gate.
**Proposed contract questions, not implementation**
- Specify hypothetical immutable snapshot ID, schema version, content hashes, revision parents and capability negotiation.
- What does `putSnapshot/getSnapshot/listRevisions/deleteSnapshot` acknowledge, and how is idempotency scoped?
- How are corrupted blobs, missing references and unknown schemas reported without overwriting local originals?
- Conflicts must preserve divergent local branches; last-write-wins cannot silently discard edits.
- Threat model: operator access, device theft, account takeover, malicious clients, metadata leakage and rollback attacks.
- Encryption questions: audited primitive/library, per-project keys, key wrapping, rotation, recovery and lost-key consequences.
- No invented "end-to-end encrypted" claim before independently reviewed design and restoration tests.
**Deletion and security feasibility**
- Define deletion across revisions, replicas, logs, retention and restored devices; distinguish request from verified erasure.
- Determine whether operator/legal constraints make claimed deletion impossible; document honest guarantees.
- Core RFC inputs: F64 revisions, F65 archive proposal, F68 grants; optional F67 review, never a cyclic prerequisite.
**Decision work packages**
- UI: receipt comprehension study; frontend: no production changes; media: archive completeness inventory.
- Data/security/privacy/legal/QA: threat model, conflict/deletion feasibility, cost ownership and offline restore test design.
**Decision acceptance**
- RFC records accept/reject/defer with named reviewers, unresolved threats and explicit roadmap amendment requirement.
- Local archive prototype, if separately authorized, passes offline restore/kill/corruption tests without network permission.
- Verify current app remains accountless/offline with no new manifest service, dependency or secret.
**Risks and open decision**
- Key loss, service funding, metadata exposure and unverifiable deletion can justify rejecting cloud entirely.

## F67 - DEFERRED workspace and collaboration decision

**Baseline and decision**
- Matrix: Planned; no collaboration service or evidence.
- Phase: DEFERRED RFC/decision only, outside M1-M5; no backend, account or network work is committed.
- Outcome now: local revision copies and explicit file handoff remain the only candidate alternative.
**Entry and original decision workflow**
- No workspace switcher ships; RFC storyboard uses a Corto "handoff ledger" showing who supplied each local revision.
- Local-first alternative proposes exporting a revision archive and importing a separate branch after inspection.
- Do not imply simultaneous editing, live presence, remote review or revocation of already exported files.
- Future service consideration requires a separate product/security/operator decision and roadmap change.
- No invitations, contact access, email capture or authentication scaffolding during planning.
**State and recovery questions**
- Define invitation/review/revocation/offline states and whether edits can proceed without a service.
- How are interrupted submissions, duplicate comments and stale revisions recovered idempotently?
- What survives removal of a collaborator, and how are cached/exported copies treated honestly?
- Cancellation must not discard local accepted work; conflict review must precede any merge.
**Proposed contract questions, not implementation**
- RFC specifies hypothetical workspace/revision/comment IDs, base revision, permissions and immutable audit events.
- What would `submitRevision(base)`, `requestReview`, `revokeAccess` and `deleteWorkspace` guarantee?
- Define conflicts at graph/source/reference level; no blind overwrite or unreviewed CRDT/merge assumption.
- Comments anchor to stable node IDs/time ranges and become explicitly stale after incompatible edits.
- Threat model: hostile collaborator, link leak, replay, privilege escalation, abusive comments and malicious media.
- Encryption questions: per-workspace keys, membership changes, key rotation and server visibility of comments/metadata.
- Original media rights and URI grants cannot transfer merely by sharing a project manifest.
**Deletion and revocation feasibility**
- Distinguish disabling future access from erasing downloaded/exported copies; never promise impossible recall.
- Assess retention, audit logs, abuse handling, minors/privacy and ownership after workspace deletion.
- Core RFC inputs: F64 stable revisions and F65 archives; optional F66 key/backup comparison, not a required cycle.
**Decision work packages**
- UI: handoff-ledger comprehension; frontend: no production feature; media: source/reference portability assessment.
- Data/security/legal/QA: permission matrix, conflict tests, deletion feasibility and operating responsibility review.
**Decision acceptance**
- Written decision includes explicit unresolved constraints, no assumed provider, budget or deployment date.
- Local handoff tests, if authorized, preserve both divergent branches and expose missing sources without uploads.
- Current installed app remains free/accountless/offline; no credentials, endpoints or network dependency added.
**Risks and open decision**
- Conflict complexity, abuse operations and irretractable copies may outweigh benefit; rejection remains a valid decision.

## F68 - Scoped-storage import and recoverable access

**Baseline and scope**
- Matrix: Partial; durable video grants, asynchronous probing/preflight and confirmed relink exist.
- Phase: M1 video reliability; photo/copy strategy is a separate unscheduled proposal, not automatic picker parity.
- Outcome: know which media is readable, retain drafts when access fails and never mistake a URI for owned bytes.
**Entry and original workflow**
- Enter Import video; Corto "access ticket" names the provider and durable-read requirement before selection.
- Receive URI/flags, acquire persistable read access, probe readable metadata, then create the draft.
- Before preview/export recheck access/identity; missing access offers relink without deleting the project.
- Relink displays old/new source and trim consequences before atomic acceptance.
- If future photo picker gives temporary grants, require an approved private-copy policy rather than pretending durability.
**State and recovery**
- States: awaiting picker, acquiring, probing, accepted, permission denied, unavailable provider and replacement review.
- Cancel picker retains current draft and does not leak unused grants.
- Death restores pending picker context; stale results cannot target a different project.
- Providers may be remote/offline even without app Internet permission; surface this distinction explicitly.
**Views and local contracts**
- Views show provider/source status, Retry and Relink; do not request broad storage permission as a fallback.
- TalkBack announces refused access and exact recovery action; long provider errors remain readable at 200%.
- Grounding: `MediaAccess.acquireRead/probe/preflight`, `SourceMedia`, `ProjectMedia` and editor picker journal.
- Video probing requires a video track/duration. The bounded M3 music path
  separately requires a seekable ISO M4A with one AAC-LC 48 kHz mono/stereo
  track. Neither basic metadata probe substitutes for render fingerprint proof.
- Music journal5 records launch-bound request/revision, URI/flags and previous
  grant ownership before acquiring access or probing; metadata may remain null
  after failure/death. Pending URI/live reads protect access, and cancel clears
  durable state before reference-safe cleanup without releasing pre-existing
  grants. Current verification is tracked in the bounded F35 architecture entry.
- Export's content fingerprint separately prevents stale approvals; future multi-source graph needs stable source IDs.
- Any private-copy proposal needs byte cap, free-space preflight, checksum, atomic ownership and safe cleanup contracts.
- Migration preserves URI/source/grant references; never convert content URIs into guessed filesystem paths.
**Security and dependencies**
- Require actual offered grants; reject protected/encrypted media and unsafe destinations; least-privilege access only.
- Core: Android Activity Result/SAF and F64 pending-context persistence; no dependency on photo/render consumers.
**Work packages**
- UI: access ticket and failures; frontend: picker/relink; media: bounded probe; data: grants/reference accounting.
- QA: actual OS grants, read-only provider, revoked permissions, same-URI regrant, remote-offline provider and stale results.
**Acceptance and verification**
- Accepted video stays reopenable after recreation/cold start or reports precise unavailability without dropping the draft.
- Cancel/deny/kill cases create no acknowledged broken source; metadata deletion never deletes provider media.
- Preserve current API test evidence while keeping broad physical/provider and photo qualification explicitly open.
**Risks and decisions**
- Decide temporary-photo-grant copy policy and grant-budget handling separately; no blanket claim that every provider works offline.

## F69 - Bounded preview, derived caches and proxies

**Baseline and scope**
- Matrix: Partial; bounded sample streaming/32 MiB cap exist, but no adaptive caches/proxies or large-media baseline.
- The [M3 resource-envelope package](../architecture.md#staged-m3-resource-envelope-hardening-2026-11-02)
  adds native-session admission and acknowledged PCM/file/handle ownership
  counters with actual high-water measurements and scoped service tracing.
  These are not LRU/proxy/adaptive-preview features or a physical-device budget.
- Phase: M2 bounded timeline thumbnails; M5 cache/proxy qualification; current sample-copy is not original-quality rendering proof.
- Outcome: responsive preview with transparent resource limits and original-source export.
**Entry and original workflow**
- Open timeline; Corto "quality compass" distinguishes preview resolution from locked export source quality.
- Generate bounded thumbnails/waveforms on demand; expose cache usage and clear-derived-data action.
- If a proxy is proposed, show why, estimated size and explicit user approval before local generation.
- Preview may select a declared lower resolution; export review always lists original sources and chosen output profile.
- Cache eviction never deletes originals, drafts or accepted edits.
**State and recovery**
- States: cold, generating, warm, evicted, stale, proxy interrupted and source missing.
- Cancel generation retains editing and deletes only owned partial derivatives.
- Death invalidates incomplete cache entries; completed entries require matching source/algorithm keys.
- Missing original blocks full export even if a proxy preview remains; no silent proxy export.
**Views and local contracts**
- Views label preview mode, storage usage and source availability; updates do not repeatedly steal TalkBack focus.
- Accessible clear-cache confirmation explicitly states what is retained; no gesture-only quality control.
- Proposed cache key includes source fingerprint, range, dimensions, color policy and algorithmVersion.
- Cache metadata has byte budget/LRU ownership; entries write atomically and are independently rebuildable.
- Proxy manifest maps exact source/timebase to derived file and declared preview-only capability.
- Service-owned durable proxy jobs follow resource/OS limits; tiny bounded UI requests are cancellable lifecycle work.
- Migrations can invalidate derived caches without changing project graphs; never migrate by rewriting original media.
**Security and dependencies**
- Caches remain app-private, rights-aware and deletable; no analytics uploads or external cache URLs.
- Core: F68 readable originals, F64 job/source identity; optional F03 timeline consumers and F70 renderer integration.
**Work packages**
- UI: quality compass; frontend: preview/storage states; media: thumbnail/proxy spike; data: budget/eviction ownership.
- QA: low-memory, storage-full, stale fingerprints, cache corruption, kill/restart and thermal runs.
**Acceptance and verification**
- M5 proposed midrange targets: warm p95 scrub <=250 ms, >=95% expected frames during 60 s 1080p30 preview.
- Ten-minute export completes without OOM on qualified physical classes; publish memory/thermal metrics, not invented claims.
- Independent output checks prove export reads originals and does not silently inherit proxy resolution.
**Risks and decisions**
- Decide budgets/preview profiles from measured devices; if targets fail, narrow advertised preview support and requalify.

## F70 - Honest export profiles and durable jobs

The [M5 sharing slice](../architecture.md#m5-verified-completed-output-sharing-2026-11-04-bounded-f73)
binds exact job/URI/MIME/bytes/SHA only after verified completion, before
durable COMPLETE. Read-only share preflight rejects changed/unreadable/stale
outputs; sharing errors do not turn completed exports into failed jobs.

The [combined reference](../architecture.md#combined-three-role-compositor-2026-11-04-bounded-m4-reference)
adds immutable full approval11 and service-owned3-role/four-audio rendering.
Original clocks/source pins, unchanged4-media/3-PNG/byte/duration bounds and
verified transfer/cleanup remain. Independent short output is qualified;
no arbitrary profile or physical/long-media promise follows.

The [four-audio slice](../architecture.md#four-audio-reference-profile-2026-11-04-bounded-f35)
binds complete shared PCM/layout/source proof in approval10 and native PiP
proof2. Only the declared new workspace4 profile permits4 media plus3 PNG
inputs. Existing video/byte/duration/cleanup budgets remain; full-mix Listen
and service output share exact preparation. Short proof is not long/physical.

The [PiP-first slice](../architecture.md#production-pip-first-video-overlay-2026-11-04-bounded-f02)
adds full native approval9 with independent source-role clocks and silent
overlay policy. The same two-input GPU driver handles actual preview and
service-owned export, preserving prior transfer/cleanup/source ownership.
Only one NORMAL base/one overlay720p30 is qualified, not a wider profile.

The [fixed-transition slice](../architecture.md#production-fixed-cross-dissolve-2026-11-04-bounded-f08)
adds complete native approval8 dispatch within existing RENDER jobs, preserving
foreground-service workspace/pins and shared checked output copying/cleanup.
The actual full editing-graph workflow independently decodes51 frames/81,600
samples. It does not widen native source/profile or release qualification.

**Baseline and scope**
- Matrix: Partial; narrow GOP copy and the qualified bounded SDR AVC/AAC
  renderer coexist. Arbitrary codecs/quality profiles remain unsupported.
- The [historical M2 feasibility checkpoint](../architecture.md#m2-renderer-feasibility-2026-11-01-partial-not-full-qualification)
  left AAC gated after a failed 50 ms check. Later renderer-prerequisite,
  visual/title/music and actual offline UI-to-service packages supersede that
  technical failure; do not treat it as a current blocker.
- The [bounded M3 workflow](../architecture.md#staged-m3-offline-ui-to-service-workflow-2026-11-02)
  verifies actual review/destination selection, complete-edit output and
  background foreground-service ownership. Resource-envelope/max-source and
  physical performance qualification remain separate.
- The subsequent [resource checkpoint](../architecture.md#staged-m3-resource-envelope-hardening-2026-11-02)
  measures a ten-second/ten-clip/two-stereo-source-plus-music graph, early
  source-byte rejection and real PCM/ENCODE service cancellation. Partial
  OUTPUT_COPY cancellation and uncertain native-release fault injection remain
  separate; measured low-entropy output is not every byte-ceiling combination.
- Phase: M1 safety, M2 shared SDR renderer, M5 qualified profile controls; higher profiles require separate evidence.
- Matrix target includes general resolution/FPS/bitrate/codec controls and
  hardware-supported 4K/60. Current common canvas choices are not an arbitrary
  codec/quality selector or a 4K/60 qualification claim.
- Outcome: approve exactly what will be exported and know whether it completed, failed or left partial output.
**Entry and original workflow**
- Enter Export review; Corto "export boarding pass" pairs requested/effective bounds with source and destination status.
- Current path states complete-GOP copy limits; confirm differences before the destination picker.
- Choose a fresh empty seekable read/write document, queue durable job, then follow service-owned status.
- Cancel requests stopping and cleanup; show actual verified cleanup or exact remaining URI.
- Future rendered profiles appear only after shared graph/encoder qualification; no guessed quality ladder.
- Proposed profile contract records width/height, rational FPS, bitrate policy, codec/profile and capability-probe result; reject unavailable combinations explicitly.
**State and recovery**
- States: planning, review, picking, queued, running, cancelling, complete, failed, cancelled and interrupted.
- Cold unfinished jobs become INTERRUPTED; reopening UI attaches to an existing live owner instead of duplicating execution.
- Retry requires source revalidation, renewed approval and a fresh destination; never resume half-written output.
- Corrupt job journal blocks ordinary changes until retry or explicit recovery-copy/reset.
**Views and local contracts**
- Views show text status and cancel action, indeterminate progress unless measurable, plus requested/effective ranges.
- TalkBack announces meaningful transitions, not every sample; controls stay reachable in light/dark/200% text.
- Grounding: `ExportPlanner`, `ExportApproval`, `ExportJobs`, `ExportJobStore`, `ExportService`, `TrimExporter`.
- Immutable approved snapshot contains source fingerprint/bounds; execution replans and rejects stale source/content.
- Current job coordinator serializes/rejects overlap and persists destination identities before service start.
- M2 renderer must consume exactly the preview graph and validated H.264/AAC settings; no compressed concatenation substitute.
- Future job schema migrations retain destination history and unsupported approvals; do not weaken source-overwrite protection.
**Security and dependencies**
- Validate URI identity, owned output cleanup and provider refusal; never delete source or trust a reused destination alias.
- Core: F64 durable journals, F68 preflight; optional F01 rendered sequence and F69 preview caches.
**Work packages**
- UI: boarding pass; frontend: review/status restoration; media: planner/renderer qualification; data: durable transitions.
- QA: cancellation races, duplicate starts, notification denial, service timeout, stale approvals and cleanup refusal.
**Acceptance and verification**
- M1 decoded first frame/duration matches reported effective bounds within one frame/audio packet; requested frame accuracy is not claimed.
- Frozen pre-sequence N5 measured the 64x64 ten-minute reference on both APIs (maximum 42.729 ms). Current-generation rerun and broader physical/reference-envelope qualification remain open; do not transfer the old APK pass.
- Physical tests verify background/cancel/kill and no false COMPLETE; current unsigned candidate is not a signed alpha.
**Risks and decisions**
- Encoder/device/OS limits may narrow profiles; decide render engine through M2 spike before exposing new controls.
- 4K/60 remains unscheduled beyond M5, requiring physical encode/decode, memory/thermal and sustained A/V qualification; a codec advertisement is insufficient.

## F71 - Explicit SDR limits and future color decisions

**Baseline and scope**
- Matrix: Partial; current SDR validation rejects HDR/wide-color/high-bit-depth input; no conversion/rendering path.
- Phase: M1 explicit rejection; qualified SDR rendering M2/M5; HDR/wide-color output unscheduled beyond M5.
- Outcome: avoid washed-out colors or silent conversion while understanding why a source is unsupported.
**Entry and original workflow**
- Import/plan export; Corto "color passport" lists detected transfer/range/primaries and the supported SDR envelope.
- Unsupported or ambiguous input displays an explicit limitation before destination selection.
- Offer selection of an already supported user-provided SDR source; do not claim the app can tone-map it.
- A future color RFC must separate decode, preview display, transform and encoded-output capabilities.
- Any future conversion requires explicit user choice and reference verification, not an automatic fallback.
**State and recovery**
- States: inspecting, supported SDR, unsupported HDR, ambiguous metadata and unavailable decoder.
- Cancel inspection leaves source/project unchanged; errors retain the draft.
- Death restores last accepted metadata, then revalidates before new export approval.
- Missing color fields do not silently become proof of compatible SDR.
**Views and local contracts**
- Views present plain-language limitation first and technical details second.
- TalkBack reads color support status without relying on swatches; preview errors are not mistaken for black content.
- Proposed `ColorDescriptor` records primaries, transfer, matrix, range, bitDepth and metadata confidence.
- Current planner remains strict about unsupported tracks/color/timing; no implicit Android decoder conversion is trusted.
- Future render graph must define working space, alpha math, metadata propagation and tone-map intent.
- Capabilities are keyed by actual device/codec/API qualification, not model marketing claims.
- Schema additions preserve raw metadata/unknown values; migrations never relabel HDR as SDR.
**Security and dependencies**
- Source remains untouched; no external conversion service or uploaded color analysis.
- Core: F68 source probing, F70 planner rejection; optional F19/F20 future color controls after explicit engine support.
**Work packages**
- UI: color passport; frontend: accessible limitations; media: color metadata corpus; data: descriptor persistence.
- QA: PQ/HLG, 10-bit, ambiguous tags, range mismatch and unsupported profile fixtures with rights records.
**Acceptance and verification**
- Every unsupported HDR fixture fails before output creation with a precise reason and unchanged source hash.
- Qualified SDR output is independently inspected for tags/range and decoded color references.
- On-device preview appearance alone never proves HDR support; test color-capable hardware before any later claim.
**Risks and decisions**
- Metadata lies and vendor decoder behavior remain risks; decide missing-tag policy through corpus evidence, not silent defaults.

## F72 - No application watermark or end card

**Baseline and scope**
- Matrix: Partial; current sample-copy adds neither, but there is no complete future-render-path audit.
- Phase: invariant across M1-M5; does not promise that third-party source content is watermark-free.
- Outcome: exported edits contain only the user's intended content, without app branding or unlock conditions.
**Entry and original workflow**
- Export review uses a Corto "clean frame receipt" stating no app-added watermark/end card, not a paid removal toggle.
- User-authored titles or voluntarily inserted licensed graphics remain ordinary editable content.
- Branding/mascot stays in app chrome; never leak splash/logo overlays into project frames.
- Review first/last frames and all supported render paths before making an output guarantee.
- Imported media's existing marks are not automatically removed or misrepresented.
**State and recovery**
- No watermark state or entitlement lookup exists.
- Cancel/retry/low-storage paths cannot append a fallback end card.
- Process death cannot leave branding queued as a recovery overlay.
- Unsupported export fails rather than producing a branded placeholder.
**Views and local contracts**
- Views show one factual statement; no account, ads, premium lock or "watch to remove" action.
- TalkBack reads the same guarantee/limits as sighted users; guarantee text is not embedded in output pixels.
- Render graph includes only explicit user nodes; UI decorations cannot share implicit graph references.
- No watermark filter, signature frame or billing-derived output flag.
- Output duration derives from accepted graph/effective bounds, not an appended promotional interval.
- Template/pack imports disclose their own visible marks and rights; technical hashes do not confer permission to remove them.
- Schema migrations never inject an app-logo node or change existing accepted content.
**Security and dependencies**
- Maintain separation of app branding licenses and user project assets; voluntary insertion requires appropriate rights.
- Core: F70/F74 output-path validation; optional F25/F27 explicit user content, not watermark removal.
**Work packages**
- UI: clean-frame receipt/copy review; frontend: no entitlement branch; media: graph/output audit; data: migration invariant.
- QA: sample-copy, future renderer, still/subtitle/template outputs and failure/retry cases.
**Acceptance and verification**
- Independently decode full short fixtures and inspect first/last/interval frames for any app-added graphics.
- Duration contains no extra end card; source-authored marks remain unchanged unless an approved manual edit affects pixels.
- APK/dependency/manifest checks find no billing/ad/account path that gates clean output.
**Risks and decisions**
- Third-party template branding can confuse the guarantee; define app-added versus supplied-content wording precisely.

## F73 - Local saving and Android sharing

**Delivered bounded share-only subset (2026-11-04):** exact completed-MP4
receipt/preflight/chooser, separate delivery metadata, truthful cancel/no-relaunch
states and coherent host12/device34.
[Actual service-to-intent evidence](../architecture.md#m5-verified-completed-output-sharing-2026-11-04-bounded-f73)
does not prove an actual receiver OS grant or remote upload. MediaStore/gallery
save-versus-copy/duplicate policy remains a separately approved follow-up.

**Baseline and scope**
- Matrix: Partial; SAF output and verified explicit MP4 sharing exist. The
  approved idempotent MediaStore-copy implementation has focused core/UI
  evidence and actual UI-to-gallery native1/1 on API36, including independent
  decode, exact hash, real recreation/repeat reuse and released ownership.
  See [current gallery scope/gates](../architecture.md#m5-idempotent-gallery-copy-delivery-2026-11-05-bounded-f73).
  Actual process-death/API29/physical/provider/full M5 remain unverified;
  direct integrations remain unapproved.
- Phase: M1 SAF output; M5 MediaStore and Android chooser; direct platform integrations unscheduled and unapproved.
- Outcome: find/share a completed file without sharing a partial output or granting excess access.
**Entry and original workflow**
- After verified completion, Corto "delivery tray" offers Open, Save to gallery or Share only when each path is supported.
- MediaStore proposal stages pending owned output, verifies completion, then publishes atomically.
- Share uses Android chooser with exact MIME and read-only content URI grant.
- Cancelling chooser is not a failed export and choosing a target is not proof of upload/delivery.
- No direct social login, automatic post or remote-service integration.
**State and recovery**
- States: export pending, complete, gallery saving, share ready, unavailable target and cleanup pending.
- Cancel gallery save removes only owned pending rows; provider refusal reports remaining item.
- Death reconciles pending owned rows; never publish an interrupted file or duplicate gallery entry silently.
- Revoked read access disables sharing with an actionable retry/reselect explanation.
**Views and local contracts**
- Views distinguish export completed, saved to gallery and chooser opened; do not conflate status.
- TalkBack labels destinations and sharing privacy; long URI/name details remain navigable.
- Proposed `DeliveryRecord` links completed job/output identity to owned MediaStore row and publication state.
- Data contract requires output readability/size validation and idempotent publish/delete checks.
- Share contract uses temporary read grants and no file:// paths or broadly exported provider.
- Do not transfer project source grants or private file paths in chooser metadata.
- Migration retains completed job history; delivery schema is separate from edit graph.
**Security and dependencies**
- Use scoped storage/least privilege; grant only intended completed file and warn that receiver handling is outside Corto.
- Core: F70/F74 verified output, F64 delivery recovery; optional F65/F53 separately proposed archive/recipe handoff.
**Work packages**
- UI: delivery tray; frontend: chooser/gallery feedback; media: final readability validation; data: pending-row ownership.
- QA: chooser cancel/no target, revoked grant, process kill between publish steps and row-deletion refusal.
**Acceptance and verification**
- No partial/interrupted output is offered to chooser or published gallery.
- API 29/36 device tests verify pending-row cleanup, MIME/read grants and no broad storage permission.
- Open shared/exported fixture independently and confirm duration/streams; chooser launch never reports remote delivery success.
**Risks and decisions**
- Decide save-versus-copy semantics and duplicate-name handling; do not imply SAF documents can always move into MediaStore.
- Approved bounded policy: copy, never move/overwrite the SAF original.
  Repeated Save for one completed export verifies/reuses the same gallery row.
  Missing/modified saved rows do not silently duplicate; different jobs with
  colliding names use fresh rows and preserve the existing video.

## F74 - Qualified output formats and media verification

**Baseline and scope**
- Matrix: Partial; only accepted Baseline H.264 plus optional AAC-LC copied into MP4 is evidenced on small fixtures.
- The [M2 feasibility checkpoint](../architecture.md#m2-renderer-feasibility-2026-11-01-partial-not-full-qualification) additionally verifies bounded rendered video order/cuts/orientation. Its AAC/paused-preview failures are retained, not upgraded into H.264/AAC workflow qualification or transferred from old ten-minute copy evidence.
- Phase: M1 narrow copy, M2 rendered H.264/AAC, M4 SRT/WebVTT subset; other formats unscheduled beyond M5.
- Outcome: select only formats the engine truly emits and verify that outputs decode as declared.
**Entry and original workflow**
- Export review shows Corto "format specimen card": container, video/audio codecs, dimensions, timing and limitations.
- Current copy preserves accepted codecs/samples and explicit complete-GOP bounds.
- Future format choices appear only after encoder, metadata, licensing and device tests are approved.
- Subtitle file output is distinct from burned-in video; audio-only/still/GIF/project archive are distinct unscheduled paths.
- Unsupported input/output combinations fail before destination creation, never rename extensions to fake conversion.
**State and recovery**
- States: probing, compatible, unsupported, planning, encoding/copying, validating and failed/interrupted.
- Cancel closes encoders/muxers then checks owned-output cleanup.
- Death leaves interrupted record and exact destination; restart requires fresh output.
- Decoder/inspection failure prevents a successful result, even if a nonempty file exists.
**Views and local contracts**
- Views present readable codec/profile summaries and explicit unavailable reasons.
- TalkBack announces container and actual stream policy; filenames/extensions are not the only format signal.
- Grounding: `ExportPlanner`, `SampleCopyFlags`, `TrimExporter` and immutable approvals.
- Current shared origin aligns copied tracks; encrypted/partial/unknown samples and reordered/VFR timing fail.
- Proposed format capability table includes MIME/container/profile, bit depth, rate/channel limits and graph support.
- Future encoders consume validated graph settings; output verification checks expected streams/PTS/duration.
- Version format policies/job approvals; preserve unknown profiles as unsupported, not downgraded silently.
**Security and dependencies**
- Review codec/library obligations and fixture licenses; no DRM bypass, encoder downloads or remote transcode.
- Core: F70 job/planning, F68 source preflight; optional F33 subtitle serialization, F35 audio, F45 stills only when approved.
**Work packages**
- UI: specimen card; frontend: truthful format selector; media: codec/muxer and independent decode corpus; data: capability versions.
- QA: no-audio, mono/stereo AAC, tiny/end-of-source clips, malformed tracks and provider output failure.
**Acceptance and verification**
- Independently inspect MIME/profile/PTS and decode every fixture; output matches declared effective range within frame/packet tolerance.
- Frozen pre-sequence N5 passed the synthetic ten-minute <=50 ms A/V gate; current-generation rerun and broader physical/corpus qualification remain unverified. Do not extrapolate or mix artifact generations.
- On-device tests cover physical codec/provider limits before marking an entire format workflow verified.
**Risks and decisions**
- Decide encoder engine and support matrix in M2; WAV/M4A/images/GIF/projects are not bundled promises.

## F75 - Explicit offline operation and network boundaries

**Baseline and scope**
- Matrix: Partial; current local paths have no network permission/service.
  The bounded M3 [actual offline UI-to-service workflow](../architecture.md#staged-m3-offline-ui-to-service-workflow-2026-11-02)
  now has same-pair API29/36 clean-install/start and complete-edit output proof.
  Broader physical-provider/distribution and maximum-envelope audit is not
  established by that local fixture/profile result.
- Phase: M1 offline trim gate through M5 whole-workflow audit; model management is excluded, not missing scope.
- Outcome: edit locally without account, payment, download or unexplained connectivity dependency.
**Entry and original workflow**
- Project screen uses Corto "local pocket" source badges: readable here, provider unavailable or permission missing.
- In airplane mode import locally stored media, edit, save/reopen, review and export to a locally writable provider.
- If a provider needs connectivity, explain that provider limitation without blaming or deleting the project.
- Offer Retry/Relink/local selection, never an app account/network permission prompt.
- Offline About/notices, fonts and recovery instructions remain readable.
**State and recovery**
- States: local-ready, provider-unavailable, grant-missing, unsupported format and output-provider failure.
- Cancel pending provider UI leaves accepted draft unchanged.
- Death restores acknowledged edits/job status without waiting for an online response.
- Returning connectivity cannot silently restart interrupted exports or upload source media.
**Views and local contracts**
- Views describe actual access failure rather than a guessed online/offline banner.
- TalkBack announces provider/source/action; status does not depend on wifi icons or color.
- Keep manifest/runtime dependencies free of app Internet/account/billing/AI requirements.
- Access checks use ContentResolver and explicit failure contracts, not network reachability probes.
- No queued upload, analytics endpoint, model download manager or remote configuration state.
- Source availability is revalidated at use; persisted grant is not proof of local byte availability.
- Future schemas cannot add mandatory online initialization; offline originals/recovery remain accessible.
**Security and dependencies**
- Test third-party provider boundaries separately; Android/system/receiver connectivity is outside app's no-network claim.
- Core: F64 local recovery, F68 access and F70 export; optional F73 chooser remains external handoff, not app upload.
**Work packages**
- UI: local-pocket wording; frontend: recovery routes; media: fully local corpus; data: offline journal behavior.
- QA: clean offline installation/start, airplane-mode full cycles, reboot/kill, provider failure and manifest/dependency audit.
**Acceptance and verification**
- Locally available supported media completes import -> trim -> save/reopen -> export in airplane mode on declared devices.
- No app network/account/payment/model request occurs; all bundled notices/fonts remain usable offline.
- Independently decode outputs, compare source hashes and verify no app watermark; existing M1 physical/signing gates remain open.
**Risks and decisions**
- Remote document providers and unavailable installation channels limit claims; publish exact offline prerequisites, not "every file always works".
