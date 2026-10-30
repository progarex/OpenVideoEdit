---
name: corto-f22
description: "Use for Corto F22 normal alpha, opacity, premultiplication boundaries, blend-space formulas, zero-alpha selection and analytic RGBA preview/export tests."
---

# F22 - Opacity and documented blend modes with correct alpha/color-space math

## Context and prerequisites
- Read [F22 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M4 schedules Normal alpha only; other modes are post-M5 unscheduled.
- Build compositor primitive independently of F02 layer UI to avoid circular dependency.

## Engineering recipe
1. Define working-space formula and straight/premultiplied conversion boundaries.
2. Specify transparent-RGB and edge-sampling policy.
3. Persist normalized alpha plus mode/version as typed reversible parameters.
4. Build alpha-window preview, numeric percent and fine-step accessibility actions.
5. Keep zero-alpha nodes selectable through labelled outlines/list entries.
6. Reject invalid values/unknown modes without dropping composition nodes.
7. Share exact blending/order/conversion between preview/export.
8. Preserve entered alpha and last accepted graph separately after save failure.

## Test gates
- Alpha 0/0.5/1 over light/dark/color backgrounds matches CPU formula.
- Exported edges meet declared tolerance without double premultiplication/black fringes.
- Test restore/undo, TalkBack percentages and transparent-node selection.

## Boundaries
- Do not advertise complete blend-mode feature from normal-alpha support.
- No hidden advanced mode, preview-only blend or inferred semantic composite.
