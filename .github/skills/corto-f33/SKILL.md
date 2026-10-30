---
name: corto-f33
description: "Use for Corto F33 SRT/WebVTT text-cue import/export, subtitle parser diagnostics, sidecar versus burn-in, timestamp rounding and bounded format round-trip tests."
---

# F33 - SRT/WebVTT import/export and burn-in with format limitations

## Context and prerequisites
- Read [F33 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M4 schedules SRT/documented WebVTT text-cue subset and burn-in.
- Require F28 cue DTOs, F25 shaping and F68 SAF; F31 batch repair is optional.

## Engineering recipe
1. Specify encoding, markup, timestamp precision and unsupported construct policy.
2. Parse bounded documents into cue DTOs with line/cue-level errors.
3. Build import receipt separating accepted cues, warnings and blockers.
4. Review duplicate numbering/mapping before one atomic import; empty import never clears cues.
5. Offer Sidecar and Burn into video as distinct named format/destination choices.
6. Serialize supported cues with deterministic rounding and explicit style losses.
7. Burn in through shared text renderer; do not capture preview UI.
8. Use fresh owned destinations and preserve exact URI diagnostics on write/cleanup failure.

## Test gates
- Supported text/timing round-trips with <=1 ms timestamp rounding.
- Fuzz invalid UTF/timing/markup/oversized files; no unsupported construct disappears silently.
- Test cancelled picker, revoked grants, original hashes and refused cleanup on API 29/36.

## Boundaries
- No speech recognition, forced word alignment, translation or generated captions.
- Preserve source subtitle files and service ownership for video export.
