---
name: corto-f15
description: "Use for Corto F15 conventional nonlearned region tracking, graphic attachment, loss/confidence indication, manual corrections and reviewed trajectory parity; no recognition or identity profiles."
---

# F15 - Motion/object tracking, attachable graphics, loss indication and correction

## Context and prerequisites
- Read [F15 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; classical user-selected region tracking only.
- Require F04 coordinates and F01 source/time mapping; F11 flow is optional.

## Engineering recipe
1. Select a bounded user ROI and evaluate nonlearned correlation/features or classical flow.
2. Define confidence/loss thresholds and reviewed stop/hold behavior.
3. Store fingerprint, algorithm/version, trajectory samples and manual correction anchors.
4. Build breadcrumb trail with explicit lost gaps plus numeric region/position list.
5. Require manual reacquisition after loss; never infer identity on re-entry.
6. Attach an existing F25/F27 node through explicit transform composition.
7. Export reviewed trajectory data without undisclosed retracking.
8. Invalidate stale analyses on source/timing/geometry changes; clean only owned intermediates.

## Test gates
- Known translation meets declared pixel tolerance and designed occlusion is flagged.
- Correction/reopen/export follows stored positions within one output pixel.
- Validate resource caps, cancel, accessible lost-interval review and no-model dependencies.

## Boundaries
- No learned detectors, recognition, face embeddings or person/object identity profiles.
- Do not imply tracking exists today or is feasible on every device.
