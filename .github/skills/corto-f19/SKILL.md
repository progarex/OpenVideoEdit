---
name: corto-f19
description: "Use for Corto F19 exposure, contrast, saturation, reset/compare and future deterministic vignette controls; color working-space decisions, numeric input retention and export patch tests."
---

# F19 - Exposure through vignette adjustments, reset and compare

## Context and prerequisites
- Read [F19 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M3 approves exposure/contrast/saturation only; remaining controls are unscheduled.
- Require F01 persistence and future F69/F70 color-render proof.

## Engineering recipe
1. Specify neutral values, ranges, operation order, working space and clipping behavior.
2. Build three-dial Views inspector with numeric inputs and fine-step accessibility actions.
3. Separate reset-current from reset-supported-adjustments and persistent compare toggle.
4. Keep incomplete/raw numeric text across recreation without changing last valid parameters.
5. Reject nonfinite/range errors and unsupported source color metadata precisely.
6. Persist typed adjustment command before saved acknowledgement.
7. Share evaluation/conversion in preview/export, not platform display-only filters.
8. Keep compare state ephemeral; it must not alter exported graph.

## Test gates
- Neutral ramps preserve expected pixels; extreme controls match documented clamps.
- Establish and check preview/export patch tolerance before approving engine support.
- Test TalkBack units, 200% text, save failure, recreation and original hashes.

## Boundaries
- Do not add highlights, vignette or automatic correction to M3 without scope approval.
- No learned enhancement, model downloads or full-grading completion claim.
