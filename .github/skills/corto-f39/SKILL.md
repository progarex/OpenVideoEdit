---
name: corto-f39
description: "Plan Corto F39 classical beat/onset detection, rhythm markers, spectral flux, manual marker correction and synchronized edit review. Use for beat analysis, onset timing, rhythm snapping or non-AI audio analysis; unscheduled beyond M5."
---

# F39 Classical rhythm markers

## Trigger and prerequisites
- Use for beat detection, onset candidates, marker editing or rhythm-aligned cuts.
- Read [F39 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only now; F39 is unscheduled beyond M5, not included in M3 music.
- Require F03 time mapping, F35 PCM access, F64 persistence and F68 grants before approved implementation.

## Feature procedure
1. Define source fingerprint, rangeUs, algorithmVersion and candidate/manual marker provenance.
2. Specify bounded PCM decode and deterministic spectral-flux/energy onset analysis; keep tempo hypotheses uncertain.
3. Design Corto pulse-ribbon Views plus a timestamp list with add/move/delete/audition and TalkBack actions.
4. Separate unaccepted candidates from acknowledged manual markers; parameter changes cannot overwrite the latter.
5. Journal analysis ownership separately from immutable export approvals; killed scans become interrupted.
6. Require explicit review before any optional F01 cut command; F52 alignment is optional, not a prerequisite.
7. Preserve old marker schemas and source originals; relinking invalidates analysis only after explicit review.

## Tests and gates
- Test impulses within one analysis hop, silence, irregular tempo, stereo cancellation and repeat determinism.
- Test revoked grants, cancel and ten process-kill cycles with exact accepted-marker preservation.
- Verify audition on-device; verify future rendered cuts by independent decoding within one frame.
- Record hop size, bounds, thermal measurements and unresolved tempo ambiguity; no invented passing evidence.

## Boundaries
- No learned models, source separation, speech meaning, downloads or automatic unreviewed editing.
- Do not add a renderer or network/account path under this skill; follow the shared roadmap gates.
