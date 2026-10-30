---
name: corto-f11
description: "Use only for Corto F11 classical nonlearned optical-flow feasibility, genuine interpolated slow motion, motion-blur experiments, occlusion artifacts and resource profiling; never model or hardware promises."
---

# F11 - Genuine optical-flow slow motion and motion blur, distinct from frame duplication

## Context and prerequisites
- Read [F11 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled feasibility only; no shipping algorithm or supported device is selected.
- Require F09 timing and bounded decoded-frame access.

## Engineering recipe
1. Design a classical pyramidal/block/gradient flow experiment without learned components.
2. Bound frame windows, CPU time, memory and disk before processing real footage.
3. Version algorithm/parameters and invalidate caches on source/retime/geometry changes.
4. Build internal motion-proof strips comparing original, repeats and synthesized frames.
5. Label confidence, occlusions and motion-blur integration as separate results.
6. Reject unsupported resources; never retain Flow label after falling back to duplication.
7. Evaluate shared deterministic semantics in preview/export only after feasibility evidence.
8. Stop without a shipping proposal if artifact/resource thresholds cannot be met.

## Test gates
- Ground-truth translation proves synthesized samples are not repeated source frames.
- Report endpoint error, occlusion artifacts, wall time, RAM and real-device thermal behavior.
- Validate cancellation, owned-cache cleanup and offline/no-model dependency audit.

## Boundaries
- No weights, inference SDK, model download, neural interpolation or recognition.
- Do not promise acceleration, hardware compatibility or quality from an unmeasured prototype.
