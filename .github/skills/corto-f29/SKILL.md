---
name: corto-f29
description: "Scope-guard only for Corto F29 real word timestamps, forced alignment and karaoke highlighting. Reject automatic word alignment; manual per-word highlighting is also unscheduled."
---

# F29 - Real word timestamps and karaoke highlighting robust to transcript edits

## Scope guard only
- Read [F29 boundary](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Matrix status is Excluded; no alignment implementation or later phase is authorized.
- Manual per-word highlighting receives no scheduling through this skill.

## Review procedure
1. Identify speech-derived word timing, forced alignment or spoken-word highlighting requests.
2. Reject model/aligner/token-confidence acquisition and hidden transcript analysis.
3. Offer F28 manual whole cues and F31 explicit cue-level edit operations.
4. Keep external text user input; never claim Corto generated word timing.
5. Report unsupported word-timing import constructs instead of inventing or discarding timestamps.
6. Reject unsupported word-animation nodes while preserving recoverable saved originals.
7. Ensure manual text changes cannot silently trigger alignment or alter clip timing.
8. Record scope rejection without implementation packages, model suggestions or scheduling.

## Enforceable gates
- Assert no Karaoke/Auto-align/Highlight spoken word UI or accessibility/deep-link action.
- Audit assets/dependencies for forced aligners, recognition, weights and inference services.
- Test unsupported-format diagnostics and unchanged manual cue semantics after edits.

## Allowed boundary
- User-selected whole-cue splits remain ordinary cue editing.
- Whole-cue display does not promise individual-word speech synchronization.
