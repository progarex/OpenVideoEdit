---
name: corto-f13
description: "Use for Corto F13 deterministic chroma key, pixel/color picking, threshold, softness, spill control, alpha debugging and premultiplied-edge export tests."
---

# F13 - Chroma key with picking, threshold, spill control, edge refinement

## Context and prerequisites
- Read [F13 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; require F22 alpha and F69/F70 color contract.
- Color similarity is permitted; subject recognition/model matting is not.

## Engineering recipe
1. Specify key working space, distance function, parameter ranges and despill order.
2. Expose actual decoded pixel coordinates/color in a labelled swatch dock.
3. Provide numeric color/threshold/softness/spill alternatives to sampling gestures.
4. Disable picking until a real frame exists; never default silently to green.
5. Persist key settings/provenance and request review after source replacement.
6. Define premultiplied alpha boundaries to avoid green/dark halos.
7. Share color conversion, alpha and edge math in preview/export.
8. Preserve prior key and draft values independently on save failure.

## Test gates
- Check exact and near-key color swatches against deterministic alpha expectations.
- Compare exported bright/dark-background edges with declared halo tolerances.
- Test missing-frame recovery, cancellation, TalkBack alpha mode and 200% text.

## Boundaries
- No learned edge repair, segmentation or automatic foreground identification.
- F12 manual masks are optional refinement, not a chroma-key prerequisite.
