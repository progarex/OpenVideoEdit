---
name: corto-f26
description: "Use for Corto F26 original animated title presets, entrance/hold/exit timing, generated editable keys, text reflow anchors, font changes and deterministic title motion."
---

# F26 - Animated titles and original editable presets

## Context and prerequisites
- Read [F26 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; M3 titles are static.
- Require F25 text rendering and F06 typed channels; F07 only for used easing.

## Engineering recipe
1. Define original entrance/hold/exit recipes and font/asset provenance.
2. Expand presets into inspectable keyframes with explicit version and property list.
3. Store title-local timing and anchor behavior when glyph bounds change.
4. Build cue-card timing bands plus numeric accessible alternatives.
5. Review key replacement and impossible short durations before one atomic command.
6. Require explicit fallback/reflow review after text or font changes.
7. Evaluate layout/motion on project timestamps, sharing preview/export paths.
8. Restore static title/keys on cancel and preserve draft conflict choices after recreation.

## Test gates
- Check motion at entrance/hold/exit boundaries and exact short-duration rejection.
- Verify text edits, undo/reopen and preset reset preserve chosen anchors.
- Compare long RTL/fallback export glyph positions within one pixel.

## Boundaries
- No copied preset pack, generated writing, neural animation or autoplay under reduced motion.
- F21 effects/F27 decorations are optional, not dependencies for basic title motion.
