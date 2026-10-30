---
name: corto-f35
description: "Use for Corto F35 source/music mixing, gain versus envelopes, placement/trim, fades, clipping warnings, bounded PCM processing and audio timing/export validation."
---

# F35 - Multitrack audio edit/mix, gain, fades, envelopes, ducking, normalization, clipping protection

## Context and prerequisites
- Read [F35 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M3: source mute/gain plus one user music track/trim/placement/gain/fades/clipping warnings.
- M4: qualified four-audio profile; advanced envelopes/ducking/normalization remain unscheduled.

## Engineering recipe
1. Define independent source/track mappings, mute, gain units and fade durations.
2. Decode PCM in bounded blocks with explicit resampling/channel policy.
3. Align common microsecond timeline and compensate measured encoder/processing latency.
4. Build sound-lane cards with numeric dB/time controls and accessible clipping summaries.
5. Distinguish whole-clip gain from future envelope pins; do not add automatic ducking.
6. Persist commands atomically and retain unreadable-track nodes for relink.
7. Share mix arithmetic/fades in preview/export and explicitly encode supported AAC.
8. Keep audio-focus preview policy separate from service-owned export execution.

## Test gates
- Impulse placement within one frame; measured gain/fades meet declared dB tolerance.
- Four-track qualified fixture and ten-minute A/V offset <=50 ms.
- Test focus, clipping warning, missing source, process loss and exact cleanup diagnostics.

## Boundaries
- F02 consumes mixer primitives; mixer must not depend on complete layer UI.
- No learned enhancement, automatic normalization promise or silent missing-track omission.
