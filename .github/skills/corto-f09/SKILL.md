---
name: corto-f09
description: "Use for Corto F09 constant or curved speed, retime mapping, source/output clocks, audio pitch policy, conventional time stretch and frame-sampling validation."
---

# F09 - Constant/curved speed changes with correct timing and pitch policy

## Context and prerequisites
- Read [F09 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Speed was post-M5 unscheduled. On 2026-11-03 the user reprioritized selected-segment speed as a separate follow-up after segment selection/Split.
- No speed tool is implemented or implicitly approved for shipment. Freeze retiming, downstream timing, overlay anchors and audio policy before a bounded implementation; require F01 mapping and qualified render/audio contracts.
- Constant speed does not require the entire F06 curve editor.

## Engineering recipe
1. Define monotone rational/integrated source-output mapping in integer microseconds.
2. Specify frame rounding, end-exclusive boundaries and accumulated-duration behavior.
3. Offer explicit muted, pitch-shifted or separately proven pitch-preserved audio policies.
4. Build time-accordion review with ratios, resulting duration and numeric curve rows.
5. Reject zero/negative speed, overflow and unsupported DSP ranges precisely.
6. Save mapping/policy atomically and invalidate derived frame/PCM caches.
7. Share scheduler and latency compensation between preview/export.
8. Revalidate mapping after trim/relink and preserve prior accepted retime on failure.

## Test gates
- Check 0.5x/1x/2x duration within one frame and audio impulses <=50 ms offset.
- Round-trip/undo exact mappings and test fractional-frame accumulation.
- Exercise bounded cache cleanup, save failure and accessible clock labels.

## Boundaries
- Reverse is F10; genuine interpolation is separate F11 feasibility, not duplicated-frame marketing.
- No model stretch, silent pitch policy or automatically promised device profile.
