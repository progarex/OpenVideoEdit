---
name: corto-f41
description: "Plan Corto F41 conventional noise gating, spectral subtraction and explicitly referenced echo reduction. Use for manual noise profiles, cleanup strength, bypass/difference audition and deterministic non-AI audio cleanup; unscheduled beyond M5."
---

# F41 Deterministic cleanup

## Trigger and prerequisites
- Use for manual noise samples, conventional reduction or echo feasibility review.
- Read [F41 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; deterministic subset is explicitly unscheduled beyond M5.
- Require F35 PCM/mixer, F64 persistence and F68 access.

## Feature procedure
1. Define NoiseProfile fingerprint/rangeUs/FFT/version and CleanupNode threshold/strength/latency.
2. Require user-selected noise-only sample; reject invalid ranges and explain unsuitable reference risks.
3. Design noise-postcard Views with bypass, strength, matched-gain compare and clearly labeled difference audition.
4. Specify bounded deterministic spectral subtraction/gating, without speech classification.
5. Treat echo reduction as unavailable unless a conventional reference/input contract is proven.
6. Separate profiling jobs from exports; cancellation discards incomplete derivatives, not accepted nodes.
7. Invalidate profiles on source changes and preserve unknown parameter versions during migration.

## Tests and gates
- Measure declared hum/hiss dB reduction and clean-signal distortion against rights-cleared fixtures.
- Test silence/NaNs, stereo phase, unsuitable samples, cancellation and ten kill/recovery cycles.
- Independently decode future outputs for gain, duration and <=50 ms sync on reference devices.
- Publish artifact/CPU limitations and choose honest strength defaults before approval.

## Boundaries
- No learned enhancement, speech-only extraction, voice reconstruction, model assets or upload.
- F40 audition infrastructure is optional; do not make cleanup a prerequisite for the mixer.
