---
name: corto-f58
description: "Guard Corto F58 text/image-to-video and generated photo animation exclusion. Use to reject temporal generators, seeds/services/models and distinguish only authorized video import or explicit manual still pan/zoom."
---

# F58 Video-generation scope guard

## Trigger and prerequisites
- Use for generate-video, image-to-motion, text-to-video or synthesized footage.
- Read [F58 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F58 is excluded; no later device/model capacity plan is authorized.
- Manual slideshow motion is not generated motion inside an image.

## Boundary review
1. Reject generated-video nodes, prompts/seeds, temporal models and generation-job types.
2. Reject image uploads, remote generation, accounts or model-download paths.
3. Offer F68 ordinary video import or separately proposed F51 manual slideshow.
4. Design edit-recorded-moments guidance with distinct Import video and manual Slideshow actions.
5. Describe explicit still pan/zoom accurately without fabricated motion claims.
6. Preserve unsupported nodes and block full export rather than silently substitute a freeze frame.
7. Restore accepted manual graph only after death; no delayed synthetic result exists.

## Exclusion tests
- Inspect installed assets/dependencies for temporal generators and model loading.
- Verify image/text selection cannot start generation or upload.
- Test offline import/cancel/kill without generated-success messages.
- Trace every permitted output frame to supplied sources and declared manual transforms.

## Stop conditions
- No generation architecture, model evaluation, synthetic-motion recipe or later scheduling.
- Use manual-pan wording instead of ambiguous Animate photo promises.
