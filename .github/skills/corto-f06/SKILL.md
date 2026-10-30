---
name: corto-f06
description: "Use for Corto F06 keyframe channels, property animation, copy/delete/retime, timestamp collisions, extrapolation, accessible key lists and preview/export sampling."
---

# F06 - Keyframes for transforms, opacity, effects, masks, and audio; copy/delete/retime

## Context and prerequisites
- Read [F06 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Entire feature is post-M5 unscheduled; require a proven static property provider first.
- F07 consumes base keyframes, not the other way around.

## Engineering recipe
1. Define typed property channels, stable key IDs and local microsecond timestamps.
2. Specify interpolation, extrapolation, neutral/base values and out-of-range-key behavior.
3. Implement add/copy/delete/retime as reversible durable commands.
4. Resolve duplicate timestamps through explicit Replace/Cancel review.
5. Build sun-bead ribbon plus numeric time/value key list with previous/next actions.
6. Preserve inactive keys outside trimmed spans rather than silently deleting them.
7. Evaluate channels at shared render timestamps; never use UI animation clocks.
8. Retain draft key edits separately after failed save or recreation.

## Test gates
- Sample keys at endpoints/intermediate frames against numeric expected values.
- Round-trip collisions, copy/delete/retime and 100 reversible key commands.
- Validate TalkBack property units, reduced-motion chrome and export parity.

## Boundaries
- Animate only supported property types; audio dB cannot share untyped geometry values.
- No auto-generated semantic motion, model SDK or automatic scheduling commitment.
