---
name: corto-f31
description: "Use for Corto F31 manual caption styling, batch changes, deterministic wrapping, punctuation edits, cue merge/split and overlap diagnostics with atomic undo."
---

# F31 - Caption styling, batch changes, line breaking, punctuation, merge/split/overlap handling

## Context and prerequisites
- Read [F31 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M4 cue operations/styles only; punctuation is explicit user text editing.
- Require F28 cue DTO/CRUD and F25 shared shaping; F33 is downstream.

## Engineering recipe
1. Define shared styles, per-cue overrides and exact mixed-value state.
2. Implement checkbox multi-selection and a cue-patch change review.
3. Batch edits persist as one reversible atomic command group.
4. Merge only eligible adjacent cues after reviewing gap/timing consequences.
5. Split at user-selected grapheme boundary and explicit time, never inferred word timing.
6. Expose overlap diagnostics with cue navigation/manual correction, not automatic rewriting.
7. Share line wrapping/style resolution and overlap ordering in preview/export.
8. Failed batch save keeps every accepted cue unchanged and retains draft proposal.

## Test gates
- Merge/split/undo/reopen preserves exact text and intended timing.
- Inject batch save failure and prove no partial successful acknowledgement.
- Cover RTL/combining sequences, mixed styles, overlap and export line-break parity.

## Boundaries
- No automatic punctuation, linguistic rewrite, speech alignment or translation.
- Full waveform/timeline enhancements are not prerequisites for base cue repair.
