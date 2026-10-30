---
name: corto-f61
description: "Guard Corto F61 translation, dubbing, automatic alignment and lip-sync exclusion. Use to reject language/voice generation while retaining only user-authored translated captions and authorized manually timed alternate audio."
---

# F61 Translation and dubbing scope guard

## Trigger and prerequisites
- Use for automatic translation, dubbed speech, forced alignment or mouth synchronization.
- Read [F61 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F61 is excluded; manual caption languages do not authorize inference.
- Language metadata is user-declared, not detected or certified.

## Boundary review
1. Reject translation providers, source-target inference, synthesis/voice IDs and lip-sync nodes.
2. Reject language models/downloads, voice cloning, biometric processing and service calls.
3. Offer F28/F33 exact user/imported caption text or F35 supplied alternate audio.
4. Design bring-your-translation guidance with manual timing and Unicode/RTL support.
5. Keep missing alternate audio unavailable; never generate a substitute.
6. Preserve unsupported dubbing nodes inertly and block false full-fidelity export.
7. Restore accepted caption text/timing and supplied audio placement after death.

## Exclusion tests
- Verify language changes never start translation/download/audio generation.
- Compare exported captions to exact accepted text and manual timing.
- Test offline RTL/cancel/kill with source and draft preservation.
- Inspect audio/frames for no synthesized speech or mouth modification.

## Stop conditions
- No translation/dubbing architecture, automatic alignment recipe or later scheduling.
- User-supplied translations require editorial/rights review without Corto correctness guarantees.
