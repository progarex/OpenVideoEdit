---
name: corto-f44
description: "Guard Corto F44 personal voice creation, voice cloning, speaker enrollment and voiceprint exclusion. Use to block biometric/model workflows even with consent and retain only authorized finished-recording import."
---

# F44 Personal-voice scope guard

## Trigger and prerequisites
- Use for clone-my-voice, speaker training, enrollment samples or voice identity.
- Read [F44 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F44 is excluded; consent does not create implementation permission.
- No enrollment, identity database or cloning job exists.

## Boundary review
1. Reject voiceprint, embedding, training-data and consent-token model proposals.
2. Reject microphone collection, synthesis libraries and source upload added for cloning.
3. Offer authorized finished-recording import through F35/F68 only.
4. Design recording-stays-a-recording explanation without identity cards or impersonation presets.
5. Keep recording provenance distinct from inferred speaker identity and legal consent claims.
6. Preserve unsupported clone nodes inertly and block false full-fidelity export.
7. Restore accepted ordinary recordings after interruption; never resume training or enrollment.

## Exclusion tests
- Inspect storage/dependencies/assets for speaker vectors, enrollment paths and model loaders.
- Verify a cloning request adds no microphone permission or audio collection.
- Test offline import/cancel/reopen and unsupported-node error without source mutation.
- Confirm ordinary pitch effects are not named after a real person's identity.

## Stop conditions
- No clone architecture, consent wizard, voice training recipe or later scheduling.
- F36 manual recording remains a separate future proposal, not a substitute enrollment route.
