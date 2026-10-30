---
name: corto-f72
description: "Plan/review Corto F72 no compulsory application watermark or end card across exports. Use for branding separation, output-frame audits, source-watermark distinctions and free/accountless clean-output guarantees."
---

# F72 Clean-output invariant

## Trigger and prerequisites
- Use for watermark/end-card checks, branding leakage or output entitlement questions.
- Read [F72 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; invariant spans M1-M5, current copy path is Partial evidence.
- Require F70/F74 output-path audit; F25/F27 user content is optional.

## Feature procedure
1. Design clean-frame-receipt copy stating no app-added mark, distinct from existing source/template marks.
2. Keep Corto logo/mascot/splash UI assets outside implicit project/render graph references.
3. Permit only explicit user-authored nodes; do not inject logos during migration/retry.
4. Derive duration solely from accepted graph/effective bounds, with no promotional extension.
5. Ensure failure/cancel/low-storage paths cannot output a branded placeholder.
6. Keep guarantee independent of accounts/ads/payments and prohibit watermark entitlement flags.
7. Disclose supplied-content marks/rights rather than automatically removing or certifying them.

## Tests and gates
- Decode all frames of short fixtures and inspect first/last/interval frames in each supported path.
- Check duration has no end card and original marks remain unless a declared manual edit affects pixels.
- Audit migrations/recovery/render nodes for hidden branding.
- Inspect APK/dependencies for account/ad/billing branches that gate clean output.

## Boundaries
- No watermark-removal recipe or guarantee that third-party source content is unmarked.
- Current copy evidence does not establish future renderer/still/template paths without their own audit.
