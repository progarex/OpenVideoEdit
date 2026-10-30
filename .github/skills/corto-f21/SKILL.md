---
name: corto-f21
description: "Use for Corto F21 deterministic blur/glow/glitch/film/distortion/lighting effects, ordered stacks, bypass, procedural seeds, scratch-texture budgets and render parity."
---

# F21 - Original blur/glow/glitch/film/distortion/lighting effects and stacks

## Context and prerequisites
- Read [F21 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; no existing effect catalogue or renderer.
- Require F19 pipeline; geometry/alpha operators additionally use F04/F22 contracts.

## Engineering recipe
1. Choose original/licensed deterministic effects and explicit per-effect parameter schemas.
2. Version operator order, random seeds and time-dependent semantics.
3. Bound stack depth, texture dimensions and intermediate-memory cost.
4. Build numbered recipe-stack tiles with labelled reorder/bypass/numeric controls.
5. Reject unsupported cost or node versions before output selection.
6. Persist stack changes and inverse commands without overwriting source media.
7. Evaluate procedural time from project timestamps, never wall clocks.
8. Use shared preview/export operators and report exact failed effect without silent bypass.

## Test gates
- Repeated procedural exports match deterministic reference within codec tolerance.
- Verify reorder noncommutativity, bypass/undo/reopen and node-version rejection.
- Exercise texture-budget failures, cancellation, TalkBack reorder and reduced motion.

## Boundaries
- No copied proprietary pack, model effect or silently degraded export.
- F06 animation/F18 recipe reuse remain independent enhancements.
