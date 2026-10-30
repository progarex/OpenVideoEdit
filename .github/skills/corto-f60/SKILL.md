---
name: corto-f60
description: "Guard Corto F60 AI avatar, synthetic presenter, talking portrait and identity enrollment exclusion. Use to reject avatar models/services and distinguish decorative Corto mascot assets from authorized ordinary recorded video or manual graphics."
---

# F60 Avatar scope guard

## Trigger and prerequisites
- Use for talking avatars, synthetic presenters, animated identity or face enrollment.
- Read [F60 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F60 is excluded; consent or mascot availability does not authorize generation.
- UI branding is not an in-video avatar capability.

## Boundary review
1. Reject identity profiles, avatar rigs/models, lip/voice generation and enrollment jobs.
2. Reject face/voice collection, remote services, synthesis SDKs and model downloads.
3. Offer authorized F68 footage or separately scoped F27 manual static graphics.
4. Design use-your-own-footage guidance with branding/project-content distinction.
5. Avoid consent badges or catalog cards suggesting unavailable verified avatars.
6. Preserve unsupported avatar records; never substitute the UI mascot for missing presenter content.
7. Restore ordinary accepted sources after death without synthetic presenter work.

## Exclusion tests
- Audit assets/jobs/dependencies for avatar execution and biometric collection.
- Verify avatar requests create no face/voice capture or enrollment state.
- Test offline import/cancel/reopen and unsupported-node export errors.
- Inspect permitted outputs for declared supplied sources/manual graphics only.

## Stop conditions
- No avatar architecture, generation workflow, consent enrollment recipe or later scheduling.
- Supplied artwork still requires distribution clearance for any separately approved project use.
