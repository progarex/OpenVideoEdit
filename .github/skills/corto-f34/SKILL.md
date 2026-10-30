---
name: corto-f34
description: "Use for Corto F34 manual teleprompter scripts, timed scroll, script-only mirror, reading position checkpoints, readability and interruption recovery without speech following."
---

# F34 - Teleprompter with scroll, mirror, readability, interruption recovery

## Context and prerequisites
- Read [F34 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; no camera/recording dependency for typed scripts.
- Require F64/F65 atomic session storage and F25 text-layout capability.

## Engineering recipe
1. Store manual script, speed/mirror/readability settings and grapheme-aware anchor.
2. Build reading runway with explicit countdown, Start/Pause and focus band.
3. Mirror script only, keeping controls and accessible labels unmirrored.
4. Scroll from deterministic clock; pause on interruption/background/focus loss.
5. Resume only after explicit user confirmation at saved anchor.
6. Checkpoint anchor plus intra-line offset, not fragile absolute pixels.
7. Preserve current script on malformed import or failed save and explain checkpoint status.
8. Offer manual navigation/disabled autoscroll for TalkBack and reduced-motion use.

## Test gates
- Rotation/process loss/font-size changes restore position without skipping a paragraph.
- Verify mirrored script leaves Pause/control hit areas functional.
- Test lock/background/focus interruptions and no microphone/network request.

## Boundaries
- No speech/gaze pace matching, recognition or automatic camera capture.
- Display script is not implicitly a timeline/export overlay; F36 is optional separate work.
