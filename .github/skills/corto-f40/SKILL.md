---
name: corto-f40
description: "Plan Corto F40 deterministic audio pitch, formant, tempo and pitch-preserving stretch effects. Use for voice effects, WSOLA or phase-vocoder decisions, latency compensation and original-versus-processed audition; unscheduled beyond M5."
---

# F40 Conventional voice and tempo effects

## Trigger and prerequisites
- Use for pitch/formant shifts, tempo stretch, duration policy and DSP audition.
- Read [F40 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; advanced DSP is unscheduled beyond M5.
- Require F35 mixing/time mapping, F64 graph storage and F68 access.

## Feature procedure
1. Specify versioned AudioDspNode ratios, channel layout, latencySamples and ripple/keep-position policy.
2. Compare licensed deterministic WSOLA/phase-vocoder candidates with bounded overlap buffers.
3. Design tuning-fork compare Views with semitone/formant/tempo numeric controls, bypass and loop audition.
4. Expose changed duration and clipping explicitly; distinguish whole-clip effects from envelopes.
5. Map codec priming and DSP latency into integer-microsecond source/timeline timing.
6. Require preview/export to consume the same accepted node; reject unsupported combinations before output.
7. Invalidate stale audition caches and restore accepted parameters after death; preserve unknown node versions.

## Tests and gates
- Measure +12-semitone 440 Hz fixture near 880 Hz with declared tolerance and selected duration policy.
- Decode a ten-minute output for <=50 ms A/V offset, gain and clipping warnings.
- Exercise route change, cancellation, stale source, kill/reopen and low-memory device behavior.
- Record algorithm/license choice and supported parameter limits before UI exposure.

## Boundaries
- No synthesis, cloning, speaker identity presets, model download or online processing.
- F09 video retiming is optional coordination, not implicit approval or a cycle.
