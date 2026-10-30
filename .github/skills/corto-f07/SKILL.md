---
name: corto-f07
description: "Use for Corto F07 editable easing curves, cubic control points, original in/out/loop animation presets, bounded repeats, key conflicts and deterministic interpolation."
---

# F07 - Editable easing and original in/out/loop animation presets

## Context and prerequisites
- Read [F07 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; require F06 typed keys and supported property.
- Original/licensed recipes only; no copied branded preset catalogue.

## Engineering recipe
1. Define normalized curve controls, finite ranges and versioned interpolation semantics.
2. Specify repeat count, phase, trim behavior and final value explicitly.
3. Expand presets into inspectable keyframes with provenance/version.
4. Build motion postcards and numeric control-point alternatives to dragging.
5. Preview affected channels/key replacements before one atomic application.
6. Provide Replace/Copy/Cancel for existing-key conflicts.
7. Share integer-time curve evaluation between preview/export and restore playhead after audition.
8. Preserve draft curves on failed save without applying them silently.

## Test gates
- Compare endpoints and quarter samples for linear/cubic/repeated curves.
- Changing preview FPS must not change exported timing or loop final value.
- Check overshoot rejection, key conflicts, recreation and reduced-motion static previews.

## Boundaries
- No infinite implicit duration, wall-clock animation or opaque flattened templates.
- F26 title-specific designs are consumers, not a prerequisite for easing.
