# Corto extended feature plans

Planning review: **2026-10-30**. This package covers every historical F01-F75 target in the [feature matrix](../feature-matrix.md). It is **planning and engineering guidance only**: no application feature, service, dependency, permission, or release commitment is added.

## Start here

1. Read the [Corto UX and competitor-pattern review](design-review.md). It separates sourced observations from original proposals and keeps Corto's visual identity.
2. Open the appropriate extended plan: [F01-F38 editing and front end](f01-f38-editing.md) or [F39-F75 media, data and platform](f39-f75-platform.md).
3. Use the feature's linked engineering skill below when an implementation task is explicitly authorized. A skill is a repeatable workflow, not evidence that a feature exists.
4. Follow the [release roadmap](../release-roadmap.md), [current architecture/evidence](../architecture.md), and [privacy and licensing rules](../privacy-and-licenses.md) before changing code.

### Review team and handoffs

| Specialist | Planning responsibility | Required handoff |
|---|---|---|
| UI/UX design lead | Public-source pattern research, visual hierarchy, interaction concepts, accessibility and state design | Original Corto layouts and state/gesture specifications, not copied competitor artwork |
| Android front-end engineer | F01-F38 editor, timeline, transforms, text, captions and everyday audio workflows | Views-based interaction/state contracts, media-engine requirements and per-feature skills |
| Android back-end/media engineer | F39-F75 DSP, images, assets, project data, jobs, import/export and platform workflows | Local engine/storage/service contracts, failure cases and per-feature skills |
| Future implementation team | Resolve open decisions, implement only authorized slices, collect evidence | Designer sign-off, front-end/media/data integration, independent QA and measured results |

"Back end" here primarily means the **on-device media, storage and job layers**. There is no existing application server. Optional cloud proposals are decision documents, not permission to build infrastructure.

## Scope and evidence rules

- **Partial** means the existing working subset only. Do not mark any matrix row Implemented or Verified because this package exists.
- **Roadmap subset** means only the narrow capability already scheduled in M1-M5. A whole historical row is not automatically scheduled because one sub-capability is.
- **Unscheduled candidate** means investigate and estimate only after prerequisite evidence and separate prioritization. No date, device support, staffing capacity, or funding is assumed.
- **Excluded** means no implementation under the current roadmap, not "add in a later phase." Excluded-feature skills are scope guards that redirect to allowed alternatives.
- **Decision-only** cloud/publishing plans require a separately approved product/privacy/security/operations scope. Keep current editing independent of accounts and networking.
- All current phases are non-AI, local-first and free. No learned models, automatic speech recognition/alignment, inference downloads, generative media, speech synthesis/cloning, compulsory watermark, paywall or upload is introduced.
- Read current progress and evidence before using older review tables. Some matrix descriptions and historical roadmap paragraphs retain earlier gaps; reconcile dates rather than copying stale claims into new release evidence.
- Competitor documentation is inspiration, not proof of Corto behavior, Android availability, device performance, current price, or entitlement. No competitor app/device benchmarking is claimed.

## Non-negotiable Corto design contract

Use the [supplied design kit](../../assets/README.md) and [design integration rules](../corto-design-plan.md), not a new theme.

| Role | Value and rule |
|---|---|
| Primary action | Coral `#FF5B3A`, **ink text**, not white |
| Secondary accent | Sun `#FFC93C`, ink text; restrained markers and badges |
| Light surface / primary text | Cream `#FFF4E6` / Ink `#1F1A33` |
| Small accent text on light surfaces | Coral Deep `#C2391B`; never substitute bright coral |
| Secondary text | Light `#5A5470`; dark `#B7B1CC`; use existing semantic resources |
| Typography | Bundled Nunito headings; Nunito Sans body, controls, labels and timecodes; preserve font licenses and fallback |
| Shapes | Existing 12/20/28 dp families, not arbitrary new radii |
| Identity | Unchanged supplied logos and geometry; no wallpaper-derived palette |
| Mascot | At most one meaningful empty/loading/done/error mascot per screen; never imply an available in-video sticker feature |

Use Views and Material Components, not an incidental Compose migration. Provide light/dark, 200% text, TalkBack, keyboard/switch navigation, insets and landscape layouts. Precision gestures need equivalent labeled buttons/numeric entry. Use at least 48 dp touch targets; target at least 4.5:1 normal-text contrast and 3:1 large-text/meaningful-control contrast, then measure actual state combinations. Never use color alone for track identity, selection, clipping, errors or job status. Decorative motion must not obstruct precision editing or ignore reduced-motion preferences.

Bright coral and sun remain brand accents, not sufficient standalone control boundaries on cream. Give meaningful markers, selected handles and focus indicators a qualifying ink/Coral Deep outline or other measured contrasting treatment; preserve the palette rather than changing brand colors to compensate.

## Shared engineering contracts

These are constraints and proposed interfaces, **not claims that a multitrack renderer already exists**.

1. **Identity and originals:** preserve `org.libreframe.app`, existing drafts, persisted URI grants, source bytes and update compatibility. Relinking requires confirmation; metadata deletion must not delete shared media.
2. **Time:** persist integer microseconds with explicit source/project time mappings. UI rounding cannot silently quantize the model. Specify end-exclusive ranges, frame selection and audio alignment for each operation.
3. **Project evolution:** extend the versioned project format only with an explicit migration and protected-original policy. Current `AtomicFile` safety stays; no automatic Room/DataStore rewrite. Unsupported/corrupt versions fail explicitly and remain recoverable.
4. **Edit transactions:** a future command graph needs stable clip/track/effect IDs, validation, atomic commit and a defined undo boundary. Playback-only inspection is not an edit; cancellation must not commit an unseen edit.
5. **Preview/export parity:** a future immutable composition snapshot must drive both preview and rendering. Export freezes approved settings and content identity; changing an edit cannot mutate an already approved job. Preview degradation must never silently reduce final output.
6. **Current fast path:** existing output is narrow full-GOP sample copy, not frame-accurate rendering: progressive SDR Baseline H.264 CFR up to 1080p30, optional AAC-LC. Keep requested/effective bounds visible and reject unsupported media explicitly until separately qualified rendering exists.
7. **Jobs:** retain durable foreground-service ownership, observable states, overlap protection, interruption semantics and owned-output cleanup verification. Distinguish cancellation, interruption, failure and completion; never invent successful cleanup.
8. **Resources:** use bounded streaming/tiles/cache budgets, cancellation and capability probes. Choose budgets from measured reference devices, not guessed universal numbers. Proxy/cache loss must not damage projects or originals.
9. **Input trust:** bound imported subtitle, LUT, font, image, template and archive inputs. Reject malformed or unsupported data explicitly; validate rights and licenses before redistributing assets.
10. **Failure UX:** specify unsupported capability, revoked URI, missing source, low storage, interrupted provider, render failure and recovery. No silent defaults, source substitution, hidden network fallback or success-shaped placeholder result.

## Dependency-based delivery

The [existing roadmap](../release-roadmap.md) is authoritative. This package does not expand it.

| Gate | Authorized direction | Blocking evidence / handoff |
|---|---|---|
| M1 / N5 first | Qualify existing import, drafts/recovery and honest single-source export | Physical devices/providers, long A/V sync, remaining qualification and signed-alpha approval; do not infer completion from emulator results |
| M2 | F01/F03 core sequence edits and undo, F64 graph evolution, shared preview/export foundation and initial F70/F74 rendered output | Migration/recovery contract, deterministic time mapping, bounded renderer feasibility and independently decoded output |
| M3 | Narrow F04/F05/F25/F35 manual transform, canvas, title and music slice | Shared renderer; original import -> trim -> text -> audio -> reopen -> export demonstration |
| M4 | Narrow F02/F08 layers/cross-dissolve and F28/F31/F33 manual subtitle slice | Layer limits, source-handle rules, shaped text parity, subtitle interoperability |
| M5 | F68-F75 relevant import/performance/export/share/offline qualification, accessibility/localization | Declared physical-device envelope, resource budgets and complete workflow/release audit |
| After M5, unscheduled | Eligible advanced keyframes, masks, grading, DSP, image workflows, templates and asset tooling | Separate prioritization and feasibility; existing feature IDs are not release approval |
| Separate decision only | F66/F67 optional cloud/collaboration; F53 moderated publishing | Product, service ownership, rights, privacy, threat model, deletion/conflict/operations approval; no current network implementation |
| Excluded throughout | AI workflows and excluded historical variants | Scope-guard skills and dependency/permission review; do not create an "AI later" backlog |

Avoid false dependency cycles: F01 command primitives and F64 storage evolution are a coordinated foundation, not two completed features waiting on each other. F03 can render a basic timeline before optional F69 proxies/waveforms. F70/F74 can deliver a minimal qualified encoder/output path before broad export controls or extra formats. A manual F25 title does not require the F26 preset library; F35 can mix user-provided music without F37 asset discovery.

## Feature-to-plan and skill catalog

Each feature has one reusable skill. Invoke an eligible skill only for the authorized subset; excluded and decision-only skills must not implement their historical target.

### F01-F38: editing, text and everyday audio

| ID | Target / scope reminder | Extended plan | Engineering skill |
|---|---|---|---|
| F01 | Non-destructive sequence edits | [Plan](f01-f38-editing.md) | [corto-f01](../../.github/skills/corto-f01/SKILL.md) |
| F02 | Layers and overlay/PiP | [Plan](f01-f38-editing.md) | [corto-f02](../../.github/skills/corto-f02/SKILL.md) |
| F03 | Timeline, selection and undo/redo | [Plan](f01-f38-editing.md) | [corto-f03](../../.github/skills/corto-f03/SKILL.md) |
| F04 | Manual visual transforms | [Plan](f01-f38-editing.md) | [corto-f04](../../.github/skills/corto-f04/SKILL.md) |
| F05 | Canvas, ratios and backgrounds | [Plan](f01-f38-editing.md) | [corto-f05](../../.github/skills/corto-f05/SKILL.md) |
| F06 | Keyframes | [Plan](f01-f38-editing.md) | [corto-f06](../../.github/skills/corto-f06/SKILL.md) |
| F07 | Easing and original animation presets | [Plan](f01-f38-editing.md) | [corto-f07](../../.github/skills/corto-f07/SKILL.md) |
| F08 | Transitions and source handles | [Plan](f01-f38-editing.md) | [corto-f08](../../.github/skills/corto-f08/SKILL.md) |
| F09 | Constant and curved speed | [Plan](f01-f38-editing.md) | [corto-f09](../../.github/skills/corto-f09/SKILL.md) |
| F10 | Reverse, freeze and still extraction | [Plan](f01-f38-editing.md) | [corto-f10](../../.github/skills/corto-f10/SKILL.md) |
| F11 | Classical optical-flow feasibility only | [Plan](f01-f38-editing.md) | [corto-f11](../../.github/skills/corto-f11/SKILL.md) |
| F12 | Animated masks | [Plan](f01-f38-editing.md) | [corto-f12](../../.github/skills/corto-f12/SKILL.md) |
| F13 | Chroma key | [Plan](f01-f38-editing.md) | [corto-f13](../../.github/skills/corto-f13/SKILL.md) |
| F14 | Subject segmentation - excluded | [Boundary review](f01-f38-editing.md) | [Scope guard](../../.github/skills/corto-f14/SKILL.md) |
| F15 | Conventional tracking, no learned recognition | [Plan](f01-f38-editing.md) | [corto-f15](../../.github/skills/corto-f15/SKILL.md) |
| F16 | Stabilization | [Plan](f01-f38-editing.md) | [corto-f16](../../.github/skills/corto-f16/SKILL.md) |
| F17 | Subject-aware reframe - excluded | [Boundary review](f01-f38-editing.md) | [Scope guard](../../.github/skills/corto-f17/SKILL.md) |
| F18 | Rights-cleared filters | [Plan](f01-f38-editing.md) | [corto-f18](../../.github/skills/corto-f18/SKILL.md) |
| F19 | Color adjustments | [Plan](f01-f38-editing.md) | [corto-f19](../../.github/skills/corto-f19/SKILL.md) |
| F20 | HSL, curves, LUTs and scopes | [Plan](f01-f38-editing.md) | [corto-f20](../../.github/skills/corto-f20/SKILL.md) |
| F21 | Original effects and stacks | [Plan](f01-f38-editing.md) | [corto-f21](../../.github/skills/corto-f21/SKILL.md) |
| F22 | Opacity and blend modes | [Plan](f01-f38-editing.md) | [corto-f22](../../.github/skills/corto-f22/SKILL.md) |
| F23 | Deterministic enhancement only, unscheduled | [Plan](f01-f38-editing.md) | [corto-f23](../../.github/skills/corto-f23/SKILL.md) |
| F24 | Manual portrait adjustments only, unscheduled | [Plan](f01-f38-editing.md) | [corto-f24](../../.github/skills/corto-f24/SKILL.md) |
| F25 | Rich text and shaping | [Plan](f01-f38-editing.md) | [corto-f25](../../.github/skills/corto-f25/SKILL.md) |
| F26 | Animated titles | [Plan](f01-f38-editing.md) | [corto-f26](../../.github/skills/corto-f26/SKILL.md) |
| F27 | Rights-cleared in-video graphics | [Plan](f01-f38-editing.md) | [corto-f27](../../.github/skills/corto-f27/SKILL.md) |
| F28 | Manual captions only | [Plan](f01-f38-editing.md) | [corto-f28](../../.github/skills/corto-f28/SKILL.md) |
| F29 | Automatic word alignment - excluded | [Boundary review](f01-f38-editing.md) | [Scope guard](../../.github/skills/corto-f29/SKILL.md) |
| F30 | Caption translation - excluded | [Boundary review](f01-f38-editing.md) | [Scope guard](../../.github/skills/corto-f30/SKILL.md) |
| F31 | Caption styling and timing operations | [Plan](f01-f38-editing.md) | [corto-f31](../../.github/skills/corto-f31/SKILL.md) |
| F32 | Transcript editing - excluded | [Boundary review](f01-f38-editing.md) | [Scope guard](../../.github/skills/corto-f32/SKILL.md) |
| F33 | SRT/WebVTT and burn-in | [Plan](f01-f38-editing.md) | [corto-f33](../../.github/skills/corto-f33/SKILL.md) |
| F34 | Teleprompter | [Plan](f01-f38-editing.md) | [corto-f34](../../.github/skills/corto-f34/SKILL.md) |
| F35 | Local audio mixing | [Plan](f01-f38-editing.md) | [corto-f35](../../.github/skills/corto-f35/SKILL.md) |
| F36 | Voiceover recording | [Plan](f01-f38-editing.md) | [corto-f36](../../.github/skills/corto-f36/SKILL.md) |
| F37 | Licensed music/SFX library | [Plan](f01-f38-editing.md) | [corto-f37](../../.github/skills/corto-f37/SKILL.md) |
| F38 | Extract/detach unprotected audio | [Plan](f01-f38-editing.md) | [corto-f38](../../.github/skills/corto-f38/SKILL.md) |

### F39-F75: analysis, media, projects and platform

| ID | Target / scope reminder | Extended plan | Engineering skill |
|---|---|---|---|
| F39 | Classical beat/onset markers | [Plan](f39-f75-platform.md) | [corto-f39](../../.github/skills/corto-f39/SKILL.md) |
| F40 | Voice effects and stretch DSP | [Plan](f39-f75-platform.md) | [corto-f40](../../.github/skills/corto-f40/SKILL.md) |
| F41 | Conventional noise/echo DSP only | [Plan](f39-f75-platform.md) | [corto-f41](../../.github/skills/corto-f41/SKILL.md) |
| F42 | Learned source separation - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f42/SKILL.md) |
| F43 | TTS - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f43/SKILL.md) |
| F44 | Voice cloning - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f44/SKILL.md) |
| F45 | Still-image editing | [Plan](f39-f75-platform.md) | [corto-f45](../../.github/skills/corto-f45/SKILL.md) |
| F46 | Manual photo tools only | [Plan](f39-f75-platform.md) | [corto-f46](../../.github/skills/corto-f46/SKILL.md) |
| F47 | Manual portrait retouching only | [Plan](f39-f75-platform.md) | [corto-f47](../../.github/skills/corto-f47/SKILL.md) |
| F48 | Generative restoration - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f48/SKILL.md) |
| F49 | Generative image editing - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f49/SKILL.md) |
| F50 | Collage, thumbnail and cover design | [Plan](f39-f75-platform.md) | [corto-f50](../../.github/skills/corto-f50/SKILL.md) |
| F51 | Slideshows | [Plan](f39-f75-platform.md) | [corto-f51](../../.github/skills/corto-f51/SKILL.md) |
| F52 | Versioned templates | [Plan](f39-f75-platform.md) | [corto-f52](../../.github/skills/corto-f52/SKILL.md) |
| F53 | Local template exchange; publishing decision-only | [Plan](f39-f75-platform.md) | [corto-f53](../../.github/skills/corto-f53/SKILL.md) |
| F54 | Licensed stock/content packs | [Plan](f39-f75-platform.md) | [corto-f54](../../.github/skills/corto-f54/SKILL.md) |
| F55 | AI writing - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f55/SKILL.md) |
| F56 | Script-to-video - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f56/SKILL.md) |
| F57 | Image generation - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f57/SKILL.md) |
| F58 | Video generation - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f58/SKILL.md) |
| F59 | Automatic highlights - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f59/SKILL.md) |
| F60 | AI avatars - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f60/SKILL.md) |
| F61 | Automatic dubbing/lip sync - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f61/SKILL.md) |
| F62 | Generative video restyling - excluded | [Boundary review](f39-f75-platform.md) | [Scope guard](../../.github/skills/corto-f62/SKILL.md) |
| F63 | Deterministic scene analysis only | [Plan](f39-f75-platform.md) | [corto-f63](../../.github/skills/corto-f63/SKILL.md) |
| F64 | Transactional drafts and recovery | [Plan](f39-f75-platform.md) | [corto-f64](../../.github/skills/corto-f64/SKILL.md) |
| F65 | Project organization and archives | [Plan](f39-f75-platform.md) | [corto-f65](../../.github/skills/corto-f65/SKILL.md) |
| F66 | Cloud backup - decision-only | [Decision plan](f39-f75-platform.md) | [Decision guard](../../.github/skills/corto-f66/SKILL.md) |
| F67 | Collaboration - decision-only | [Decision plan](f39-f75-platform.md) | [Decision guard](../../.github/skills/corto-f67/SKILL.md) |
| F68 | Scoped-storage import | [Plan](f39-f75-platform.md) | [corto-f68](../../.github/skills/corto-f68/SKILL.md) |
| F69 | Preview, caches and proxies | [Plan](f39-f75-platform.md) | [corto-f69](../../.github/skills/corto-f69/SKILL.md) |
| F70 | Qualified export profiles | [Plan](f39-f75-platform.md) | [corto-f70](../../.github/skills/corto-f70/SKILL.md) |
| F71 | Explicit SDR/HDR color policy | [Plan](f39-f75-platform.md) | [corto-f71](../../.github/skills/corto-f71/SKILL.md) |
| F72 | No compulsory watermark/end card | [Plan](f39-f75-platform.md) | [corto-f72](../../.github/skills/corto-f72/SKILL.md) |
| F73 | MediaStore and Android sharing | [Plan](f39-f75-platform.md) | [corto-f73](../../.github/skills/corto-f73/SKILL.md) |
| F74 | Validated output formats | [Plan](f39-f75-platform.md) | [corto-f74](../../.github/skills/corto-f74/SKILL.md) |
| F75 | Offline behavior | [Plan](f39-f75-platform.md) | [corto-f75](../../.github/skills/corto-f75/SKILL.md) |

## Definition of implementation-ready

Before starting any feature, resolve its listed blocking decisions and record:

- The exact authorized subset, owner and prerequisite evidence; a full F-row is not the work unit by default.
- Interaction/state specification, accessible alternative to every precision gesture, and actual Corto tokens.
- Typed project/engine contracts, migration and undo semantics, resource/capability policy and preview/export equivalence.
- Deterministic fixtures and expected output/timing/color/audio behavior, failure/recovery cases, and reference-device measurements.
- Rights/privacy/dependency checks, explicit rollout boundaries and a way to disable an unqualified new path without corrupting drafts.

Each implementation handoff should identify the approved feature plan and skill, changed files, decisions made, actual test commands/results, independently inspected output, and remaining gaps. Only then update the matrix/evidence; this planning package itself supplies no new runtime verification.
