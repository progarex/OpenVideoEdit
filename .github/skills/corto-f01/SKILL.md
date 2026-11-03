---
name: corto-f01
description: "Plan or engineer Corto F01 non-destructive trim, split, reorder, duplicate, delete, replace, merge, ripple and gap commands. Use for clip graph, source-time mapping, sequence migrations and reversible cut tests."
---

# F01 - Non-destructive trim, split, reorder, duplicate, delete, replace, merge, with explicit ripple/gap semantics

## Context and prerequisites
- Read [F01 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M1 distribution remains gated, but signing/release/CI do not block internal development.
- Durable sequences, reversible commands and a bounded shared Media3 SDR renderer already exist. Read current evidence before rebuilding them; do not infer generalized editing from that subset.

## Engineering recipe
1. Define stable source/clip/sequence IDs and end-exclusive integer-microsecond intervals.
2. Migrate one-clip metadata with preserved original/migration copies and AtomicFile verification.
3. Implement each command with validation and an exact inverse; split cannot create empty clips.
4. Persist explicit gap/ripple policy; merge only reviewed adjacent compatible ranges.
5. Build Views cut-ticket review, numeric split and accessible Move earlier/later actions.
6. Route replace through grant/metadata confirmation and shorter-source trim review.
7. Evaluate the immutable sequence in shared preview/export; keep full-GOP copy narrowly eligible.
8. Acknowledge only durable command success; retain failed proposal and last accepted graph.

## Test gates
- Ten clips migrate/reopen; 100 undo/redo operations reproduce exact graph.
- Decode order/cuts within one frame; long A/V offset <=50 ms on qualified corpus.
- Exercise failed saves, missing sources, process loss and unchanged original hashes.

## Boundaries
- No Activity-owned exporter, destructive media edits, silent ripple or fake frame accuracy.
- No AI, Compose/Room rewrite, account/network/payment dependency or app-ID change.
