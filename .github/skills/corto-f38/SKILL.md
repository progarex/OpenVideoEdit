---
name: corto-f38
description: "Use for Corto F38 ordinary unprotected video audio extraction/detach, linked mute transactions, source offsets, audio-only profiles, fresh destinations and exact cleanup diagnostics."
---

# F38 - Extract/detach ordinary unprotected video audio with timing

## Context and prerequisites
- Read [F38 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; current MP4 source-audio copying is not an extraction workflow.
- Require F35 track primitives, F01 time mapping and F68 grants.

## Engineering recipe
1. Inspect unprotected audio tracks; report no-audio and require explicit multitrack selection.
2. Offer separate Detach to track and Export audio actions with exact range/format review.
3. Model detach as source reference/link plus independent timing, avoiding unnecessary byte copies.
4. Atomically insert detached track and mute linked video audio to prevent doubling.
5. Define undo/relink/replace behavior and preserve original source grants.
6. Prove sample-copy eligibility or an explicitly supported encoded audio-only path.
7. Use service-owned immutable approvals/fingerprints and fresh protected destinations for export.
8. Share preview/export offsets; verify cleanup or identify exact refused destination URI.

## Test gates
- Detach/undo/reopen retains exact offsets and no duplicate audible audio.
- Decode output impulses within one frame of reviewed interval.
- Cover protected/no-audio/multitrack input, cancellation, alias rejection and cleanup refusal.

## Boundaries
- No DRM bypass, vocal/source separation or silent codec transcoding.
- F39 markers/F40 effects are optional consumers, not extraction prerequisites.
