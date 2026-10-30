---
name: corto-f25
description: "Use for Corto F25 manual rich text, timed titles, Unicode/RTL shaping, fallback fonts, basic styling, IME recovery and matched glyph layout in preview/export."
---

# F25 - Rich text, imported/licensed fonts, Unicode/RTL, fallback, styling

## Context and prerequisites
- Read [F25 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M3 manual/system-font subset only; imported font library/advanced rich text remain unscheduled.
- Require F01 timed graph, F04 geometry and shared text-render capability proof.

## Engineering recipe
1. Define exact text/span/style/timing/geometry and explicit font/fallback descriptors.
2. Select shared shaping/layout for Unicode/BiDi/combining sequences in preview/export.
3. Build type-card EditText, timing fields, safe-area review and accessible style controls.
4. Preserve raw IME composing text and selection through recreation/save failure.
5. Report missing glyphs, fallback and overflow without silently changing text.
6. Persist accepted content before acknowledgement; retain originals/migration protections.
7. Keep app chrome in Corto fonts while rendered title follows supported user choice.
8. Gate future imported font parsing/provenance independently; never download fonts silently.

## Test gates
- Round-trip Arabic/Hebrew, combining marks, emoji, CJK and mixed numbers exactly.
- Match preview/export baselines/bounds within one pixel on declared font profile.
- Test IME/recreation, failed-save retention, TalkBack, 200% text and RTL controls.

## Boundaries
- No generated copy, automatic captions or cross-device fallback identity promise.
- F26 animation/F28 cue semantics must not gate static M3 titles.
