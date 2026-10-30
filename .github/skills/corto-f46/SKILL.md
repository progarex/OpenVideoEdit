---
name: corto-f46
description: "Plan Corto F46 manual photo mask, cutout, background replacement and clone-stamp repair only. Use for deterministic brush geometry, manual source anchors and tiled compositing; model-based removal/inpainting excluded, manual subset unscheduled beyond M5."
---

# F46 Manual photo repair

## Trigger and prerequisites
- Use for manual cutout, clone stamp, mask strokes, feathering or explicit background replacement.
- Read [F46 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; deterministic/manual subset is explicitly unscheduled beyond M5.
- Require F45 still graph, F64 atomic checkpoints and F68 granted sources.

## Feature procedure
1. Define ManualMask vector strokes and CloneStroke source anchor/path/radius/opacity/version.
2. Specify bounded tile sampling, feather math and source-coordinate transforms without semantic regions.
3. Design tracing-paper Views with hatched masks, source-point action, undo and coordinate alternatives.
4. Separate pending strokes from accepted layers; acknowledge strokes only after durable save.
5. Make compare/reset available and require explicit background-source selection.
6. Reconcile changed source fingerprints; never apply old strokes to a new source silently.
7. Preserve unknown brush versions and export with identical geometry to preview.

## Tests and gates
- Verify clone anchors against known pixel fixtures, feather edges and rotated/large images.
- Run ten kill/cancel cycles and confirm every acknowledged stroke survives exactly.
- Independently decode alpha/edge output and compare original hashes on API 29/36.
- Record freehand accessibility limitations and stroke-size policy before approval.

## Boundaries
- No subject selection, learned removal, content-aware fill, generative repair or model download.
- F12 mask math is optional reuse, not a prerequisite cycle.
