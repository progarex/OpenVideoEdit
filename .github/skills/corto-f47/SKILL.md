---
name: corto-f47
description: "Plan Corto F47 manual reversible portrait/local retouching with user-painted patches and deterministic adjustments. Use for manual masks, non-identity patch controls and explicit warp feasibility; AI face analysis excluded, unscheduled beyond M5."
---

# F47 Manual local retouching

## Trigger and prerequisites
- Use for user-painted local adjustments, reversible retouch patches or manual deformation questions.
- Read [F47 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; manual subset explicitly unscheduled beyond M5.
- Require F45 image graph, F64 persistence and F68 grants; F46 region tools are optional.

## Feature procedure
1. Define LocalAdjustmentPatch manual mask, bounded values, ordering and algorithmVersion.
2. Specify deterministic exposure/color/softening within explicit masks; infer no facial landmarks.
3. Design care-patch Views with user names, accessible region coordinates, strength, bypass and compare.
4. Keep optional manually placed grid warp a separate capability decision with explicit sampling limits.
5. Save accepted patches atomically; cancelled edits restore the prior node.
6. Invalidate derived preview tiles after parameter/source changes; restore only accepted patches after death.
7. Preserve unsupported versions without inferring identity or silently changing the image.

## Tests and gates
- Verify bypass/source agreement and adjustment containment inside selected masks.
- Use rights-cleared varied fixtures for seams/extremes; no beauty or identity scoring.
- Run ten kill/cancel cycles; independently inspect output dimensions, patch order and original hashes.
- Audit dependencies/storage for faceprints, models and identity metadata.

## Boundaries
- No face detection, learned reshaping, attractiveness claims, embeddings, enrollment or uploads.
- Decide whether manual warping is warranted before implementation approval.
