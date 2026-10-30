---
name: corto-f10
description: "Use for Corto F10 reverse video, freeze frames, still extraction, bounded GOP-window decoding, frame timestamp review and owned cache cleanup."
---

# F10 - Reverse, freeze, still extraction with bounded-memory processing

## Context and prerequisites
- Read [F10 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; independently gate reverse, freeze and still output.
- Require F01 time graph, F03 navigation and future decoded-frame renderer.

## Engineering recipe
1. Review exact decoded timestamp through frame-stamp UI and numeric frame actions.
2. Define freeze insertion versus replacement and explicit reverse audio treatment.
3. Represent freeze as source fingerprint/time/duration, not an in-memory copied movie.
4. Reverse via bounded GOP decode windows and owned disk-backed cache.
5. Preserve source orientation/color when extracting a supported still format.
6. Request fresh still destination after format review; preserve destination alias protections.
7. Persist node commands atomically; cancel keeps previous graph.
8. Verify deletion of owned partials or report the exact URI on refused cleanup.

## Test gates
- Reverse numbered-frame fixture exactly; freeze duration error <=one frame.
- Compare extracted still to reviewed oriented frame and verify original hashes.
- Enforce RAM/disk caps; test cancellation/process loss and API 29/36 storage failures.

## Boundaries
- No whole-video RAM buffering, DRM bypass or fake nearest-frame precision.
- Still-image editing F45 is optional and cannot gate extraction.
