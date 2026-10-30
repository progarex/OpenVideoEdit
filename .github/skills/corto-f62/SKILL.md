---
name: corto-f62
description: "Guard Corto F62 generative video restyling, temporal extension, prompt style transfer and invented footage exclusion. Use to block generators and retain only explicit manual deterministic effects or clearly labeled repeated clips."
---

# F62 Generative-video-edit scope guard

## Trigger and prerequisites
- Use for restyle-video, generative continuation, video outpainting or prompt-based extension.
- Read [F62 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F62 is excluded; no later temporal-generation phase.
- Manual duplicate/loop/effect is not newly created footage.

## Boundary review
1. Reject prompt/seed/model nodes, temporal caches and generation jobs.
2. Reject source uploads, inference SDKs, downloads and payment/service paths.
3. Offer F01 explicit duplication or approved F19 deterministic color controls.
4. Design change-the-edit-not-invent-footage copy with Repeat clip wording.
5. Require explicit duration commands; never silently loop an unsupported generated segment.
6. Preserve unknown nodes and fail preflight before destination creation.
7. Restore accepted manual effects/ranges after death without fetching synthetic results.

## Exclusion tests
- Inspect installed models/dependencies/jobs for frame synthesis.
- Reject hostile templates carrying generative nodes or external references.
- Trace permitted outputs to accepted manual nodes and original ranges.
- Test offline cancel/recovery, unchanged source hashes and no false success.

## Stop conditions
- No generator architecture, temporal-coherence experiment or later scheduling.
- F21 deterministic effects are separately scoped, not a covert restyling model route.
