# Corto interaction and visual design review

**Planning only · reviewed 2026-10-30 · design lead ownership**

This is a design contract for the [feature-plan index](README.md), not app implementation, a release commitment, or evidence that a feature works. Scheduling and exclusions remain governed by the [release roadmap](../release-roadmap.md) and [F01–F75 matrix](../feature-matrix.md). The editor and media plans may reference the storyboard IDs below without duplicating this contract.

## 1. Scope and evidence boundaries

- Read the current matrix, [Corto design integration](../corto-design-plan.md), [supplied kit](../../assets/README.md), and actual app [light colors](../../app/src/main/res/values/colors.xml), [dark colors](../../app/src/main/res/values-night/colors.xml), [type](../../app/src/main/res/values/type.xml), and [Views theme](../../app/src/main/res/values/themes.xml). These are working-tree evidence, including already-dirty files; this review does not modify or validate their implementation.
- Public official web documents were reviewed on the date above. No competitor app, device, account, entitlement, purchase, or regional availability was inspected. Documentation describes its publisher's workflow; marketing does not establish performance, accessibility, Android parity, or a free entitlement.
- All AI is excluded: no inference, models, model downloads, speech recognition, automatic captions, translation, cloning, generation, semantic editing, or learned enhancement. Use only explicitly scheduled manual/deterministic subsets. “Automatic” interpolation or transactional saving is deterministic, not permission for AI.
- No backend, account system, network permission, billing, ads, premium gates, compulsory watermark, or export counter is added. F66/F67 optional cloud remains **not scheduled**; it is not an invitation to add sign-in or a “coming soon” cloud tab.
- Future-state screens below appear only when their end-to-end rendering and persistence workflow is qualified. A plan must not expose inert buttons or decorate the current narrow sample-copy exporter as a multitrack renderer.

## 2. Official pattern ledger

The summaries below are original analysis, not copied layouts or assets. Links were opened successfully unless explicitly identified as a limitation. Scope labels prevent desktop/iOS inspiration from becoming Android support claims. The strongest directly actionable mobile references are S1–S3; S4–S7 document desktop concepts to adapt, not screens to shrink.

| Source | Verified official evidence and applicability | Best pattern to borrow; pitfall to reject |
|---|---|---|
| **S1 — [KineMaster: Multi-Layer Editing](https://kinemaster.com/features/multi-layer)** | Public feature page with a step-by-step workflow: base media, add media layer/PiP, trim layer handles, add other layers; ordering commands differ between horizontal and vertical editing screens. Explicitly identifies iOS and Android and device-dependent layer capacity. Feature counts/free language remain publisher claims. | Make selection, visual stacking and layer duration visible together. Offer named ordering actions in portrait. Reject its exact toolbar, yellow-handle branding, advertised universal capacity, auto-caption suggestion and asset-store dependency. |
| **S2 — [KineMaster: Keyframe Animation](https://kinemaster.com/features/keyframe)** | Public feature/workflow page: select a layer, move playhead, set properties at two times, interpolate; keyframe selection/deletion and default linear motion are described. Android/iOS positioning, not independently tested parity. Broad “animate anything” and differing property counts are marketing, not a Corto spec. | Put previous/add-or-update/next keyframe beside the property. Explain interpolation and keep animation opt-in. Reject hidden automatic edits or promising every property supports animation. |
| **S3 — [KineMaster: Volume Envelope](https://kinemaster.com/features/volume-envelope)** | Public documented workflow separates whole-clip mixer gain from time-varying volume pins; four pins can manually lower music around speech. Page says pins must be deleted/re-added to change time. Android/iOS mobile context. | Visually separate clip gain and envelope, and preview changes in context. Improve on immovable pins with accessible time/value editing. Reject voice detection, fixed “50%” ducking as a mixing standard, or free-download text as proof of unrestricted exports. |
| **S4 — [Adobe Premiere: Add keyframes](https://helpx.adobe.com/premiere/desktop/add-video-effects/control-effects-and-transitions-using-keyframes/add-keyframes.html)** | Official **desktop** documentation describes showing video/audio keyframes in the Timeline through its wrench menu. The fetched page directly confirms timeline visibility controls; it is not mobile guidance. | Expose an explicit animation-lane visibility control while preserving selected property context. Reject desktop-density menus and mouse-only precise markers. |
| **S5 — [Adobe Premiere: RGB curves](https://helpx.adobe.com/premiere/desktop/correct-color/add-color-effects/correct-color-using-rgb-curves.html)** | Official **desktop** color documentation illustrates separate white/master and red/green/blue adjustments, warm-tone correction and S-curve contrast. No Android performance or HDR equivalence follows. | Pair a channel selector with an intelligible curve and numeric point controls. Reject color-only channel identification, implied universal LUT/color-space compatibility and “professional” accuracy without qualification. |
| **S6 — [Adobe Premiere: Export caption tracks](https://helpx.adobe.com/premiere/desktop/render-and-export/export-files/export-caption-tracks.html)** | Official **desktop** export documentation distinguishes burn-in, sidecar and embedded captions. Page content was also checked in the browser because simplified fetching returned only its introduction. These are distinct output workflows, not interchangeable file extensions. | Name what is rendered into pixels versus saved separately; display format/style losses before approval. Reject importing desktop embedded-caption support into Corto's scope or requiring transcription to create captions. |
| **S7 — [Adobe Premiere: Auto Save preferences](https://helpx.adobe.com/premiere/desktop/get-started/preferences-and-settings/auto-save-preferences.html)** | Official **desktop** help, checked in the browser as well as by URL: distinguishes local/team preferences, automatic project copies and returning to previous versions. Browser content documents default periodic copies; this is not Android process-death durability evidence. | Make recovery/version identity understandable and local. Reject copying periodic desktop-save defaults as sufficient mobile safety, or adding Team Projects/cloud accounts. |
| **S8 — [LumaTouch: Android/ChromeOS reference guide](https://lumatouch.clickhelp.co/articles/#!lumafusion-reference-guide-for-android-publication/using-this-guide)** | Official linked guide loaded in the browser; its “Using this guide” article explicitly says Android terminology applies to ChromeOS except named differences. The guide showed an update of 2026-06-16. This introductory article does **not** verify individual editing gestures. | Label platform-specific help and link exact tool concepts. Reject treating generic iOS tutorials as Android evidence. No detailed timeline claim in this review is attributed to this introductory page. |
| **S9 — [LumaTouch: Improved audio editing in LumaFusion 3.0](https://luma-touch.com/improved-audio-editing-in-lumafusion-3-0/)** | Official historical explanatory article describes touch EQ bands and looping playback for listening comparisons; its Audio Units discussion explicitly concerns **iOS/iPadOS/macOS**, not Android plugins. The DSP explanation is more concrete than its promotional introduction. | Borrow readable frequency/value labels and an explicit audition-loop control. Reject AUv3/plugin parity, importing its band count as a requirement, or suggesting EQ is learned speech restoration. |
| **S10 — [LumaTouch: Speed Ramping & Enhanced Keyframing](https://luma-touch.com/speed-and-enhanced-keyframing/)** | Official **marketing/entitlement** page explicitly advertises a one-time in-app purchase and Creator Pass inclusion, with additional tracks. Retrieved text does not establish Android feature parity or a specific speed-ramp gesture. | Keep powerful controls discoverable without a store detour in Corto. Reject paid unlocks/subscriptions, copied preset assets, implied track-count guarantees and claims that this page documents a complete Android workflow. |
| **S11 — [Blackmagic Design: DaVinci Resolve training](https://www.blackmagicdesign.com/products/davinciresolve/training)** | Official **desktop Resolve** training index describes an Editor's Guide covering editing, mixes and delivery, alongside automatic transcription. This review checked the index, **not** the downloadable manuals or exercise assets; it is curriculum context rather than interaction proof. | Teach an end-to-end edit → mix → delivery workflow in small local steps. Reject desktop workspace density, automatic transcription, and reusing training media without separate rights review. |

**Research limits:** S8/S11 are supporting platform/curriculum references; S10 is deliberately retained as a paywall warning, not workflow proof. S1–S7/S9 supply the concrete interaction evidence across timeline/layers, animation, audio, captions, color and safety. No competitive superiority, universal availability, benchmark or accessibility claim is made. Two guessed legacy URLs returned 404 (Adobe's old `setting-auto-save-preferences` URL and KineMaster `/features/export`); neither is a citation or evidence. No unverified competitor comparison is added.

### Studio transition research (2026-12-01)

- [CapCut's documented desktop transition workflow](https://www.capcut.com/features/how-to-add-transitions-to-a-video-capcut-workflow)
  places effects at adjacent joins, edits their duration, and reviews the join
  with sound and in exported output. It names dissolves, wipes and motion
  transitions. This is documentation research, not a competitor-device test
  or a claim about Android availability, pricing or performance.
- [Media3 multi-asset editing](https://developer.android.com/media/media3/transformer/multi-asset)
  uses a shared `Composition` for `CompositionPlayer` and Transformer. Studio
  must verify its actual two-video paused-seek path, rather than treating API
  support as evidence that transitions preview correctly.
- In [androidx/media#3541](https://github.com/androidx/media/issues/3541), the
  maintainer explicitly states that `MultipleInputVideoGraph` does not support
  seeking and directs clients to the newer frame-processor pipeline. A
  closed upstream issue therefore does not mean Studio's old graph is fixed.
- The [official Media3 release notes](https://developer.android.com/jetpack/androidx/releases/media3)
  list1.11.1 as stable and1.12.0-rc01 (2026-11-25) as the current release
  candidate; the latter's Transformer artifact was verified in Google's Maven
  repository. Choosing that supported pipeline for this debug slice is not
  a stable-library or production-readiness claim.
- The user explicitly selected real cross-dissolve, wipe-left and slide-left
  with source handles and unchanged timeline length. The Studio controls
  expose the join, type, numeric duration, exact supported maximum and removal.
  An overlong duration stays invalid until the user edits it or explicitly
  chooses the maximum. No competitor assets, transition packs or UI artwork
  are imported. Audio retains the existing cut; automatic audio crossfades
  and general transition-pack support are not part of this slice.

## 3. Fixed visual system

### Creative catalogue research (2026-12-07)

The user's explicit Studio request adds12 transition styles and15 deterministic
video effects plus6 original color recipes. Public documentation, not a
competitor-device benchmark or popularity ranking, guided the selection:

- [Adobe transition overview](https://www.adobe.com/creativecloud/video/post-production/transitions.html)
  identifies cuts as the common baseline and describes dissolves, fades,
  wipes and special-effects zoom/distortion/spin families.
- [CapCut transition tools](https://www.capcut.com/tools/video-transition)
  documents fade, slide, zoom/spin, blur categories and explicit Apply then
  preview/export. No layouts, assets, transition templates or AI recipes are
  copied; Corto's versions are original bounded shader operators.
- [CapCut effects/filter tools](https://www.capcut.com/tools/video-effect-and-filter)
  distinguishes color/mood filters from motion/texture effects and explains
  strength adjustment for social-video workflows.
- [CapCut effect categories](https://www.capcut.com/template/effects)
  lists glitch, retro, neon/light and film-grain concepts. Its template/AI/
  entitlement claims do not authorize Corto dependencies or copied packs.
- [Split-screen composition reference](https://www.capcut.com/create/split-screen-effects-multi-frame-videos)
  distinguishes grids, side-by-side and split-focus from PiP. Corto's
  per-clip grid/triptych styles repeat one source; different-source assembly
  remains the existing manual overlay workflow, not a new multi-decoder promise.

These are commonly documented families suited to short-form editing, not
a verified top10/top15 Instagram/TikTok usage chart. No platform integration,
learned blur/person tracking, proprietary branded look or universal hardware
claim is introduced. Source-handle timing/audio policy remains unchanged.

### Palette and semantic roles

Use the existing XML resource names and DayNight semantic roles. Do not recolor the kit, enable wallpaper-driven dynamic color, substitute competitor colors, or use effect-preview pixels as UI colors.

| Fixed token | Hex | Role |
|---|---|---|
| Coral | `#FF5B3A` | Primary action fill, decorative editing spine; **ink** foreground |
| Coral Deep | `#C2391B` | Small accent text and meaningful accent strokes on cream |
| Sun | `#FFC93C` | Keyframe diamond fill, local emphasis; ink foreground and boundary on light surfaces |
| Ink | `#1F1A33` | Light-mode foreground, dark background |
| Ink Raised / Ink High | `#2A2440` / `#3A3452` | Dark panels and secondary surface |
| Cream | `#FFF4E6` | Light background, dark-mode foreground |
| Muted / Muted on Ink | `#5A5470` / `#B7B1CC` | Secondary readable text |
| Outline day / night | `#7D7792` / `#8C86A0` | Control boundaries, not ordinary small text |
| Light surface variant / container / high | `#F5E8D6` / `#FBEEDD` / `#F6E8D5` | Nested inspector/list surfaces |
| Dark container high | `#322C4A` | Raised nested panel |
| Outline variant day / night | `#E2D6C6` / `#3A3452` | Decorative separators only |
| Primary container day / night | `#FFD6CE` / `#7A2A1A` | Selected background; on-colors ink / `#FFD6CE` |
| Secondary container day / night | `#FFEFC4` / `#5C4A12` | Secondary badge; on-colors ink / `#FFEFC4` |
| Error day / on-error | `#B3261E` / `#FFFFFF` | Explicit failure, with icon and words |
| Error night / on-error | `#FFB4AB` / `#690005` | Equivalent dark failure state |

**Contrast contract:** normal text ≥4.5:1; large text ≥3:1 (at least 18pt regular or 14pt bold under the applicable test convention); meaningful controls, focus/selection boundaries and non-text graphics ≥3:1 against adjacent surfaces. Prefer 4.5:1 for all editor text rather than exploiting the large-text exception. Every composite/pressed/disabled/focused state still needs its own review.

Local WCAG sRGB relative-luminance calculations on the opaque token pairs yield: ink/cream **15.42:1**, ink/coral **5.43:1**, ink/sun **10.90:1**, Coral Deep/cream **4.96:1**, muted/cream **6.58:1**, muted-on-ink/ink **8.11:1**, day-outline/cream **3.93:1**, night-outline/Ink Raised **4.23:1**. These are token calculations, not measured screen results.

**Important correction to naive palette use:** coral/cream is only **2.84:1**. Coral alone cannot mark a meaningful selected edge, playhead or icon on cream. Add an ink boundary and shape/label, or use Coral Deep. Sun likewise requires an ink boundary on light surfaces. White on coral is not approved body/button text. Pale outline-variant cannot be the only input/focus boundary. Timeline content may be arbitrary footage: place handles, captions and controls on opaque backing or dual contrasting outlines, not directly on unbounded imagery.

### Type, geometry and brand restraint

- **Views, not Compose:** retain XML/Material Components and the existing `Theme.Corto`; this is not a toolkit migration. Existing IDs, lifecycle state, permissions, package identity and source grants must survive later UI work.
- Nunito Black display **57/64, 45/52sp** is for rare empty/onboarding moments; Nunito ExtraBold **36/44, 32/40, 28/36, 24/32sp** for display/headings; Nunito Bold **22/28sp** for app bars/dialog titles. Dense editor screens normally use the 22sp title, not a giant hero.
- Nunito Sans Bold **16/24 and 14/20sp** for section titles; Regular **16/24, 14/20, 12/16sp** for body; Bold **14/20sp** for main labels; SemiBold **12/16, 11/16sp** for compact supporting labels. Important values, errors and actions must not depend on 11sp text. Use stable-width time fields without assuming the bundled font provides tabular numerals.
- Fixed rounded shapes: **12dp** buttons/fields/selection trays, **20dp** cards/inspector surfaces, **28dp** dialogs/large sheets. Timeline rectangles may remain nearly square internally for accurate temporal reading; rounding must not obscure true endpoints.
- Base spacing **4/8/12/16/24dp**. Minimum target **48 × 48dp**, including track actions, keyframe navigation, handles and transport; a 24dp visible icon can sit in that target. Overlapping hit regions must have deterministic ownership or open a chooser.
- Light and dark use the same hierarchy. Video inspection has a neutral ink-backed stage in both modes; do not make a warm UI backdrop part of the rendered media. Keep system bars/cutouts/IME and gesture navigation insets clear.
- Use the unchanged logo at least **96dp** wide with clear space where a logo is appropriate, not as a persistent preview overlay. At most one supplied mascot per screen, **UI only**, for meaningful empty/recovery/done states. Never silently insert it into exports or make it a sticker asset. Preserve offline font notices and require brand/distribution clearance.
- Storyboard/demo media must be newly authored, rights-cleared original shapes, text, synthetic tones or consented recordings. Do not copy competitor UI artwork, templates, music, icons, thumbnails, training footage or mascots.

## 4. Interaction and rendering contract

1. **One edit meaning:** future preview and export consume the same versioned edit graph, parameter order, interpolation, typography/shaping, alpha/blend rules, color policy and audio timing. Preview resolution may differ; edit semantics may not. A draft-preview badge describes quality reduction, not a secret different effect. If a node cannot export, do not approve it as supported.
2. **Integer microsecond timebase:** source positions, project positions, durations, keyframes, caption cues and audio automation retain integer microseconds. Display frames/timecodes are views, never the canonical storage clock. Show project versus source time explicitly. Frame stepping uses actual supported frame boundaries; never accumulate rounded milliseconds or treat pixel positions as time.
3. **Honest current trim:** while sample-copy is the only supported output, retain requested and effective GOP-aligned bounds, approximate-preview labeling and explicit confirmation. Do not label it frame-accurate or replace effective output bounds with the user's requested values. Future precise rendering is a separate capability gate.
4. **No silent fallback:** unsupported codec/HDR/profile, missing font/media, unavailable DSP, invalid LUT, insufficient transition handles, out-of-range keyframes or resource failure gives a specific explanation and reversible choice. Never silently drop layers, flatten HDR to SDR, replace interpolation, omit captions, substitute an effect/font, or change FPS/resolution to make export succeed. Preview-only proxy failure may offer original playback explicitly, without altering output.
5. **Command confidence:** every accepted edit has a reversible command and durable acknowledgement contract. “Saved locally” means durable success, not merely a gesture ended. Failed saves preserve an identifiable last-good revision, keep visible retry/recovery choices and block safety-critical approval if necessary.
6. **Bounded low-end operation:** visible-window thumbnail/waveform tiles, bounded LRU storage, cancellation/coalescing of stale seeks, one authoritative playback clock and bounded decode/render queues. No full-resolution bitmap per clip/frame, full-project waveform allocation, per-frame View hierarchy rebuild, unbounded offscreen layers or simultaneous animated shaders behind the preview.
7. **Quality/performance disclosure:** negotiate actual device capabilities; do not promise 4K/60, HDR, unlimited layers or real-time scopes. Reduce preview sampling/resolution only with a labeled policy; keep original-quality export semantics. Resource failure pauses or refuses with alternatives, never silently disables effects. Scope refresh can be throttled or paused with an explicit stale indicator.
8. **Motion targets, not measurements:** panel transitions 160–220ms, selection emphasis 100–140ms and recovery/done reveal ≤240ms are proposed design targets only. A 60Hz interaction frame budget of ~16.7ms is an aspirational profiling target, not a pass result or playback guarantee. No mascot loops, timeline bounce, sparkling exports or flashing meters. Reduced motion removes travel, scale and decorative animation; retain instantaneous status/focus changes.

### Accessibility across every storyboard

- At **200% text**, reflow inspector rows into value-below-label, wrap actions, and scroll vertically rather than clip. Preserve the preview's usable minimum but allow it to collapse into a still when space is scarce. Avoid fixed-height text containers and horizontal-only hidden actions.
- TalkBack order: project/status → preview description/transport → time controls → selected clip/layer → tool controls → commit/cancel. Announce selection, save failure, validation and completed jobs politely; throttle continuous scrub/meter announcements. Do not narrate every frame.
- Every drag, pinch, hold or two-finger gesture has a named action alternative: select/start/end fields, step earlier/later, move up/down, zoom in/out/reset, compare toggle and keyframe time/value list. Expose range, unit, value and enabled state; small handles need 48dp virtual/accessibility targets.
- Do not mirror temporal direction or numeric time entry merely because text is RTL. Correctly shape RTL/Unicode text, place cursor and cue labels, and explain reading order independently of media coordinates.
- Preserve visible keyboard/switch focus, Back behavior, touch exploration and focus return after dialogs. Do not put trim handles inside Android system-edge gesture zones. Color, sound or haptic feedback alone is never the only status cue.

## 5. Original storyboards

All dimensions below are **design proposals** for a compact **360 × 800dp usable content area before system insets**. They are starting constraints, not screenshots, pixel-perfect implementation instructions or tested layouts. Larger displays can use a two-pane arrangement at approximately **600dp available width**, subject to font scale; narrow/landscape windows use available-size behavior, not device-name assumptions. Each storyboard must pass the common accessibility contract above.

### D1 — “The cutting desk”: editor, trim and animation

**Composition:** 56dp top bar with Back, single-line project name plus saved-state summary, and labeled Export. Below, a 360 × ~220dp ink stage centers the project's actual aspect rectangle with safe-area toggle; letterboxing never changes canvas size. A 48dp transport row contains play/pause, project time and previous/next frame. A 48dp time ruler/zoom row anchors a thin **ink-edged coral spine** through a ~176dp timeline viewport; 56dp contextual tool tray sits above a ~96dp scrollable inspector. Remaining height absorbs spacing; large text makes the inspector scroll or expands a sheet.

```text
‹  Paper sunset        Saved locally     Export
┌──────────────── ink stage ────────────────┐
│          original geometric scene        │
│               safe frame                 │
└──────────────────────────────────────────┘
  ◀ frame       Play       00:04.200    frame ▶
 Zoom −          ruler + playhead          Zoom +
 V1   [ A ┃ selected clip ┃ ]   [ B ]   gap
 A1   [       linked source audio        ]
 Trim  Split  Move  Text  Audio       More
 Start [00:01.000]  End [00:06.000]  Ripple: Off
```

**Beat A — choose:** selected clip has an ink boundary, handles and “Selected: clip name”; neighbors remain recognizable. Empty timeline shows Import and one UI mascot, not a fake rendered example.

**Beat B — act:** drag body to scrub, drag handle to trim, pinch timeline to zoom around playhead. Snapping is an explicit switch and announces the snapped edge; provide ±frame/time fields and a visible zoom control. Reorder requires a deliberate grab/action, not an ambiguous scrub. Delete offers named **Leave gap** or **Ripple close** semantics and previews affected downstream items before commit; linked audio policy is visible.

**Beat C — inspect:** animation opens a per-property lane, not an unexplained global diamond. An outlined diamond means no keyframe here; a sun-filled, ink-outlined diamond plus “Keyframe at playhead” means one exists. Previous/Add-or-update/Next are 48dp targets. A list exposes time, value, interpolation, copy/delete/retime, with clear source/project anchoring after speed changes. Editing a static value does not secretly enable animation.

**States:** loading tiles use plain placeholders without blocking timing edits; unavailable media is a named offline placeholder; invalid trim gives inline error; current sample-copy review explicitly shows requested/effective bounds and approximate preview. Undo/redo labels name the operation. On save failure, retain “Not saved” with Retry instead of showing a successful check.

**Motion:** inspector replacement crossfade ~160ms target; playhead follows media time without spring easing. Focus returns to the selected control after a sheet closes. Borrow S1/S2/S4's explicit selection/animation, not their layout.

### D2 — “A stack you can read”: layers and transforms

**Composition:** keep the stage, replace the lower inspector with a 28dp-corner sheet starting below transport. Each **≥64dp row** shows type icon, editable name, duration and a textual state summary. Secondary row or overflow holds 48dp visibility, mute and lock actions rather than squeezing three tiny icons beside the name. A numbered vertical stacking rail uses ink lines and discrete sun markers; top/bottom meaning is stated (“Top appears in front”).

**Beat A:** tap a row to outline its preview object and timeline range together. **Beat B:** drag its handle or choose Move forward/back; preview an insertion slot, commit one undoable command. **Beat C:** select Position/Scale/Rotate/Opacity fields and align/fit/fill actions; touch drag/pinch/rotate on stage is a convenience, never the only path.

**States/limits:** hidden, muted and locked are independent, persistent states with labels, not faded thumbnails alone. Locked objects cannot move but can be inspected/unlocked. Multi-selection names the affected count and mixed values. Unsupported composite/layer capacity is explained before adding an unrenderable object; no arbitrary universal maximum is advertised. Transition duration displays available source handles; do not silently shorten. On TalkBack, selecting a row does not steal focus into the preview.

**Motion:** a single ~180ms target insertion transition; no full-stack parallax. Reduced motion uses a stationary insertion line. S1 supplies the mobile independent-layer concept, not its toolbar or asset menu.

### D3 — “Color with a receipt”: adjustments, curves and compare

**Composition:** stage with labeled **Before / After** toggle; no hold-only compare. Inspector tabs **Adjust / Curves / Looks** wrap or become a vertical list at 200%. Each adjustment has a 48dp stepper/slider, signed numeric value, unit where meaningful and local Reset. Curves expand into a ~240dp square with named Master/Red/Green/Blue channels and a selected-point list below; scope is collapsible and labeled with working/output color policy.

**Beat A:** open Adjust with neutral values and an “Applied to selected clip” breadcrumb. **Beat B:** scrub a value, see the shared renderer update, then compare without losing the candidate. **Beat C:** add/move/delete a curve point using touch or input/output numeric controls; Reset this channel and Reset all have distinct labels. Looks are original deterministic presets with an intensity value, not copied commercial filters.

**States/limits:** imported LUT identifies supported dimensions/format and assumed input space; invalid/mismatched LUT is rejected with a reason, not applied as an arbitrary look. Do not promise HDR/scopes before qualification. A paused or reduced-refresh scope says so. If an effect is too expensive to preview, disclose the limitation and explicit options; do not replace it with a different look. Compare has the same output transform and only bypasses the selected adjustments.

**Accessibility/motion:** channel names, line patterns and value tables supplement color. Compare announces “Original adjustments bypassed” or “Edited”; it does not flash repeatedly. Use a short ~120ms target UI state transition, no animated hue wash. S5 informs curve mental models, not a desktop control-panel clone.

### D4 — “Words on a rail”: manual subtitles

**Composition:** two-mode **Cues / Style** inspector. Cues shows ≥72dp cards with cue number, Start/End fields and editable text; an overlap/error message expands the card. The stage shows the actual shaped subtitle inside optional safe-area guides. The caption timeline lane shares the editor ruler. Add cue, Split cue and Import SRT/WebVTT are explicit actions; no microphone, “Generate” or auto-caption entry point.

**Beat A:** author text or import a local sidecar; preview an import summary with encoding/time-format errors, overlaps and unsupported styling. **Beat B:** set cue timing via handles or exact fields; split at playhead only when inside the cue. Merge and overlap resolution name which text/timing survives. **Beat C:** apply style to this cue or all selected cues with a visible scope summary; inspect line breaks in the actual canvas, not just a list.

**States/limits:** preserve text during rotation, IME resize, Back and process recovery; closing the keyboard is not discarding the cue. Missing glyph/font never becomes a silent substitution: identify affected text and require explicit font choice, preserving original metadata. Batch changes remain undoable. Imported styling losses are explained before acceptance.

**Output:** choose **Burn into video** or **Save subtitle file** with format and destination. SRT cannot preserve the entire style design; show the concrete loss summary. Do not offer embedded captions until supported. Sidecar selection does not imply subtitles were burned in. Source language labels are manual metadata, not language detection or translation.

**Accessibility/motion:** announce cue number/time/error, not the entire transcript on each movement. RTL shaping and large font lines get dedicated review. Selected-cue reveal is a ≤160ms target or immediate under reduced motion. S6 supplies output separation, not speech processing.

### D5 — “Mix in context”: multitrack audio and recording

**Composition:** preview can collapse to a 96dp still to give the waveform room. A 48dp transport/explicit Loop selection row sits above ≥64dp audio tracks. Selected track opens **Clip gain / Envelope / Fades**; time-varying envelope is a separate named mode. Meter has numeric peak/clip text, not color-only bars. The scene uses original synthetic tones or rights-cleared user media.

**Beat A:** audition one selected region without changing the project's export range. **Beat B:** set whole-clip gain in dB; open envelope to add/select points with time and dB fields. Four-point manual speech ducking is available only as authored automation, not voice analysis. **Beat C:** compare bypass, adjust fades and replay; clipping protection/normalization policies state whether they alter output and require explicit confirmation.

**Voiceover substate:** Record opens a permission rationale only after user action. Count-in has visible/text alternatives; show armed track, selected input capability, monitored/not monitored state and ongoing duration. Interruption stops safely, preserves the recoverable take and offers Keep/Retry/Discard; never auto-resume capturing. Permission denial leaves local import available. No microphone permission is assumed in the current app.

**States/limits:** unavailable waveform says “Waveform loading” while audio timing remains authoritative; waveform peaks are not invented as decorative art. Mute, solo and output clipping are distinct. Latency compensation is explained and qualified rather than claimed zero-latency. DSP support is explicit; no learned noise cleanup, stems, TTS or voice cloning.

**Accessibility/motion:** meters do not generate live-region chatter; expose last peak on demand. Point editing has previous/next and numeric alternatives. Envelope UI transitions ≤160ms target; no pulsating full-screen recording animation. Borrow S3's gain/envelope distinction and S9's audition model, not AUv3.

**Approved bounded M3 sound-lane contract (2026-11-02):** source On/Muted radios
and gain form one card; one local music asset, source-trim rail, project placement,
gain and independent fades form another. Adaptive action grids retain ≥48dp
targets and real radio controls at 200%/RTL. One-decimal time summaries are
presentation only; exact microseconds and milli-dB survive binding untouched.
Precise inputs and technical mix details are secondary. There are no waveforms,
animated meters, envelopes, normalization, recording or music-library controls.

Music admission is restricted to seekable ISO M4A containing AAC-LC at 48 kHz,
mono/stereo. Request-bound SAF selection and pending grant/probe metadata remain
separate from accepted project content. Review/Apply/Cancel preserves invalid raw
input, operation identity and stale/failed saves; removing music is metadata-only,
including when both media assets are unavailable. A measured sample-peak receipt
names project time/channel and clipping count. Clipping settings may be saved,
but listening/export are blocked, without implicit limiting. Explicit audition
uses the same reviewed export mix over a still image, not moving A/V parity.
Any raw edit, navigation, focus/lifecycle interruption or new operation stops it;
there is no automatic resume. These are implementation/verification requirements,
not new passing-device or physical qualification claims.

### D6 — “Your cut is still here”: projects, recovery and relinking

**Composition:** project cards on cream/ink surfaces, 16dp margins, 20dp corners; title, last **durable** saved revision/time, media availability and export status. A single 28dp recovery card precedes the list when needed: “Editing restored · export interrupted.” One small UI mascot may soften the empty/recovered state without replacing diagnosis.

**Beat A:** reopen last valid local draft. **Beat B:** if media access was revoked, name each missing source and offer Locate replacement, Retry access or Leave unavailable. **Beat C:** show a relink comparison: source identity/duration plus requested/effective trim reconciliation before confirmation; do not guess a file from its display name.

**States:** pending save, saved, failed save, recoverable journal, unsupported newer schema and invalid/corrupt draft are distinct. Preserve last-good data and offer a named local recovery choice; never reset to an empty project behind “Recovered.” Project deletion names metadata versus original media and active-job consequences. Sharing/portable archives, when scheduled, disclose whether media is included.

**Export recovery:** interrupted jobs retain approved revision/destination context but do not restart silently. Partial destination cleanup has **succeeded / failed / provider unavailable** states; a failed cleanup exposes exact destination access/retry guidance rather than claiming the file is gone. “Retry export” creates a deliberate approved action with stale-destination checks.

**Accessibility/motion:** read the problem before the remedy; focus the recovery heading once, not every reopen. Explicit Restore/Keep current choices replace countdowns. A ≤220ms target reveal is optional; no confetti on recovery. S7 inspires recognizable versions, but Corto requires mobile transactional durability beyond periodic desktop autosave.

### D7 — “An export you can trust”: approval, progress and output

**Composition:** a scrollable summary card with thumbnail, exact revision and **range → geometry → timing → codec/color → audio → subtitles → destination** in that order. Show only supported settings. A pinned footer contains Review changes/Cancel and a labeled **Choose destination / Export** action, with safe insets and ≥48dp targets.

**Beat A — validate:** show supported output and requested/effective range; current sample-copy mode explicitly states GOP-aligned bounds and narrow SDR/AVC/AAC restrictions. A future graph renderer names unsupported nodes before destination selection. Resolution/FPS estimates never become capability promises.

**Beat B — approve:** confirm immutable edit revision, all warnings, actual range and output choices; choose a fresh authorized Android destination. If edits, media identity, capability or grant changes invalidate approval, explain what changed and require re-review. No silently changed preset, replaced source or coerced SDR export.

**Beat C — run:** stage-specific progress (“Validating”, “Writing”, “Finalizing”), destination and background-job status. Use indeterminate progress where totals are unknown; show percentage only from meaningful completed work, ETA only when defensible. Cancel asks once where needed, then says “Cancelling”; do not report Cancelled before execution and cleanup reach their real outcomes. Keep progress accessible in the foreground-service notification and return path.

**Beat D — finish:** “Saved to …” only after successful finalization; offer Open and later Android share-sheet action only when supported. Cancellation/failure displays cleanup status and leaves the draft intact. No compulsory end card, mascot overlay, upsell, watermark removal fee, direct social login or auto-upload.

**Accessibility/motion:** announce stage changes, not every percent. Export footer reflows into stacked buttons at 200% and never covers error text. Done icon/check reveal ≤240ms target, static under reduced motion. S6 informs caption output decisions; current storage/output behavior must remain authoritative over inspiration.

## 6. Feature-family design mapping: F01–F75

This table covers every historical ID, including excluded targets. It is an **interaction mapping, not a scheduling/status change**. A candidate or “future” cell remains behind roadmap/capability gates; the absence of an AI label in a historical name does not authorize implementation. D1–D7 define shared presentation, and section 4 defines the common correctness contract.

| IDs | Design mapping / allowed boundary |
|---|---|
| **F01, F02, F03** | D1/D2: non-destructive clip commands, explicit gap/ripple/link semantics, multitrack selection and time/zoom/undo context. Preserve current approximate/GOP-range disclosure until a precise renderer is qualified. |
| **F04, F05** | D2: named transform fields, fit/fill/alignment, source orientation and canvas ratio; solid/image/background variants only when renderer supports them. State cropping and canvas/output geometry explicitly. |
| **F06, F07** | D1 animation lane: per-property keyframes, source/project anchoring, copy/delete/retime and labeled easing. Original editable deterministic presets only; no imported competitor animation assets. |
| **F08** | D1/D2: transition duration/handle availability, explicit short-clip conflict and reversible choice; never silently shorten a transition. |
| **F09, F10** | D1/D5: speed curve versus constant speed, pitch policy, reverse/freeze/still extraction, affected duration and audio consequences. Show bounded preparation/progress/cancel; no claim that duplication is genuine optical flow. |
| **F11** | Candidate only: genuine **deterministic** flow/motion processing would require separate evidence and resource review; learned interpolation is excluded. No “smooth slow motion” button or M1–M5 commitment inferred here. |
| **F12, F13** | D2: editable mask path/feather/invert and explicit chroma sampling/threshold/spill controls with zoom and numeric alternatives. No AI subject extraction disguised as masking/keying. |
| **F14, F17** | **Excluded guards:** no subject segmentation/cutout or subject-aware auto-reframe UI. Manual crop/canvas belongs to F04/F05, not a renamed AI workflow. |
| **F15, F16** | Unsatisfied candidates: any deterministic tracking/stabilization needs a separate accuracy/crop/lost-target correction and resource plan. Manual keyframe placement remains F06, not evidence that object tracking exists. No AI or inferred schedule. |
| **F18, F19, F20** | D3: original filters, reversible adjustments, named curves/HSL/LUT/scopes with explicit color policy; compare/reset/point-table accessibility. Reject unsupported HDR/LUT without hidden conversion. |
| **F21, F22** | D2/D3: ordered deterministic effect stack, opacity/blend labels and bypass; preview/export share color/alpha math. No lookalike competitor preset pack. |
| **F23, F24** | Deferred beyond M5 per matrix: deterministic enhancement/manual portrait candidates only; no learned denoise/upscale/relight/portrait analysis, biometric profile or “beautify AI” entry point. Original-strength compare and reset if later scheduled. |
| **F25, F26, F27** | D2/D4: rich text/Unicode/RTL/font rights and explicit fallback resolution, original title presets and rights-cleared user graphics. **Corto mascot stays UI-only**; kit sticker files do not establish an in-video library. |
| **F28, F31, F33** | D4: manual author/import/timing/style/batch/split/merge, SRT/WebVTT limitations, deliberate burn-in or sidecar. No speech engine or implied automatic transcript. |
| **F29, F30, F32** | **Excluded guards:** no automatic word alignment/karaoke, translation/bilingual automation, transcript-driven cut/silence/filler removal. Manual per-word highlighting and bilingual layouts are also not scheduled. |
| **F34** | Candidate teleprompter: local user-authored text, explicit scroll/mirror/readability and interrupted-session recovery; manual speed and accessible pause. No generated script/voice. |
| **F35, F36, F38** | D5: multitrack manual mix, gain/fade/envelope, deliberate recording permission/interruption, authorized unprotected audio detach/extraction. No DRM circumvention or source overwrite. |
| **F37** | D5/local browser if scheduled: searchable rights-cleared originals with author/license/export rights visible offline. No assumed bundled music, paid asset store or network catalog. |
| **F39, F40** | Candidate deterministic onset markers and DSP: distinguish detected/editable marker from manual marker, show algorithm limits; pitch/formant/tempo/pitch-preservation are separate settings with explicit output policy. No AI or automatic creative edit decisions. |
| **F41** | Deferred conventional DSP candidate only; D5 compare/strength and resource/error states if scheduled. Learned noise/speech/echo enhancement remains excluded. |
| **F42, F43, F44** | **Excluded guards:** no source separation, speech synthesis/voice packs, personal voice creation/cloning or supporting consent/profile/download UI. |
| **F45** | Candidate original-preserving still editor: reuse D2/D3 transform/color vocabulary; show photo dimensions, source identity and separate save-copy action. No claim current video import supports photos. |
| **F46, F47** | Deferred deterministic/manual photo/portrait tools only, reversible brush/adjustments and explicit provenance if scheduled. No AI cutout/healing/inpainting/portrait inference. |
| **F48, F49** | **Excluded guards:** no restoration/generative colorization/relighting/fill/expansion/replacement/stylization or disguised “magic” tool. |
| **F50, F51** | Candidates: original collage/cover/layout and deterministic slideshows with explicit output dimensions, replaceable sources, pan/zoom/timing and cover choice. Reuse D1–D3, not competitor template imagery. |
| **F52, F53, F54** | Local versioned templates/content packs only if scheduled and rights-cleared; show editable slots, dependency/version/license errors and local import/export losses. Discovery/sharing/moderated publishing is not permission to add a feed, remote catalog or service. |
| **F55, F56, F57, F58** | **Excluded guards:** no writing assistant, script-to-video, text-to-image or text/image-to-video generation; no disabled teaser tiles or model choices. |
| **F59, F60, F61, F62** | **Excluded guards:** no automatic highlights, avatars, automatic translation/dubbing/lip sync, restyling or generative extension; no model/service requirements hidden in manual editors. |
| **F63** | Deferred deterministic scene-boundary candidate only; visible editable suggestions, accept/reject and no overwritten manual work if separately scheduled. No learned/semantic scene selection. |
| **F64, F65** | D6: durable drafts, last-good schema/version recovery, honest job interruption, safe relink/reconciliation and metadata deletion. Names/folders/archives remain future until supported. |
| **F66, F67** | **Optional cloud NOT scheduled:** no sign-in, sync badge, workspace invitation, collaboration conflict screen, retention promise, network/billing change or backend work. Local tools never depend on these. |
| **F68, F69** | D1/D6/D7: Android-authorized scoped import/grants/copies, provider-specific failure/retry, visible caches/proxies, bounded storage and explicit preview quality. Never remove originals during cache cleanup. |
| **F70, F71** | D7: actual qualified resolution/FPS/bitrate/codec/color capabilities; current narrow SDR policy remains explicit. HDR/high-bit-depth/wide gamut rejects unsupported paths rather than silently flattening; 4K/60 is not promised. |
| **F72, F73, F74, F75** | D7: no compulsory watermark/end card; document destination and supported format, Android save/share only when implemented, no automatic publication. Local offline editing, notices and recovery remain usable; no network/backend/account/model manager added. |

## 7. Design acceptance gates for later implementation

These are required future reviews, **not reported test results**. A prototype or static storyboard cannot pass media correctness or Android accessibility.

| Gate | Required evidence before claiming success |
|---|---|
| Visual contract | Light/dark screenshots for D1–D7 in compact portrait, landscape/resizable and expanded windows; fixed token/type/shape audit; contrast checked for actual composite, focus, selection, disabled and error states. |
| Accessible editing | TalkBack/switch/keyboard traversal and alternatives to every gesture; 48dp target bounds without ambiguous overlap; 200% text, IME/cutouts/system insets and RTL/Unicode fixtures; reduced-motion capture. |
| Temporal correctness | Integer-microsecond round trips, boundary/frame-step tests, zoom invariance, speed/keyframe/caption/audio alignment and undo/recovery without rounded-time drift. |
| Preview/export parity | Independently decoded original synthetic/rights-cleared corpus comparing supported transforms, color, masks, shaping, subtitles and audio; declared tolerances, device/codec profile and unsupported-path errors. Current sample-copy tests do not qualify future rendered graphs. |
| Durability and safety | Save failures/disk pressure, process death, invalid/newer schemas, revoked/stale providers, failed relink, edit during approval, job interruption/cancel/cleanup and last-good recovery; originals unchanged. Never claim safety solely from a toast. |
| Low-end operation | Physical-device memory/cache/thermal/jank and long-media profiling with device/API/media details; bounded queues/cache and cancelled stale work; disclosed preview downgrade; no unmeasured universal layer/4K/HDR guarantee. |
| Scope and rights | No AI/remote calls/accounts/billing or excluded teaser UI; F66/F67 unscheduled; UI-only mascot; original/licensed test assets and template provenance; offline font/license notices and distribution-clearance gate retained. |

**Delivery boundary:** only this new design-review document is owned by this workstream. No app resources, matrix, roadmap, sibling plan, dependency, permission, implementation or commit is changed. The recommendations deliberately preserve the existing honest limited exporter while defining a coherent future manual/deterministic editor.
