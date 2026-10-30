---
name: corto-f05
description: "Use for Corto F05 canvas aspect ratios, common delivery sizes, solid backgrounds, fit/fill review and future custom/image/blur background scope decisions."
---

# F05 - Standard/custom aspect ratios and solid/image/blurred backgrounds

## Context and prerequisites
- Read [F05 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M3 approves common ratios/solid backgrounds; custom/image/blur variants remain unscheduled.
- Require F04 fit/fill primitives and F69/F70 profile validation.

## Engineering recipe
1. Store canvas ratio independently from encoder dimensions and source geometry.
2. Build labelled canvas-postcard choices and accessible named solid swatches.
3. Show affected clips and their Fit/Fill consequences before committing a ratio.
4. Validate output dimension limits and encoder restrictions before destination selection.
5. Save canvas plus dependent transform changes as one AtomicFile-protected transaction.
6. Render a real solid background node beneath layers, not application preview chrome.
7. Restore draft ratio after recreation; cancel returns complete prior canvas.
8. Keep image/blur schemas out of shipped controls until separately approved and proven.

## Test gates
- Verify 1:1, 9:16, 16:9 dimensions and unstretched orientation-grid fixtures.
- Check exported corner color against selected solid within declared codec tolerance.
- Test save rollback, TalkBack ratio names and light/dark 200% text layouts.

## Boundaries
- No subject-aware reframe or unsupported custom-profile promises.
- No remote background collection, account or broad-storage permission.
