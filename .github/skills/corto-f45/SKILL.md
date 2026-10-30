---
name: corto-f45
description: "Plan Corto F45 non-destructive still-photo editing, EXIF orientation, crop/rotate/resize, adjustments, image overlays and fresh-file export. Use for still graph, tiled decoding, metadata policy or preserved-original photo workflows; unscheduled beyond M5."
---

# F45 Still-image editing

## Trigger and prerequisites
- Use for photo editing, output dimensions, EXIF handling or bounded still decoding.
- Read [F45 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; photo editing is unscheduled beyond M5 and current import is video-only.
- Require approved F04/F19 math, F64 persistence and separate F68 photo/copy decision.

## Feature procedure
1. Define StillSource URI/dimensions/orientation/fingerprint/color and versioned StillEditGraph.
2. Specify sampled previews and bounded tiled full-size rendering; apply EXIF orientation exactly once.
3. Design paper-mat Views with accessible crop-edge numbers, rotate/reset and size summary.
4. Review format/alpha/dimensions/location-metadata policy before fresh-destination approval.
5. Journal still output separately from draft state; retry interrupted encoding into a fresh output.
6. Preserve originals and unsupported node versions; migrate video schemas additively, never by MIME guess.
7. Treat F25 text/F27 graphics as optional capabilities validated by the same output renderer.

## Tests and gates
- Exercise all EXIF orientations, huge pixel dimensions, transparency, corrupt headers and unavailable providers.
- Independently decode output for exact dimensions/corner placement and declared metadata removal.
- Test disk-full/cancel/kill and provider deletion refusal on API 29/36.
- Measure memory and qualify formats/color limits before exposing save choices.

## Boundaries
- No model editing, silent HDR conversion, source overwrite or existing-photo-support claim.
- Existing sample-copy exporter is not a still renderer.
