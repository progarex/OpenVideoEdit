---
name: corto-f23
description: "Use for Corto F23 deterministic-only denoise/resample/deblur/relight/flicker feasibility and honest quality comparison. Post-M5 unscheduled; learned enhancement, upscaling and relighting remain excluded."
---

# F23 - Distinct denoise, enhancement, upscaling, deblur, relight, flicker reduction

## Context and prerequisites
- Read [F23 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Manual/deterministic candidates only, post-M5 unscheduled; no quality promise.
- Require F19 color and bounded F69/F70 temporal/resource contract.

## Engineering recipe
1. Select a narrowly named classical operation with independent feasibility criterion.
2. Reject any learned weights, inference, semantic relighting or detail-reconstruction claim.
3. Version kernel/window/interpolation, edge policy and source provenance.
4. Build equal-scale evidence loupe with actual dimensions and static comparison.
5. Name ordinary resize Resample; disclose noise/detail and motion artifacts.
6. Bound temporal windows and invalidate caches after source/timing/geometry changes.
7. Share deterministic operator/timestamp behavior in preview/export.
8. Stop without shipping recommendation if quality/resources fail agreed thresholds.

## Test gates
- Report operation-specific noise/detail/flicker metrics plus time/RAM/thermal measurements.
- Verify neutral/no-op and repeated deterministic output.
- Audit dependencies/assets for models; test oversized-window rejection and owned-cache cleanup.

## Boundaries
- No generic magical Enhance button, automatic scheduling or silent quality fallback.
- Learned processing stays excluded permanently, not deferred beyond M5.
