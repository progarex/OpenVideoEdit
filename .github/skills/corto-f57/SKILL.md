---
name: corto-f57
description: "Guard Corto F57 text-to-image generation, prompts, seeds and model execution exclusion. Use to reject image generator paths and retain only ordinary authorized local image import and separately proposed manual editing."
---

# F57 Text-to-image scope guard

## Trigger and prerequisites
- Use for generate-image, prompt art, negative prompts, seeds or image models.
- Read [F57 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F57 is excluded, not deferred for model selection.
- Boundary review only; current source support remains video-only.

## Boundary review
1. Reject prompt/seed/model schemas, inference jobs and generator dependencies.
2. Reject remote image APIs, model downloads, credits and account UI.
3. Offer ordinary authorized F45/F68 photo import only under their separate unscheduled scope.
4. Design bring-an-image explanation with an accurately named Import image action.
5. Treat external generated files as unverified sources, not Corto-created or rights-certified content.
6. Preserve unsupported generation metadata without prompt execution or remote URL resolution.
7. Restore only accepted ordinary sources/picker state after death.

## Exclusion tests
- Inspect installed assets/dependencies/jobs for generator execution paths.
- Verify text entry never creates pixels or queues a generation job.
- Test offline local import/cancel/revoked-grant behavior and source preservation.
- Independently decode permitted outputs for supplied pixels and declared manual transforms only.

## Stop conditions
- No image-generator architecture, model benchmark, prompt UI or later scheduling.
- External media rights cannot be inferred from its file format or generated origin.
