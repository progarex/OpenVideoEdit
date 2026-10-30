---
name: corto-f50
description: "Plan Corto F50 manual collage/layout/thumbnail/cover/product graphics with explicit cells, gutters, text and licensed sources. Use for layout document schema, accessible cell replacement or flattened still/cover verification; unscheduled beyond M5."
---

# F50 Manual layout documents

## Trigger and prerequisites
- Use for collage grids, cover graphics, cell crop, spacing or standalone layout output.
- Read [F50 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; layout tooling is unscheduled beyond M5.
- Require F45 still renderer, F64 storage and F68 input; text/graphics capabilities are optional.

## Feature procedure
1. Define LayoutDocument canvas, ordered cells, source references, versioned grid geometry and text nodes.
2. Specify deterministic clipping/gutters/alpha math and sampled small-size cover preview.
3. Design paper-tile Views with numbered cells, reorder buttons, numeric crop and TalkBack source status.
4. Keep editable document separate from flattened output and any video-cover association.
5. Stage replacements; cancel retains previous cell, and source failures block inaccurate output.
6. Persist accepted assignments atomically and restore them after process death.
7. Preserve unknown layout schemas and rights metadata without copying proprietary templates.

## Tests and gates
- Compare known cell/gutter pixel fixtures, alpha and mixed-aspect/EXIF sources.
- Test missing cells/fonts, RTL, huge dimensions and ten kill/reopen cycles.
- Independently decode output for dimensions/text clipping and unchanged originals.
- Decide maximum cells/pixels and font scope before approval.

## Boundaries
- No generated design, product recognition, remote assets or marketplace.
- F52 reusable layouts are optional future reuse, not a core prerequisite.
