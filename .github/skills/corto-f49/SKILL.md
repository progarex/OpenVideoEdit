---
name: corto-f49
description: "Guard Corto F49 generative fill, expansion, replacement, outpainting and image stylization exclusion. Use to block prompts/model pipelines and route only to explicit solid canvas or authorized supplied-background alternatives."
---

# F49 Generative-image-edit scope guard

## Trigger and prerequisites
- Use for magic fill/expand, prompt replacement, outpainting or generated style.
- Read [F49 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F49 is excluded throughout; review boundaries only.
- No prompt/model/generator contract is authorized.

## Boundary review
1. Reject prompt/seed/model schema, generation jobs and inference/download dependencies.
2. Explain supplied-pixel versus original-pixel boundaries with a labeled canvas diagram.
3. Offer explicit solid canvas or user-selected authorized background under F05/F45 scope.
4. Keep F46 manual cloning separate and unscheduled; never call it smart fill.
5. Preserve unsupported generative nodes; block export rather than silently substitute blank/solid content.
6. Treat imported generated files as ordinary unverified sources without executing metadata.
7. Restore accepted manual choices after death; cancelled background pickers leave the graph unchanged.

## Exclusion tests
- Inspect installed assets/dependencies/jobs for generator execution or model loading.
- Reject templates containing executable prompts, remote references or unknown generative nodes.
- Verify offline manual canvas outputs change only declared pixels and preserve source hashes.
- Verify no generated-success or download/credits UI appears.

## Stop conditions
- No generation architecture, prompt UI, model evaluation or later scheduling.
- Use accurate canvas/solid-fill names; marketing wording cannot reopen excluded scope.
