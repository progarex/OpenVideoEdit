---
name: corto-f32
description: "Scope-guard only for Corto F32 transcript editing, silence/filler removal and semantic cuts. Reject transcription and automatic cleanup; preserve explicit manual split/delete workflows."
---

# F32 - Editable transcript and reversible silence/filler removal with preview

## Scope guard only
- Read [F32 boundary](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Matrix status is Excluded; no transcription, silence-analysis or semantic editor is scheduled.
- Reversibility/local operation cannot authorize excluded analysis.

## Review procedure
1. Identify transcript-driven cuts, inferred filler words or silence-removal requests.
2. Reject analysis/model/recognition pipelines and automated cleanup commands.
3. Offer only F01 manually selected split/delete with explicit ripple/gap confirmation.
4. Allow F03 waveform navigation without semantic labels or inferred silence ranges.
5. Keep F28 manual caption text independent from clip timing/graph changes.
6. Reject unsupported transcript nodes without destroying recoverable saved data.
7. Ensure imported text is not interpreted as an executable media edit script.
8. Do not propose automatic silence detection as an alternative implementation.

## Enforceable gates
- Assert absence of Edit by transcript/Remove filler/Delete silence entry points.
- Audit dependencies and jobs for speech/semantic/model/silence-analysis additions.
- Test caption edits cannot mutate clip timing; cuts require explicit user selection.

## Allowed boundary
- Manual waveform usability improvements do not include automatic cleanup.
- Preserve microseconds, originals, AtomicFile recovery and exact rejection errors.
