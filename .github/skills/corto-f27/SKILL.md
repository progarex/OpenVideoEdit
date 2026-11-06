---
name: corto-f27
description: "Use for Corto F27 rights-cleared in-video stickers, emoji and graphics, local asset provenance, bounded decoding, transforms, timing and future graphic keyframes."
---

# F27 - Rights-cleared stickers/emoji/graphics with transforms and keyframes

## Context and prerequisites
- Read [F27 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Previously post-M5 unscheduled; on 2026-11-03 the user reprioritized authorized local graphic overlays as a separate follow-up after segment selection/Split.
- A bounded three-static-PNG slice now exists: <=1024px/side and4MiB each, user-confirmed import rights, project-clock intervals, shared normal-alpha geometry/rendering and basic layer controls. Record10/content8/journal8/approval6 preserve identity/recovery.
- Read current focused evidence and its final-device-repeat limitation; do not rebuild this slice or claim full F27/layer qualification. Corto mascots remain app-state decoration only. Other image formats, packs, emoji, animation and segment-linked anchoring require separate approval.
- Require F04 geometry, F22 alpha, F68 grants and distribution clearance.

## Engineering recipe
1. Record approved asset origin/license/hash and explicit supported import formats.
2. Validate byte/dimension/vector limits before allocating raster surfaces.
3. Build sticker-passport review with accessible name, provenance, interval and size.
4. Persist asset reference/fingerprint plus timed geometry without modifying source.
5. Distinguish rendered graphics from unmodified app-state mascot resources.
6. Relink missing media explicitly and retain shared/uncertain grants.
7. Render identical approved pixels/alpha in preview/export; emoji follows F25 fallback rules.
8. Gate F06 animation/F15 attachment separately after static graphic proof.

## Test gates
- Reject malformed/decompression-bomb assets and unsupported vector directives.
- Verify reopen/relink/undo geometry and reference alpha edges.
- Audit every redistributed asset; no uncleared Corto pack or network fetch is permitted.

## Boundaries
- No remote marketplace, generated images, paid packs or automatic source removal.
- Do not assume supplied branding assets authorize in-video redistribution.
