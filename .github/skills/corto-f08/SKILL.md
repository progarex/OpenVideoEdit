---
name: corto-f08
description: "Use for Corto F08 editable cross-dissolve, clip seams, transition duration, source handles, overlap mapping and exact short-clip validation."
---

# F08 - Editable transitions with source handles and short-clip behavior

## Context and prerequisites
- Read [F08 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M4 schedules one cross-dissolve; other transition types remain unscheduled.
- Require F01 adjacency, F22 alpha primitive and explicit F35 overlap-audio policy.

## Engineering recipe
1. Define transition IDs, adjacent clip references, duration and source-handle allocation.
2. Calculate sequence shortening and source/timeline mapping before UI implementation.
3. Build seam-bridge review with numeric duration and accessible seam traversal.
4. Reject gaps/incompatible neighbors; show exact maximum when source handles are short.
5. Require confirmation for corrected durations; never change overlap silently.
6. Persist transition/adjacency changes atomically and invalidate on replaced neighbors.
7. Render decoded blend weights and documented audio overlap identically in preview/export.
8. Loop only reviewed seam region; restore prior playhead on exit.

## Test gates
- Cover zero/one-frame/maximum overlap, short clips, trim and seam removal/undo.
- Decode blended reference frames and duration within one output frame.
- Test missing source, save failure, TalkBack handle warnings and process recreation.

## Boundaries
- Compressed concatenation and preview-only dissolve are not rendered transitions.
- No transition pack, AI seam selection or universal hardware capability promise.
