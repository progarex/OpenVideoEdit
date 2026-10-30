---
name: corto-f16
description: "Use for Corto F16 deterministic video stabilization, camera-motion estimation, path smoothing, crop budget, border warnings, analysis invalidation and reference-frame tests."
---

# F16 - Stabilization with crop and quality controls

## Context and prerequisites
- Read [F16 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; no stabilizer or supported algorithm exists.
- Require F04 transform composition and bounded F69/F70 decoded analysis.

## Engineering recipe
1. Estimate conventional camera motion and explicitly define smoothing/pan retention.
2. Determine valid safe rectangle and maximum permitted crop.
3. Store fingerprint, algorithm/version, sampled transforms and accepted crop budget.
4. Build steady-window before/after review with numeric crop percentage/strength.
5. Report low-texture, rolling-shutter and insufficient-crop failures honestly.
6. Compose stabilization and manual transforms in one documented order.
7. Share sampled transforms and border handling across preview/export.
8. Invalidate only affected ranges after source/trim/retime changes and preserve prior solution on cancel.

## Test gates
- Synthetic shake reduces path variance by agreed target without invalid borders.
- Compare transformed reference corners within one output pixel.
- Bound RAM/disk; test analysis interruption, process loss and source hashes.

## Boundaries
- No learned estimation, subject following or unmeasured hardware-support claims.
- F15 tracking UI and F11 interpolation must not become circular prerequisites.
