---
name: corto-f20
description: "Use for Corto F20 HSL, curves, local LUT import, bounded LUT parsing, color scopes, working-space documentation, provenance and deterministic grading tests."
---

# F20 - HSL, curves, LUT import, scopes and documented color behavior

## Context and prerequisites
- Read [F20 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; no HDR/wide-color support is implied.
- Require F19 working-space contract and SAF access for imported LUTs.

## Engineering recipe
1. Declare supported LUT format/directives, size/domain limits and interpolation.
2. Parse bounded documents into validated immutable tables with line-level diagnostics.
3. Persist LUT fingerprint/provenance, operation order and numeric curve/HSL values.
4. Build workbench with ordered curve-point fields and channel-labelled scopes.
5. Distinguish stale/downsampled scope analysis from full-resolution export evaluation.
6. Revalidate imported content at use; offer relink/remove for missing LUT without silent neutral.
7. Share conversion, domain clamping, alpha and interpolation across preview/export.
8. Save grading edits atomically with reversible commands.

## Test gates
- Identity and known LUTs/curves match CPU color-ramp oracle.
- Fuzz malformed/huge directives and enforce byte/entry caps.
- Test process loss, revoked LUT grants, offline operation and accessible clipping summaries.

## Boundaries
- No model grading, cloud LUT collection or unsupported format loss.
- F18 preset/F06 animation consumers cannot gate base grading.
