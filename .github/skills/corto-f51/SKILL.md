---
name: corto-f51
description: "Plan Corto F51 manual still-image slideshow, explicit durations, pan/zoom endpoints, transitions, supplied music and cover selection. Use for still clips, deterministic frame scheduling and postcard-rail workflow; unscheduled beyond M5."
---

# F51 Manual slideshows

## Trigger and prerequisites
- Use for slideshow cards, still durations, manual pan/zoom or cover choices.
- Read [F51 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; slideshow authoring is unscheduled beyond M5.
- Require F01 sequence, F04 transforms, F45 still decoding, F64 storage and F70 renderer.

## Feature procedure
1. Define StillClip source, durationUs and manually selected start/end crop rectangles.
2. Schedule frames using integer timing/rational rates with named versioned easing.
3. Design postcard-rail Views with reorder buttons, numeric durations/crops and accessible cover selection.
4. Review total duration and each missing source; never omit a failed picture silently.
5. Keep F08 transitions/F35 music optional and explicitly supported by the render graph.
6. Restore accepted card order/parameters after death and mark output jobs interrupted.
7. Reuse shared rendered export contracts, never compressed-sample copy for still sequences.

## Tests and gates
- Decode a ten-card fixture for order/duration and endpoint crops within one output frame.
- Measure audio placement <=50 ms when optional music exists.
- Test portrait EXIF, fractional frame durations, missing grants, cancel and ten kill cycles.
- Qualify memory/thermal limits on device before selecting maximum still count.

## Boundaries
- No automatic story choice, generated internal motion or semantic montage.
- F39 beat markers are optional unscheduled enhancement, not implicit synchronization.
