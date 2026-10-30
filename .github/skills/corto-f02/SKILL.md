---
name: corto-f02
description: "Use for Corto F02 visual/audio layers, PiP overlays, z-order, layer visibility, mute and lock controls, bounded compositor profiles and multitrack recovery tests."
---

# F02 - Multiple visual/audio layers with overlay/PiP and visibility, mute, lock controls

## Context and prerequisites
- Read [F02 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M4 targets a qualified two-visual/four-audio profile, not universal hardware support.
- Require F01 graph, F04 placement, F22 alpha primitive and independent F35 mixer.

## Engineering recipe
1. Add stable layer IDs, z-order, explicit time spans and independent visibility/mute/lock fields.
2. Define lock as editor policy; visibility and mute affect render snapshots.
3. Build the Views layer ladder with labelled cards and accessible reorder actions.
4. Validate decoder/track budget before accepting a new overlay.
5. Persist layer insertion/toggles atomically; preserve referenced grants and missing-source nodes.
6. Composite normal alpha and mix audio through shared preview/export primitives.
7. Restore selection by ID after recreation; retain draft toggles on save failure.
8. Reject unsupported profile capacity before destination selection, without hidden flattening.

## Test gates
- Reopen the reference layer project with every order/flag intact.
- Compare preview/export overlap timing within one frame, including hidden/muted layers.
- Test TalkBack, 200% text, low-memory cancellation and source relink on API 29/36.

## Boundaries
- Advanced blends, masks and tracking are enhancements, not M4 prerequisites.
- No inferred object layers, model processing, network catalogue or permission expansion.
