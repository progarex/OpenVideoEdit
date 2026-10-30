---
name: corto-f24
description: "Use for Corto F24 manual-only reversible local portrait geometry/color proposals, user-placed meshes and optional conventional region tracking. Reject AI beauty, face detection and identity storage."
---

# F24 - Reversible portrait adjustments and tracked reshaping without identity profiles

## Context and prerequisites
- Read [F24 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled manual candidates only; no portrait milestone exists.
- Require F04 geometry; F15 only for a separately approved conventional tracked variant.

## Engineering recipe
1. Limit input to user-drawn regions/control points without automatic face localization.
2. Define deterministic mesh/warp sampling, border policy and transform order.
3. Validate finite geometry and reject singular/folded meshes.
4. Build manual-mesh card plus generic numbered numeric control-point list.
5. Persist explicit mesh/strength/provenance without biometric descriptors.
6. Keep compare/reset nonjudgmental; no inferred anatomy or beauty score.
7. Share geometry evaluation in preview/export and invalidate on source replacement.
8. If conventional tracking is approved, expose loss/manual correction; never recognize identity.

## Test gates
- Neutral mesh is identity; known moves match reference grid within one pixel.
- Test foldover rejection, reset/reopen, failed saves and original media hashes.
- Audit schema/dependencies for detection, embeddings, learned reshaping and model acquisition.

## Boundaries
- No face/person IDs, demographics, automatic beautification or hidden recognition.
- Do not schedule the tool or imply useful feasibility without separate evidence.
