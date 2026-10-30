---
name: corto-f12
description: "Use for Corto F12 manual shape/linear masks, feathering, inversion, alpha compositing, mask coordinates, optional parameter keyframes and deterministic edge tests."
---

# F12 - Animated shape/linear masks, feathering, inversion, compositing

## Context and prerequisites
- Read [F12 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Static/animated masks are post-M5 unscheduled; prove static parity first.
- Require F04 coordinates and F22 alpha primitive, not excluded F14 segmentation.

## Engineering recipe
1. Define normalized layer-local rectangle/ellipse/linear geometry and fill rules.
2. Specify feather kernel, alpha multiplication, inversion bounds and transform order.
3. Build cut-paper stencil handles plus numeric geometry/feather fields.
4. Reject invalid/self-intersecting or unsupported geometry explicitly.
5. Persist mask nodes/inverses atomically; retain draft handles on failed save.
6. Evaluate output-resolution masks with bounded scratch surfaces.
7. Share normalized edge/feather semantics between preview/export.
8. Add typed F06 parameter channels only after static support is separately approved.

## Test gates
- Compare analytical inverted/noninverted alpha fixtures and multiple feather widths.
- Preview/export edges differ <=one output pixel under the declared kernel.
- Test recreation, missing source, save rollback, TalkBack geometry and large text.

## Boundaries
- Manual geometry only; no automatic subject cutout, semantic region or model assistance.
- Mask UI does not authorize arbitrary polygons or unbounded texture allocation.
