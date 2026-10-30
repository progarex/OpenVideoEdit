---
name: corto-f18
description: "Use for Corto F18 original/licensed adjustable filters, deterministic color recipes, local user presets, recipe receipts, strength blending and catalogue versioning."
---

# F18 - Adjustable original/licensed filters and user presets

## Context and prerequisites
- Read [F18 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; M3 basic correction does not include filter packs.
- Require F19 color primitives; require F20 only for recipes actually using advanced operators.

## Engineering recipe
1. Design original deterministic recipes with neutral values and explicit operation order.
2. Version each recipe and record asset/license provenance.
3. Persist resolved parameter values so catalogue updates cannot alter old projects.
4. Build recipe-receipt cards exposing ingredients, strength and compare/reset.
5. Implement local preset name conflict review with explicit rename/replace.
6. Save preset and project edits with separate truthful durable-success states.
7. Use the same working-space recipe/strength evaluation in preview/export.
8. Preserve unknown versions and block unsupported output instead of dropping effects.

## Test gates
- Strength zero is neutral; full strength matches known color-patch reference.
- Save/reopen/rename and catalogue update preserve resolved values.
- Validate offline/no-network behavior, rights, TalkBack card names and large text.

## Boundaries
- No copied branded looks, learned style transfer, account or remote marketplace.
- F06 animation/F21 stacks are optional enhancements, not filter prerequisites.
