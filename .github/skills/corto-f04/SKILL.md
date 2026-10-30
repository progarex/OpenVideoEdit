---
name: corto-f04
description: "Use for Corto F04 crop, rotate, mirror, position, scale, alignment, fit/fill, source orientation, matrix ordering, accessible transform handles and export geometry tests."
---

# F04 - Crop, rotate, mirror, position, scale, alignment, fit/fill, source orientation

## Context and prerequisites
- Read [F04 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M3 manual transform subset requires F01 graph and proven renderer.
- No transform effect currently exists.

## Engineering recipe
1. Read source dimensions/orientation and define source-to-canvas matrix order.
2. Apply metadata orientation once; store reversible crop and transform values.
3. Build paper-window handles with 48dp hit targets and numeric coordinate alternatives.
4. Name Fit versus Fill consequences and expose independent mirror axes.
5. Validate positive crop, nonsingular scale and supported output geometry.
6. Persist command atomically; retain incomplete numeric fields separately on failure/recreation.
7. Revalidate dimensions and request review after relink/replacement.
8. Share sampling, rounding and transform evaluation between preview/export.

## Test gates
- Cover every right-angle source orientation, both mirrors and fit/fill bars.
- Compare reference grid corners within one output pixel at declared resolution.
- Verify TalkBack, 200% text, cancellation, process loss and unchanged source bytes.

## Boundaries
- No automatic subject framing, learned correction or destructive bitmap/video rewrite.
- F05 consumes geometry; custom canvas/background tools must not gate basic transforms.
